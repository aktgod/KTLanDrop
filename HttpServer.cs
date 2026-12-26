using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.Globalization;
using System.IO;
using System.Net;
using System.Net.Sockets;
using System.Text;
using System.Text.RegularExpressions;
using System.Threading;
using System.Web.Script.Serialization;

namespace KTLanDrop
{
    public class ChatMessage
    {
        public long Id { get; set; }
        public string Sender { get; set; }
        public string Text { get; set; }
        public string Time { get; set; }
    }

    public class QuickShareItem
    {
        public string Id { get; set; }
        public string Name { get; set; }
        public string FullPath { get; set; }
        public long Size { get; set; }
    }

    public class HttpServer : IDisposable
    {
        private const int MaxConnections = 32;
        private const int MaxHeaderBytes = 32 * 1024;
        private const int HeaderTimeoutMs = 10000;
        private const string JsonType = "application/json; charset=utf-8";
        private const string TextType = "text/plain; charset=utf-8";

        private readonly object _connectionLock = new object();
        private readonly HashSet<TcpClient> _clients = new HashSet<TcpClient>();
        private TcpListener _listener;
        private volatile bool _running;

        private readonly object _quickShareLock = new object();
        private readonly List<QuickShareItem> _quickShares = new List<QuickShareItem>();
        private readonly object _msgLock = new object();
        private readonly List<ChatMessage> _messages = new List<ChatMessage>();
        private long _nextMsgId = 1;

        internal readonly StudyRecycle Recycle = new StudyRecycle();
        private string shareRootPath;
        public string ShareRoot
        {
            get { return shareRootPath; }
            set { Recycle.ResetSession(); shareRootPath = value; }
        }
        public string ReceiveRoot { get; set; }
        public int Port { get; private set; }
        public string SessionId { get; private set; }
        public bool IsRunning { get { return _running; } }

        public event Action<ChatMessage> OnMessageAdded;
        public event Action<string> OnFileReceived;
        public event Action OnPhoneLinkChanged;

        private const string PhoneLinkPath = "/api/companion/phone-link";
        private const int PhoneLinkTtl = 60;

        private sealed class PhoneLink
        {
            public string SessionId;
            public string Name;
            public string Url;
            public readonly Stopwatch Age = Stopwatch.StartNew();
        }

        // Protected by _connectionLock together with server shutdown.
        private PhoneLink _phoneLink;
        private readonly ComicLibrary _comicLibrary = new ComicLibrary();

        public HttpServer(string shareRoot, string receiveRoot, int port)
        {
            ShareRoot = string.IsNullOrWhiteSpace(shareRoot) ? "" : PathGuard.Normalize(shareRoot);
            ReceiveRoot = string.IsNullOrWhiteSpace(receiveRoot) ? "" : PathGuard.Normalize(receiveRoot);
            Port = port;
            SessionId = Guid.NewGuid().ToString("N");
        }

        public void Start()
        {
            lock (_connectionLock)
            {
                if (_running) return;
                CompanionUploadManager.Start();
                TcpListener listener = new TcpListener(IPAddress.Any, Port);
                listener.Start();
                _listener = listener;
                _running = true;
                new Thread(() => AcceptLoop(listener)) { IsBackground = true }.Start();
            }
        }

        public void Stop()
        {
            lock (_connectionLock)
            {
                Recycle.ResetSession();
                _running = false;
                _phoneLink = null;
                if (_listener != null)
                {
                    _listener.Stop();
                    _listener = null;
                }
                foreach (TcpClient client in _clients) client.Close();
                _clients.Clear();
            }
        }

        public QuickShareItem AddQuickShare(string filePath)
        {
            if (string.IsNullOrWhiteSpace(filePath)) return null;
            string path;
            long size;
            try
            {
                path = PathGuard.Normalize(filePath);
                if (!TryGetQuickFileSize(path, out size)) return null;
            }
            catch (ArgumentException) { return null; }
            catch (IOException) { return null; }
            catch (NotSupportedException) { return null; }
            catch (UnauthorizedAccessException) { return null; }

            lock (_quickShareLock)
            {
                QuickShareItem item = _quickShares.Find(
                    x => x.FullPath.Equals(path, StringComparison.OrdinalIgnoreCase));
                if (item == null)
                {
                    item = new QuickShareItem
                    {
                        Id = Guid.NewGuid().ToString("N"),
                        Name = Path.GetFileName(path),
                        FullPath = path
                    };
                    _quickShares.Add(item);
                }
                item.Size = size;
                return CopyQuickShare(item);
            }
        }

        public bool RemoveQuickShare(string id)
        {
            lock (_quickShareLock) { return _quickShares.RemoveAll(x => x.Id == id) != 0; }
        }

        public void ClearQuickShares()
        {
            lock (_quickShareLock) { _quickShares.Clear(); }
        }

        public List<QuickShareItem> GetQuickShares()
        {
            lock (_quickShareLock)
            {
                List<QuickShareItem> snapshot = new List<QuickShareItem>();
                foreach (QuickShareItem item in _quickShares)
                {
                    long size;
                    if (!TryGetQuickFileSize(item.FullPath, out size)) continue;
                    item.Size = size;
                    snapshot.Add(CopyQuickShare(item));
                }
                return snapshot;
            }
        }

        private static QuickShareItem CopyQuickShare(QuickShareItem item)
        {
            return new QuickShareItem { Id = item.Id, Name = item.Name, FullPath = item.FullPath, Size = item.Size };
        }

        private static bool TryGetQuickFileSize(string path, out long size)
        {
            size = 0;
            if (!File.Exists(path)) return false;
            string safePath;
            if (!PathGuard.TryResolve(Path.GetDirectoryName(path), Path.GetFileName(path), out safePath)) return false;
            try { size = new FileInfo(safePath).Length; return true; }
            catch (IOException) { return false; }
            catch (UnauthorizedAccessException) { return false; }
        }

        public ChatMessage AddMessage(string sender, string text)
        {
            if (string.IsNullOrWhiteSpace(text)) return null;
            ChatMessage msg;
            lock (_msgLock)
            {
                msg = new ChatMessage
                {
                    Id = _nextMsgId++,
                    Sender = sender,
                    Text = text,
                    Time = DateTime.Now.ToString("HH:mm:ss")
                };
                _messages.Add(msg);
                if (_messages.Count > 200) _messages.RemoveAt(0);
            }
            var handler = OnMessageAdded;
            if (handler != null) handler(msg);
            return msg;
        }

        public void ClearMessages()
        {
            lock (_msgLock) { _messages.Clear(); }
        }

        private void AcceptLoop(TcpListener listener)
        {
            while (true)
            {
                TcpClient client;
                try { client = listener.AcceptTcpClient(); }
                catch (SocketException) { return; }
                catch (InvalidOperationException) { return; }

                lock (_connectionLock)
                {
                    if (_listener != listener)
                    {
                        client.Close();
                        return;
                    }
                    if (_clients.Count < MaxConnections)
                    {
                        _clients.Add(client);
                        if (ThreadPool.QueueUserWorkItem(_ => HandleClient(client))) continue;
                        _clients.Remove(client);
                    }
                }

                try
                {
                    client.SendTimeout = 250;
                    SendText(client.GetStream(), 503, "Service Unavailable", TextType, "Too many connections");
                }
                catch (IOException) { }
                catch (SocketException) { }
                catch (InvalidOperationException) { }
                finally { client.Close(); }
            }
        }

        private sealed class Request
        {
            public string Method;
            public string Target;
            public long ContentLength = -1;
            public string Range;
            public bool HasIfRange;
            public string PrefixDigest;
            public string RecycleCode;
            public byte[] Buffer;
            public int BodyStart;
            public int BufferedLength;
        }

        private void HandleClient(TcpClient client)
        {
            try
            {
                client.SendTimeout = 60000;
                using (NetworkStream stream = client.GetStream())
                {
                    Request request;
                    bool phoneRequest = false;
                    try { request = ReadRequest(stream, out phoneRequest); }
                    catch (InvalidDataException)
                    {
                        if (phoneRequest)
                            SendText(stream, 400, "Bad Request", JsonType,
                                "{\"ok\":false,\"code\":\"invalid_request\",\"error\":\"Invalid request headers\"}");
                        else SendJsonError(stream, 400, "Bad Request", "Invalid request headers");
                        return;
                    }
                    if (request == null) return;
                    stream.ReadTimeout = 30000;
                    Dispatch(client, stream, request);
                }
            }
            catch (IOException) { }
            catch (SocketException) { }
            catch (InvalidDataException) { }
            catch (ObjectDisposedException) { }
            catch (InvalidOperationException) { }
            finally
            {
                client.Close();
                lock (_connectionLock) { _clients.Remove(client); }
            }
        }

        private static Request ReadRequest(NetworkStream stream, out bool phoneRequest)
        {
            phoneRequest = false;
            byte[] buffer = new byte[MaxHeaderBytes];
            Stopwatch elapsed = Stopwatch.StartNew();
            int count = 0;
            while (count < buffer.Length)
            {
                int remaining = HeaderTimeoutMs - (int)elapsed.ElapsedMilliseconds;
                if (remaining <= 0) return null;
                stream.ReadTimeout = remaining;

                int read = stream.Read(buffer, count, Math.Min(4096, buffer.Length - count));
                if (read == 0) return null;

                int previousCount = count;
                count += read;
                for (int i = Math.Max(previousCount - 3, 0); i + 3 < count; i++)
                {
                    if (buffer[i] == '\r' && buffer[i + 1] == '\n' && buffer[i + 2] == '\r' && buffer[i + 3] == '\n')
                        return ParseRequest(buffer, i, count, out phoneRequest);
                }
            }
            throw new InvalidDataException("Request headers are too large.");
        }

        private static Request ParseRequest(byte[] buffer, int headerLength, int count, out bool phoneRequest)
        {
            phoneRequest = false;
            string[] lines = Encoding.UTF8.GetString(buffer, 0, headerLength)
                .Split(new[] { "\r\n" }, StringSplitOptions.None);
            string[] parts = lines[0].Split(' ');
            if (parts.Length != 3 || parts[0].Length == 0 || !parts[1].StartsWith("/", StringComparison.Ordinal)
                || (parts[2] != "HTTP/1.1" && parts[2] != "HTTP/1.0"))
                throw new InvalidDataException("Invalid request line.");

            Request request = new Request
            {
                Method = parts[0].ToUpperInvariant(), Target = parts[1],
                Buffer = buffer, BodyStart = headerLength + 4, BufferedLength = count
            };
            phoneRequest = request.Method == "POST" && (request.Target == PhoneLinkPath ||
                request.Target.StartsWith(PhoneLinkPath + "?", StringComparison.Ordinal));
            for (int i = 1; i < lines.Length; i++)
            {
                int separator = lines[i].IndexOf(':');
                if (separator <= 0) throw new InvalidDataException("Invalid header field.");
                string name = lines[i].Substring(0, separator).Trim();
                string value = lines[i].Substring(separator + 1).Trim();

                if (name.Equals("Transfer-Encoding", StringComparison.OrdinalIgnoreCase))
                    throw new InvalidDataException("Unsupported transfer encoding.");

                if (name.Equals("Content-Length", StringComparison.OrdinalIgnoreCase))
                {
                    if (request.ContentLength >= 0 || !TryParseNumber(value, out request.ContentLength))
                        throw new InvalidDataException("Invalid content length.");
                }
                else if (name.Equals("Range", StringComparison.OrdinalIgnoreCase))
                    request.Range = request.Range == null ? value : request.Range + "," + value;
                else if (name.Equals("X-KT-Prefix-SHA256", StringComparison.OrdinalIgnoreCase))
                    request.PrefixDigest = value;
                else if (name.Equals("X-KT-Recycle-Code", StringComparison.OrdinalIgnoreCase))
                    request.RecycleCode = value;
                else if (name.Equals("If-Range", StringComparison.OrdinalIgnoreCase))
                    request.HasIfRange = true;
            }
            return request;
        }

        private void Dispatch(TcpClient client, NetworkStream stream, Request request)
        {
            int separator = request.Target.IndexOf('?');
            string path = separator >= 0 ? request.Target.Substring(0, separator) : request.Target;
            string query = separator >= 0 ? request.Target.Substring(separator + 1) : "";
            bool get = request.Method == "GET";
            bool head = request.Method == "HEAD";
            bool post = request.Method == "POST";
            // No representation validators are advertised. Fall back to the full file on If-Range.
            string range = request.HasIfRange ? null : request.Range;

            if (post && (path == "/api/companion/recycle" || path == "/api/companion/recycle/pair"
                || path == "/api/companion/recycle/challenge" || path == "/api/companion/recycle/comic"))
                HandleRecycle(stream, request, path);
            else if (path.StartsWith("/api/companion/", StringComparison.Ordinal))
                HandleCompanion(client, stream, request, path, query);
            else if (get && path == "/")
                SendText(stream, 200, "OK", "text/html; charset=utf-8", WebUi.Html);
            else if (get && path == "/api/files")
                HandleListFiles(stream, GetQueryParam(query, "dir"));
            else if (get && path == "/api/quick-shares")
                SendQuickShares(stream);
            else if ((get || head) && path == "/api/quick-download")
                HandleQuickDownload(stream, GetQueryParam(query, "id"), GetQueryParam(query, "dl") == "1", head, range, request.PrefixDigest);
            else if ((get || head) && path == "/api/download")
                HandleDownload(stream, GetQueryParam(query, "path"), GetQueryParam(query, "dl") == "1", head, range, request.PrefixDigest);
            else if (post && path == "/api/upload")
                HandleUpload(client, stream, request, GetQueryParam(query, "name"));
            else if (get && path == "/api/messages")
                HandleGetMessages(stream, GetQueryParam(query, "since"), GetQueryParam(query, "session"));
            else if (post && path == "/api/messages")
                HandlePostMessage(stream, request);
            else if (get && path == "/api/comic/info")
                SendText(stream, 200, "OK", JsonType, ComicHelper.GetComicInfoJson(ShareRoot, GetQueryParam(query, "path"),
                    GetQueryParam(query, "sizes") == "1"));
            else if ((get || head) && path == "/api/comic/page")
                ComicHelper.ServeComicPage(stream, ShareRoot, GetQueryParam(query, "path"), GetQueryParam(query, "entry"), head);
            else if (get && path == "/api/comic/recycle-preview")
            {
                var plan = _comicLibrary.Inspect(ShareRoot, GetQueryParam(query, "series"));
                if (plan == null) SendJsonError(stream, 409, "Conflict", "Not an individual comic");
                else SendText(stream, 200, "OK", JsonType, new JavaScriptSerializer().Serialize(new {
                    chapters = plan.Chapters, files = plan.Files, size = plan.Bytes,
                    revision = plan.Revision, recycleKeyId = Recycle.KeyId()
                }));
            }
            else if (get && path == "/api/comic/shelf")
                SendText(stream, 200, "OK", JsonType, _comicLibrary.List(ShareRoot, GetQueryParam(query, "refresh") == "1"));
            else if (post && path == "/api/comic/favorite")
                HandleFavorite(stream, request);
            else if (get && path == "/api/comic/progress")
                HandleGetProgress(stream, GetQueryParam(query, "series"));
            else if (post && path == "/api/comic/progress")
                HandleSaveProgress(stream, request);
            else
                SendNotFound(stream, head);
        }

        private void HandleCompanion(TcpClient client, NetworkStream stream, Request request, string path, string query)
        {
            var serializer = new JavaScriptSerializer();
            try
            {
                string operation;
                string body = null;
                byte[] chunk = null;
                switch (request.Method + " " + path)
                {
                    case "POST " + PhoneLinkPath:
                        object reply = HandlePhoneLink(client, stream, request);
                        SendText(stream, 200, "OK", JsonType, serializer.Serialize(reply));
                        return;
                    case "GET /api/companion/info": operation = "info"; break;
                    case "GET /api/companion/uploads/status": operation = "status"; break;
                    case "POST /api/companion/uploads/init":
                    case "POST /api/companion/uploads/complete":
                        operation = path.EndsWith("/init", StringComparison.Ordinal) ? "init" : "complete";
                        body = ReadTextBody(stream, request, operation == "init" ? 65536 : 16384);
                        if (body == null)
                            throw new CompanionUploadManager.Failure(400, "invalid_json", "Invalid request body.");
                        break;
                    case "PUT /api/companion/uploads/chunk":
                        operation = "chunk";
                        if (request.ContentLength <= 0 || request.ContentLength > CompanionUploadManager.ChunkSize)
                            throw new CompanionUploadManager.Failure(400, "chunk_out_of_range", "Invalid chunk length.");
                        using (var buffer = new MemoryStream((int)request.ContentLength))
                        {
                            if (!ReadBody(stream, request, buffer))
                                throw new CompanionUploadManager.Failure(400, "incomplete_chunk", "Incomplete chunk.");
                            chunk = buffer.GetBuffer();
                        }
                        break;
                    default:
                        throw new CompanionUploadManager.Failure(404, "not_found", "Unknown companion endpoint.");
                }
                string received;
                var manager = new CompanionUploadManager(() => ReceiveRoot);
                object result = manager.Execute(operation, GetQueryParam(query, "uploadId"),
                    GetQueryParam(query, "offset"), body, chunk, out received);
                var handler = OnFileReceived;
                if (received != null && handler != null)
                {
                    try { handler(received); } catch (InvalidOperationException) { }
                }
                SendText(stream, 200, "OK", JsonType, serializer.Serialize(result));
            }
            catch (CompanionUploadManager.Failure error)
            {
                SendText(stream, error.Status, "Companion Error", JsonType, serializer.Serialize(error.Body));
            }
        }

        private void ExpirePhoneLink()
        {
            if (_phoneLink != null && _phoneLink.Age.ElapsedMilliseconds >= PhoneLinkTtl * 1000)
                _phoneLink = null;
        }

        public bool TryGetActivePhoneLink(out string phoneName, out string browseUrl)
        {
            lock (_connectionLock)
            {
                ExpirePhoneLink();
                phoneName = _phoneLink == null ? null : _phoneLink.Name;
                browseUrl = _phoneLink == null ? null : _phoneLink.Url;
                return _phoneLink != null;
            }
        }

        private static Dictionary<string, object> ReadPhoneLink(NetworkStream stream, Request request)
        {
            string json = ReadTextBody(stream, request, 4096, new UTF8Encoding(false, true));
            if (json != null)
            {
                try
                {
                    var parser = new JavaScriptSerializer { RecursionLimit = 8 };
                    var data = parser.DeserializeObject(json) as Dictionary<string, object>;
                    if (data != null) return data;
                }
                catch (ArgumentException) { }
                catch (InvalidOperationException) { }
                catch (FormatException) { }
                catch (OverflowException) { }
            }
            throw new CompanionUploadManager.Failure(400, "invalid_request", "Expected a UTF-8 JSON object up to 4096 bytes.");
        }

        private static string CleanPhoneName(string name)
        {
            var clean = new StringBuilder();
            foreach (char c in name ?? "")
                if (!char.IsControl(c)) clean.Append(c);
            string value = clean.ToString().Trim();
            if (value.Length == 0) return "Android Phone";
            if (value.Length <= 48) return value;
            return value.Substring(0, char.IsHighSurrogate(value[47]) ? 47 : 48);
        }

        private object HandlePhoneLink(TcpClient client, NetworkStream stream, Request request)
        {
            Socket socket = client.Client;
            if (socket == null) throw new IOException("Connection closed.");
            IPAddress address = ((IPEndPoint)socket.RemoteEndPoint).Address;
            if (address.IsIPv4MappedToIPv6) address = address.MapToIPv4();
            byte first = address.GetAddressBytes()[0];
            if (address.AddressFamily != AddressFamily.InterNetwork || IPAddress.IsLoopback(address)
                || first == 0 || first >= 224)
                throw new CompanionUploadManager.Failure(403, "forbidden_source", "Expected a non-loopback unicast IPv4 address.");

            var data = ReadPhoneLink(stream, request);
            object field;
            string id = data.TryGetValue("sessionId", out field) ? field as string : null;
            if (id == null || !Regex.IsMatch(id, @"\A[A-Za-z0-9_-]{16,64}\z"))
                throw new CompanionUploadManager.Failure(400, "invalid_session_id", "Invalid session ID.");
            if (!data.TryGetValue("active", out field) || !(field is bool))
                throw new CompanionUploadManager.Failure(400, "invalid_request", "Expected a boolean active flag.");
            bool active = (bool)field;
            string observedIp = address.ToString();
            PhoneLink next = null;
            if (active)
            {
                if (!data.TryGetValue("port", out field) || !(field is int) || (int)field != 8890)
                    throw new CompanionUploadManager.Failure(400, "invalid_port", "Expected port 8890.");
                string token = data.TryGetValue("token", out field) ? field as string : null;
                if (token == null || !Regex.IsMatch(token, @"\A[A-Za-z0-9_-]{32,128}\z"))
                    throw new CompanionUploadManager.Failure(400, "invalid_token", "Invalid phone credential.");
                data.TryGetValue("phoneName", out field);
                next = new PhoneLink
                {
                    SessionId = id, Name = CleanPhoneName(field as string),
                    Url = "http://" + observedIp + ":8890/#" + token
                };
            }

            bool changed;
            lock (_connectionLock)
            {
                if (!_running || !_clients.Contains(client)) throw new IOException("Server stopped.");
                ExpirePhoneLink();
                if (_phoneLink != null && _phoneLink.SessionId != id)
                    throw new CompanionUploadManager.Failure(409, "session_conflict", "Another phone sharing session is currently active");
                changed = _phoneLink == null ? active : !active || _phoneLink.Name != next.Name || _phoneLink.Url != next.Url;
                _phoneLink = next;
            }
            var handler = OnPhoneLinkChanged;
            if (changed && handler != null) handler();
            if (!active) return new { ok = true, active = false };
            return new { ok = true, active = true, expiresInSeconds = PhoneLinkTtl, observedIp };
        }

        private void HandleRecycle(NetworkStream stream, Request request, string path)
        {
            if (!StudyRecycle.InStudy(ShareRoot))
            {
                SendJsonError(stream, 403, "Forbidden", "Study share required");
                return;
            }
            if (path.EndsWith("/challenge", StringComparison.Ordinal))
            {
                string nonce = Recycle.Challenge();
                if (nonce == null) SendJsonError(stream, 429, "Too Many Requests", "Try later");
                else SendText(stream, 200, "OK", JsonType, "{\"nonce\":\"" + nonce + "\"}");
                return;
            }
            string body = ReadTextBody(stream, request, 8192);
            int result;
            try
            {
                if (path.EndsWith("/pair", StringComparison.Ordinal))
                    result = Recycle.Pair(request.RecycleCode, GetQueryParam(body, "modulus"));
                else result = Recycle.Execute(path == "/api/companion/recycle/comic" ? _comicLibrary : null,
                    () => ShareRoot, GetQueryParam(body, "nonce"),
                    GetQueryParam(body, "signature"), GetQueryParam(body, "path"), GetQueryParam(body, "revision"));
            }
            catch (FormatException) { result = 400; }
            catch (System.Security.Cryptography.CryptographicException) { result = 403; }
            catch (IOException) { result = 500; }
            catch (UnauthorizedAccessException) { result = 500; }
            if (result == 200) SendText(stream, 200, "OK", JsonType, "{\"ok\":true}");
            else SendJsonError(stream, result, "Recycle rejected", "Recycle rejected");
        }

        private void HandleListFiles(NetworkStream stream, string relDir)
        {
            string shareRoot = ShareRoot;
            if (string.IsNullOrWhiteSpace(shareRoot) && string.IsNullOrEmpty(relDir))
            {
                SendText(stream, 200, "OK", JsonType, "{\"dir\":\"\",\"items\":[]}");
                return;
            }

            string target;
            if (!PathGuard.TryResolve(shareRoot, relDir, out target) || !Directory.Exists(target))
            {
                SendJsonError(stream, 403, "Forbidden", "Invalid path");
                return;
            }

            string displayDir = PathGuard.RelativePath(PathGuard.Normalize(shareRoot), target);
            StringBuilder items = new StringBuilder();
            string prefix = displayDir.Length == 0 ? "" : displayDir + "/";
            try
            {
                DirectoryInfo directory = new DirectoryInfo(target);
                foreach (DirectoryInfo child in directory.GetDirectories())
                {
                    if (IsVisible(child)) AppendFileItem(items, child.Name, prefix, true, 0);
                }
                foreach (FileInfo file in directory.GetFiles())
                {
                    if (IsVisible(file)) AppendFileItem(items, file.Name, prefix, false, file.Length,
                        StudyRecycle.InStudy(shareRoot) && (file.Attributes & (FileAttributes.System | FileAttributes.ReadOnly)) == 0
                            ? StudyRecycle.Revision(file) : null);
                }
            }
            catch (IOException) { }
            catch (UnauthorizedAccessException) { }

            SendText(stream, 200, "OK", JsonType,
                "{\"dir\":\"" + JsonEscape(displayDir) + "\",\"recycleKeyId\":\"" + Recycle.KeyId()
                + "\",\"items\":[" + items + "]}");
        }

        private static bool IsVisible(FileSystemInfo item)
        {
            return (item.Attributes & (FileAttributes.Hidden | FileAttributes.ReparsePoint)) == 0
                && !item.Name.StartsWith(".", StringComparison.Ordinal);
        }

        private static void AppendFileItem(StringBuilder items, string name, string prefix, bool isDirectory, long size, string revision = null)
        {
            if (items.Length > 0) items.Append(',');
            items.Append("{\"name\":\"").Append(JsonEscape(name))
                .Append("\",\"path\":\"").Append(JsonEscape(prefix + name))
                .Append("\",\"isDir\":").Append(isDirectory ? "true" : "false")
                .Append(",\"size\":").Append(size);
            if (revision != null) items.Append(",\"recycleRevision\":\"").Append(revision).Append('"');
            items.Append('}');
        }

        private void SendQuickShares(NetworkStream stream)
        {
            StringBuilder items = new StringBuilder();
            foreach (QuickShareItem item in GetQuickShares())
            {
                if (items.Length > 0) items.Append(',');
                items.Append("{\"id\":\"").Append(item.Id)
                    .Append("\",\"name\":\"").Append(JsonEscape(item.Name))
                    .Append("\",\"size\":").Append(item.Size).Append('}');
            }
            SendText(stream, 200, "OK", JsonType, "{\"items\":[" + items + "]}");
        }

        private void HandleQuickDownload(NetworkStream stream, string id, bool forceDownload, bool headOnly, string range, string prefixDigest)
        {
            QuickShareItem item;
            lock (_quickShareLock) { item = _quickShares.Find(x => x.Id == id); }

            string fullPath;
            if (item == null || !PathGuard.TryResolve(Path.GetDirectoryName(item.FullPath), item.Name, out fullPath))
            {
                SendNotFound(stream, headOnly);
                return;
            }

            SendFile(stream, fullPath, forceDownload, headOnly, range, prefixDigest);
        }

        private void HandleDownload(NetworkStream stream, string relativePath, bool forceDownload, bool headOnly, string range, string prefixDigest)
        {
            string file;
            if (string.IsNullOrEmpty(relativePath) || !PathGuard.TryResolve(ShareRoot, relativePath, out file))
            {
                SendNotFound(stream, headOnly);
                return;
            }

            SendFile(stream, file, forceDownload, headOnly, range, prefixDigest);
        }

        private static void SendFile(NetworkStream stream, string fullPath, bool forceDownload, bool headOnly, string range, string prefixDigest)
        {
            FileStream file;
            try { file = File.OpenRead(fullPath); }
            catch (IOException) { SendNotFound(stream, headOnly); return; }
            catch (UnauthorizedAccessException) { SendNotFound(stream, headOnly); return; }

            using (file)
            {
                long length = file.Length;
                long start = 0;
                long end = length - 1;
                string extraHeaders = "Accept-Ranges: bytes\r\n";
                bool partial = range != null;
                if (partial && !TryParseRange(range, length, out start, out end))
                {
                    WriteHeaders(stream, 416, "Range Not Satisfiable", TextType, 0,
                        extraHeaders + "Content-Range: bytes */" + length.ToString(CultureInfo.InvariantCulture) + "\r\n");
                    return;
                }

                // Only resumed Companion transfers pay for validation. Keep the file open
                // from prefix verification through delivery so both use the same bytes.
                if (partial && !headOnly && prefixDigest != null)
                {
                    if (start > 0 && Regex.IsMatch(prefixDigest, @"\A[0-9a-f]{64}\z") &&
                        PrefixMatches(file, start, prefixDigest))
                        extraHeaders += "X-KT-Prefix-SHA256: " + prefixDigest + "\r\n";
                    else
                    {
                        partial = false;
                        start = 0;
                        end = length - 1;
                    }
                }

                string extension = Path.GetExtension(fullPath).ToLowerInvariant();
                if (forceDownload || extension == ".html" || extension == ".htm" || extension == ".svg")
                    extraHeaders += "Content-Disposition: attachment; filename*=UTF-8''"
                        + Uri.EscapeDataString(Path.GetFileName(fullPath)) + "\r\n";
                if (partial)
                    extraHeaders += string.Format(CultureInfo.InvariantCulture,
                        "Content-Range: bytes {0}-{1}/{2}\r\n", start, end, length);

                long remaining = end - start + 1;
                WriteHeaders(stream, partial ? 206 : 200, partial ? "Partial Content" : "OK",
                    GetContentType(extension), remaining, extraHeaders);
                if (headOnly || remaining == 0) return;

                file.Position = start;
                byte[] buffer = new byte[65536];
                while (remaining > 0)
                {
                    int read = file.Read(buffer, 0, (int)Math.Min(buffer.Length, remaining));
                    if (read == 0) break;
                    stream.Write(buffer, 0, read);
                    remaining -= read;
                }
            }
        }

        private static bool PrefixMatches(FileStream file, long count, string digest)
        {
            using (var hash = System.Security.Cryptography.SHA256.Create())
            {
                byte[] buffer = new byte[128 * 1024];
                while (count > 0)
                {
                    int read = file.Read(buffer, 0, (int)Math.Min(count, buffer.Length));
                    if (read == 0) return false;
                    hash.TransformBlock(buffer, 0, read, buffer, 0);
                    count -= read;
                }
                hash.TransformFinalBlock(buffer, 0, 0);
                return BitConverter.ToString(hash.Hash).Replace("-", "").Equals(digest, StringComparison.OrdinalIgnoreCase);
            }
        }

        private static bool TryParseRange(string value, long length, out long start, out long end)
        {
            start = 0;
            end = length - 1;
            if (length == 0 || !value.StartsWith("bytes=", StringComparison.OrdinalIgnoreCase)) return false;

            string bounds = value.Substring(6);
            int dash = bounds.IndexOf('-');
            if (dash < 0 || bounds.IndexOf(',') >= 0) return false;

            string upper = bounds.Substring(dash + 1);
            if (dash == 0)
            {
                long suffix;
                if (!TryParseNumber(upper, out suffix) || suffix == 0) return false;
                start = length - Math.Min(length, suffix);
                return true;
            }

            if (!TryParseNumber(bounds.Substring(0, dash), out start) || start >= length) return false;
            if (upper.Length == 0) return true;
            if (!TryParseNumber(upper, out end) || end < start) return false;
            end = Math.Min(end, length - 1);
            return true;
        }

        private void HandleUpload(TcpClient client, NetworkStream stream, Request request, string fileName)
        {
            if (request.ContentLength < 0 || request.ContentLength > 2L * 1024 * 1024 * 1024)
            {
                SendJsonError(stream, 400, "Bad Request", "Invalid size");
                return;
            }

            string safeName = string.IsNullOrWhiteSpace(fileName) ? "upload.bin" : fileName;
            if (!PathGuard.IsOrdinaryComponent(safeName))
            {
                SendJsonError(stream, 400, "Bad Request", "Invalid file name");
                return;
            }

            string receiveRoot = ReceiveRoot;
            if (string.IsNullOrWhiteSpace(receiveRoot))
            {
                SendJsonError(stream, 403, "Forbidden", "Receive folder is not configured");
                return;
            }

            string destination;
            try
            {
                receiveRoot = PathGuard.Normalize(receiveRoot);
                Directory.CreateDirectory(receiveRoot);
                string folder;
                if (!PathGuard.TryResolve(receiveRoot, "", out folder))
                {
                    SendJsonError(stream, 403, "Forbidden", "Invalid receive folder");
                    return;
                }

                destination = ReceiveFile(client, stream, request, folder, safeName);
            }
            catch (EndOfStreamException)
            {
                SendJsonError(stream, 400, "Bad Request", "Incomplete upload");
                return;
            }
            catch (PathTooLongException)
            {
                SendJsonError(stream, 400, "Bad Request", "File name is too long");
                return;
            }
            catch (ArgumentException)
            {
                SendJsonError(stream, 400, "Bad Request", "Invalid receive path");
                return;
            }
            catch (NotSupportedException)
            {
                SendJsonError(stream, 400, "Bad Request", "Invalid receive path");
                return;
            }
            catch (UnauthorizedAccessException)
            {
                SendJsonError(stream, 500, "Internal Server Error", "Cannot write to the receive folder");
                return;
            }
            catch (IOException)
            {
                SendJsonError(stream, 500, "Internal Server Error", "Could not save upload");
                return;
            }

            if (destination == null) return;
            var handler = OnFileReceived;
            if (handler != null)
            {
                try { handler(destination); } catch (InvalidOperationException) { }
            }
            SendText(stream, 200, "OK", JsonType,
                "{\"ok\":true,\"saved\":\"" + JsonEscape(Path.GetFileName(destination)) + "\"}");
        }

        private string ReceiveFile(TcpClient client, NetworkStream stream, Request request, string folder, string name)
        {
            string temporary = Path.Combine(folder, "." + Guid.NewGuid().ToString("N") + ".part");
            FileStream output = new FileStream(temporary, FileMode.CreateNew, FileAccess.Write, FileShare.None);
            try
            {
                using (output)
                {
                    if (!ReadBody(stream, request, output)) throw new EndOfStreamException();
                }

                string stem = Path.GetFileNameWithoutExtension(name);
                string extension = Path.GetExtension(name);
                for (int i = 0; ; i++)
                {
                    string candidate = i == 0 ? name : stem + " (" + i.ToString(CultureInfo.InvariantCulture) + ")" + extension;
                    string destination = Path.Combine(folder, candidate);

                    // Serialize the final move with Stop, never the network transfer.
                    lock (_connectionLock)
                    {
                        if (!_clients.Contains(client)) return null;
                        try
                        {
                            File.Move(temporary, destination);
                            return destination;
                        }
                        catch (IOException ex)
                        {
                            int win32Error = ex.HResult & 0xffff;
                            if (win32Error != 80 && win32Error != 183
                                && !File.Exists(destination) && !Directory.Exists(destination)) throw;
                        }
                    }
                }
            }
            finally
            {
                try { File.Delete(temporary); }
                catch (IOException) { }
                catch (UnauthorizedAccessException) { }
            }
        }

        private static bool ReadBody(NetworkStream stream, Request request, Stream output)
        {
            int available = (int)Math.Min(request.ContentLength, request.BufferedLength - request.BodyStart);
            output.Write(request.Buffer, request.BodyStart, available);
            long remaining = request.ContentLength - available;
            if (remaining == 0) return true;

            byte[] buffer = new byte[65536];
            while (remaining > 0)
            {
                int read;
                try { read = stream.Read(buffer, 0, (int)Math.Min(buffer.Length, remaining)); }
                catch (IOException) { return false; }
                if (read == 0) return false;
                output.Write(buffer, 0, read);
                remaining -= read;
            }
            return true;
        }

        private static string ReadTextBody(NetworkStream stream, Request request, int maxLength, Encoding encoding = null)
        {
            if (request.ContentLength <= 0 || request.ContentLength > maxLength) return null;
            using (MemoryStream body = new MemoryStream((int)request.ContentLength))
            {
                if (!ReadBody(stream, request, body)) return null;
                try { return (encoding ?? Encoding.UTF8).GetString(body.GetBuffer(), 0, (int)body.Length); }
                catch (DecoderFallbackException) { return null; }
            }
        }

        private void HandleGetMessages(NetworkStream stream, string sinceParam, string session)
        {
            long since;
            TryParseNumber(sinceParam, out since);
            StringBuilder json = new StringBuilder();
            lock (_msgLock)
            {
                long maxId = _messages.Count == 0 ? 0 : _messages[_messages.Count - 1].Id;
                bool reset = (!string.IsNullOrEmpty(session) && session != SessionId) || since > maxId;
                json.Append("{\"session\":\"").Append(SessionId).Append("\",\"reset\":")
                    .Append(reset ? "true" : "false").Append(",\"messages\":[");
                bool first = true;
                foreach (ChatMessage msg in _messages)
                {
                    if (!reset && msg.Id <= since) continue;
                    if (!first) json.Append(',');
                    first = false;
                    json.Append("{\"id\":").Append(msg.Id)
                        .Append(",\"sender\":\"").Append(JsonEscape(msg.Sender))
                        .Append("\",\"text\":\"").Append(JsonEscape(msg.Text))
                        .Append("\",\"time\":\"").Append(JsonEscape(msg.Time)).Append("\"}");
                }
            }
            json.Append("]}");
            SendText(stream, 200, "OK", JsonType, json.ToString());
        }

        private void HandlePostMessage(NetworkStream stream, Request request)
        {
            string body = ReadTextBody(stream, request, 1024 * 1024);
            if (body == null)
            {
                SendJsonError(stream, 400, "Bad Request", "Invalid message body");
                return;
            }

            ChatMessage message = AddMessage("iPad", body);
            SendText(stream, 200, "OK", JsonType,
                "{\"ok\":true,\"id\":" + (message == null ? 0 : message.Id) + ",\"session\":\"" + SessionId + "\"}");
        }

        private void HandleGetProgress(NetworkStream stream, string series)
        {
            if (string.IsNullOrEmpty(series))
            {
                SendJsonError(stream, 400, "Bad Request", "Missing comic series");
                return;
            }

            ComicProgressStore.Progress progress;
            try { progress = ComicProgressStore.Read(ProgressKey(series)); }
            catch (Exception ex)
            {
                if (!IsProgressError(ex)) throw;
                SendJsonError(stream, 500, "Internal Server Error", "Could not read comic progress");
                return;
            }

            SendText(stream, 200, "OK", JsonType, new JavaScriptSerializer().Serialize(new {
                series = series, found = !String.IsNullOrEmpty(progress.Path), path = progress.Path ?? "",
                page = progress.Page, mode = progress.Mode ?? "", favorite = progress.Favorite
            }));
        }

        private void HandleFavorite(NetworkStream stream, Request request)
        {
            string body = ReadTextBody(stream, request, 32768);
            string series = GetQueryParam(body, "series");
            string root = ShareRoot;
            bool favorite;
            if (!bool.TryParse(GetQueryParam(body, "favorite"), out favorite)
                || !ComicLibrary.ValidChapter(root, series, GetQueryParam(body, "path")))
            {
                SendJsonError(stream, 400, "Bad Request", "Invalid book");
                return;
            }
            ComicProgressStore.Update(root + "|" + series, null, 0, 0, null, favorite);
            SendText(stream, 200, "OK", JsonType, "{\"ok\":true}");
        }

        private void HandleSaveProgress(NetworkStream stream, Request request)
        {
            string body = ReadTextBody(stream, request, 32768);
            string series = GetQueryParam(body, "series");
            string chapter = GetQueryParam(body, "path");
            int page;
            if (string.IsNullOrEmpty(series) || chapter == null
                || !int.TryParse(GetQueryParam(body, "page"), NumberStyles.None, CultureInfo.InvariantCulture, out page))
            {
                SendJsonError(stream, 400, "Bad Request", "Invalid comic progress");
                return;
            }

            string root = ShareRoot;
            string mode = GetQueryParam(body, "mode");
            int total;
            int.TryParse(GetQueryParam(body, "total"), out total);
            if (!ComicLibrary.ValidChapter(root, series, chapter)
                || (mode != null && mode != "webtoon" && mode != "page") || total < 0 || (total > 0 && page >= total))
            {
                SendJsonError(stream, 400, "Bad Request", "Invalid comic chapter");
                return;
            }
            try { ComicProgressStore.Update(root + "|" + series, chapter, page, total, mode, null); }
            catch (Exception ex)
            {
                if (!IsProgressError(ex)) throw;
                SendJsonError(stream, 500, "Internal Server Error", "Could not save comic progress");
                return;
            }

            SendText(stream, 200, "OK", JsonType, "{\"ok\":true}");
        }

        private string ProgressKey(string series)
        {
            // Different libraries can contain the same relative series name.
            string root = ShareRoot;
            return (string.IsNullOrWhiteSpace(root) ? "" : PathGuard.Normalize(root)) + "|" + series;
        }

        private static bool IsProgressError(Exception ex)
        {
            return ex is IOException || ex is UnauthorizedAccessException
                || ex is ArgumentException || ex is InvalidOperationException;
        }

        private static string GetQueryParam(string query, string key)
        {
            if (string.IsNullOrEmpty(query)) return null;
            foreach (string pair in query.Split('&'))
            {
                int separator = pair.IndexOf('=');
                if (separator > 0 && pair.Substring(0, separator).Equals(key, StringComparison.OrdinalIgnoreCase))
                    return Uri.UnescapeDataString(pair.Substring(separator + 1).Replace('+', ' '));
            }
            return null;
        }

        private static bool TryParseNumber(string value, out long number)
        {
            return long.TryParse(value, NumberStyles.None, CultureInfo.InvariantCulture, out number);
        }

        private static string GetContentType(string extension)
        {
            switch (extension)
            {
                case ".pdf": return "application/pdf";
                case ".txt": return "text/plain; charset=utf-8";
                case ".md": return "text/markdown; charset=utf-8";
                case ".png": return "image/png";
                case ".jpg": case ".jpeg": return "image/jpeg";
                case ".gif": return "image/gif";
                case ".webp": return "image/webp";
                case ".bmp": return "image/bmp";
                case ".zip": return "application/zip";
                case ".mp4": return "video/mp4";
                case ".m4v": return "video/x-m4v";
                case ".mov": return "video/quicktime";
                case ".webm": return "video/webm";
                case ".mp3": return "audio/mpeg";
                case ".m4a": return "audio/mp4";
                default: return "application/octet-stream";
            }
        }

        private static string JsonEscape(string s)
        {
            if (s == null) return "";
            StringBuilder sb = new StringBuilder(s.Length + 8);
            foreach (char c in s)
            {
                switch (c)
                {
                    case '\\': sb.Append("\\\\"); break;
                    case '"': sb.Append("\\\""); break;
                    case '\r': sb.Append("\\r"); break;
                    case '\n': sb.Append("\\n"); break;
                    case '\t': sb.Append("\\t"); break;
                    default:
                        if (c < 32) sb.AppendFormat("\\u{0:X4}", (int)c);
                        else sb.Append(c);
                        break;
                }
            }
            return sb.ToString();
        }

        private static void SendJsonError(NetworkStream stream, int code, string status, string error)
        {
            SendText(stream, code, status, JsonType, "{\"ok\":false,\"error\":\"" + JsonEscape(error) + "\"}");
        }

        private static void SendNotFound(NetworkStream stream, bool headOnly)
        {
            const string body = "Not Found";
            if (headOnly) WriteHeaders(stream, 404, "Not Found", TextType, body.Length, "");
            else SendText(stream, 404, "Not Found", TextType, body);
        }

        private static void SendText(NetworkStream stream, int code, string status, string ctype, string body)
        {
            byte[] bytes = Encoding.UTF8.GetBytes(body);
            WriteHeaders(stream, code, status, ctype, bytes.Length, "");
            stream.Write(bytes, 0, bytes.Length);
        }

        private static void WriteHeaders(NetworkStream stream, int code, string status, string contentType,
            long contentLength, string extraHeaders)
        {
            string header = string.Format(CultureInfo.InvariantCulture,
                "HTTP/1.1 {0} {1}\r\nContent-Type: {2}\r\nContent-Length: {3}\r\n{4}"
                + "X-Content-Type-Options: nosniff\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n",
                code, status, contentType, contentLength, extraHeaders);
            byte[] bytes = Encoding.ASCII.GetBytes(header);
            stream.Write(bytes, 0, bytes.Length);
        }

        public void Dispose()
        {
            Stop();
        }

    }
}
