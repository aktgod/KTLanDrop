using System;
using System.Collections.Generic;
using System.Globalization;
using System.IO;
using System.Text.RegularExpressions;
using System.Web.Script.Serialization;
using Commit = KTLanDrop.CompanionUploadStore.Commit;
using Session = KTLanDrop.CompanionUploadStore.Session;

namespace KTLanDrop
{
    internal sealed class CompanionUploadManager
    {
        internal const int ChunkSize = 4194304;
        private const long MaxSize = 1L << 40;
        private const long Quota = 8L << 30;
        private static readonly object Sync = new object();
        private static CompanionUploadStore store;
        private readonly Func<string> currentRoot;
        private string root;
        private string library;

        internal CompanionUploadManager(Func<string> getRoot)
        {
            currentRoot = getRoot;
        }

        internal static void Start()
        {
            lock (Sync)
            {
                // Companion storage failures must not prevent the web server from starting.
                try
                {
                    store = new CompanionUploadStore();
                    store.Recover();
                }
                catch (Exception) { store = null; }
            }
        }

        internal sealed class Failure : Exception
        {
            internal readonly int Status;
            internal readonly object Body;

            internal Failure(int status, string code, string message, object details = null) : base(message)
            {
                Status = status;
                Body = details ?? new { ok = false, code, error = message };
            }
        }

        private static string RootPath(string value)
        {
            if (string.IsNullOrWhiteSpace(value)) return "";
            try
            {
                string rootPath = PathGuard.Normalize(value);
                string resolved;
                bool missing;
                if (PathGuard.TryResolve(rootPath, "", out resolved, out missing))
                    return Directory.Exists(resolved) ? resolved : "";
                if (!missing) return "";
                Directory.CreateDirectory(rootPath);
                return PathGuard.TryResolve(rootPath, "", out resolved) ? resolved : "";
            }
            catch (ArgumentException) { return ""; }
            catch (NotSupportedException) { return ""; }
            catch (IOException) { return ""; }
            catch (UnauthorizedAccessException) { return ""; }
        }

        private static void CheckLibrary(string expected, string current)
        {
            if (expected == current) return;
            const string message = "Receive library has changed.";
            throw new Failure(409, "library_mismatch", message, new {
                ok = false, code = "library_mismatch", error = message,
                expectedLibraryId = expected, currentLibraryId = current });
        }

        private static Dictionary<string, object> Parse(string body)
        {
            try
            {
                var parser = new JavaScriptSerializer { RecursionLimit = 8 };
                var data = parser.DeserializeObject(body) as Dictionary<string, object>;
                if (data != null) return data;
            }
            catch (ArgumentException) { }
            catch (InvalidOperationException) { }
            throw new Failure(400, "invalid_json", "Expected a JSON object.");
        }

        private static string Field(Dictionary<string, object> data, string name)
        {
            object value;
            return data.TryGetValue(name, out value) ? value as string : null;
        }

        private static long Integer(Dictionary<string, object> data, string name, long fallback)
        {
            object value;
            if (!data.TryGetValue(name, out value)) return fallback;
            if (value is int || value is long) return Convert.ToInt64(value);
            throw new Failure(400, name == "size" ? "invalid_size" : "invalid_timestamp", "Expected an integer.");
        }

        internal object Execute(string operation, string id, string offset, string body, byte[] chunk,
            out string receivedFile)
        {
            receivedFile = null;
            // Network reads happen before this lock. Serialize disk mutations across all server
            // instances so concurrent completes cannot publish two copies of the same content.
            lock (Sync)
            {
                try
                {
                    if (store == null) store = new CompanionUploadStore();
                    store.Recover();
                    root = RootPath(currentRoot());
                    library = store.Library(root);
                    switch (operation)
                    {
                        case "info":
                            return new { ok = true, protocolVersion = 1, pcId = store.PcId,
                                pcName = Environment.MachineName, libraryId = library,
                                receiveConfigured = root.Length != 0, receiveRootName = Path.GetFileName(root),
                                chunkSizeBytes = ChunkSize, maxFileSizeBytes = MaxSize };
                        case "init":
                            if (root.Length == 0)
                                throw new Failure(403, "receive_not_configured", "Invalid receive folder.");
                            return Init(Parse(body));
                        case "status":
                            return Uploading(Find(id));
                        case "chunk":
                            return WriteChunk(Find(id), offset, chunk);
                        case "complete":
                            return Complete(Field(Parse(body), "uploadId"), out receivedFile);
                        default:
                            throw new Failure(404, "not_found", "Unknown companion endpoint.");
                    }
                }
                catch (Failure) { throw; }
                catch (Exception)
                {
                    // Discard in-memory changes on failed atomic saves. Reload pending intents on retry.
                    store = null;
                    throw new Failure(500, "storage_error", "Cannot read or write companion storage.");
                }
            }
        }

        private static bool ValidId(string id)
        {
            Guid parsed;
            return Guid.TryParseExact(id, "N", out parsed);
        }

        private Session Find(string id)
        {
            if (ValidId(id))
            {
                Session session = root.Length == 0 ? null : store.LoadSession(root, id);
                if (session != null) return session;
                Commit committed = store.Completed(id);
                string expected = committed == null ? store.OtherLibrary(library, id) : committed.libraryId;
                if (expected != null) CheckLibrary(expected, library);
            }
            throw new Failure(404, "upload_not_found", "Unknown or expired upload.");
        }

        private static object Uploading(Session session)
        {
            return new { ok = true, status = "uploading", session.uploadId, session.libraryId,
                receivedBytes = session.ConfirmedBytes, session.size, chunkSizeBytes = ChunkSize };
        }

        private static string Archive(Session session)
        {
            if (session.category == "music") return "Music";
            if (session.category == "shared") return "Shared";
            if (session.category != "photo" && session.category != "video")
                throw new Failure(400, "invalid_category", "Unknown media category.");
            DateTime date = DateTime.Now;
            if (session.takenAtMs > 0)
            {
                if (session.takenAtMs > 253402300799999L)
                    throw new Failure(400, "invalid_timestamp", "Timestamp out of range.");
                date = new DateTime(1970, 1, 1, 0, 0, 0, DateTimeKind.Utc)
                    .AddMilliseconds(session.takenAtMs).ToLocalTime();
            }
            return (session.category == "photo" ? "Photos/" : "Videos/")
                + date.ToString("yyyy-MM", CultureInfo.InvariantCulture);
        }

        private static void ValidateName(string name)
        {
            if (string.IsNullOrWhiteSpace(name) || !PathGuard.IsOrdinaryComponent(name))
                throw new Failure(400, "invalid_file_name", "Invalid file name.");
        }

        private string EnsureFolder(string relative)
        {
            string folder = root;
            foreach (string component in relative.Split('/'))
            {
                string next = Path.Combine(folder, component);
                string path = PathGuard.RelativePath(root, next);
                bool missing;
                if (!PathGuard.TryResolve(root, path, out folder, out missing))
                {
                    if (!missing) throw new Failure(403, "receive_not_configured", "Unsafe receive folder.");
                    Directory.CreateDirectory(next);
                    if (!PathGuard.TryResolve(root, path, out folder))
                        throw new Failure(403, "receive_not_configured", "Invalid receive folder.");
                }
            }
            return folder;
        }

        private object Init(Dictionary<string, object> data)
        {
            Session session = new Session {
                libraryId = library, uploadId = Guid.NewGuid().ToString("N"),
                fileName = Field(data, "fileName"), category = Field(data, "category"),
                size = Integer(data, "size", -1), takenAtMs = Integer(data, "takenAtMs", 0),
                sha256 = (Field(data, "sha256") ?? "").ToLowerInvariant() };
            ValidateName(session.fileName);
            Archive(session);
            if (session.size < 0 || session.size > MaxSize)
                throw new Failure(400, "invalid_size", "Invalid file size.");
            if (!Regex.IsMatch(session.sha256, @"\A[0-9a-f]{64}\z"))
                throw new Failure(400, "invalid_sha256", "Invalid SHA-256.");

            string duplicate = store.Duplicate(root, session);
            if (duplicate != null)
                return new { ok = true, status = "duplicate", libraryId = library, relativePath = duplicate };

            string folder = EnsureFolder(CompanionUploadStore.Staging);
            FileAttributes attributes = File.GetAttributes(folder);
            if ((attributes & FileAttributes.Hidden) == 0)
                File.SetAttributes(folder, attributes | FileAttributes.Hidden);

            int active = 0;
            long reserved = 0;
            foreach (string path in Directory.EnumerateFiles(folder, "*.meta.json"))
            {
                string id = Path.GetFileNameWithoutExtension(Path.GetFileNameWithoutExtension(path));
                if (!ValidId(id)) continue;
                Session other = store.LoadSession(root, id);
                if (other == null) continue;
                string part;
                if (!ResolvePart(id, out part))
                {
                    CompanionUploadStore.Remove(root, id);
                    continue;
                }
                long length = new FileInfo(part).Length;
                if (length < other.ConfirmedBytes)
                {
                    CompanionUploadStore.Remove(root, id);
                    continue;
                }
                if (other.sha256 == session.sha256 && other.size == session.size
                    && other.category == session.category && other.fileName == session.fileName)
                    return Uploading(other);
                active++;
                reserved += Math.Max(0, other.size - length);
            }
            foreach (string path in Directory.EnumerateFiles(folder, "*.part"))
            {
                FileInfo file = new FileInfo(path);
                if (ValidId(Path.GetFileNameWithoutExtension(path).TrimStart('.'))
                    && file.LastWriteTimeUtc < DateTime.UtcNow.AddDays(-7)
                    && !File.Exists(Path.ChangeExtension(path, ".meta.json")))
                    CompanionUploadStore.TryDelete(path);
                if (File.Exists(path)) reserved += file.Length;
            }
            if (active >= 16 || reserved >= Quota || session.size > Quota - reserved)
                throw new Failure(507, "staging_quota_exceeded", "Staging quota exceeded.");

            string temporary = CompanionUploadStore.Part(root, session.uploadId);
            using (new FileStream(temporary, FileMode.CreateNew, FileAccess.Write, FileShare.None)) { }
            try { store.SaveSession(root, session); }
            catch { CompanionUploadStore.TryDelete(temporary); throw; }
            return Uploading(session);
        }

        private bool ResolvePart(string id, out string path)
        {
            return PathGuard.TryResolve(root, Path.Combine(CompanionUploadStore.Staging, id + ".part"), out path)
                && File.Exists(path);
        }

        private static Failure Incomplete(Session session)
        {
            const string message = "Upload is incomplete.";
            return new Failure(409, "incomplete_upload", message, new {
                ok = false, code = "incomplete_upload", error = message, receivedBytes = session.ConfirmedBytes });
        }

        private object WriteChunk(Session session, string position, byte[] chunk)
        {
            long offset;
            if (!long.TryParse(position, NumberStyles.None, CultureInfo.InvariantCulture, out offset)
                || offset != session.ConfirmedBytes)
            {
                const string message = "Unexpected chunk offset.";
                throw new Failure(409, "offset_mismatch", message, new {
                    ok = false, code = "offset_mismatch", error = message, receivedBytes = session.ConfirmedBytes });
            }
            if (chunk.Length > session.size - offset)
                throw new Failure(400, "chunk_out_of_range", "Chunk exceeds file size.");
            string part;
            if (!ResolvePart(session.uploadId, out part)) throw Incomplete(session);
            using (FileStream output = new FileStream(part, FileMode.Open, FileAccess.Write, FileShare.None))
            {
                if (output.Length < offset) throw Incomplete(session);
                output.Seek(offset, SeekOrigin.Begin);
                output.Write(chunk, 0, chunk.Length);
                output.Flush(true);
            }
            session.ConfirmedBytes = offset + chunk.Length;
            store.SaveSession(root, session);
            return new { ok = true, session.uploadId, receivedBytes = session.ConfirmedBytes, session.size };
        }

        private static object Receipt(Commit entry)
        {
            return new { ok = true, entry.status, entry.uploadId, entry.libraryId,
                relativePath = entry.targetRelativePath };
        }

        private object Complete(string id, out string receivedFile)
        {
            receivedFile = null;
            Commit prior = store.Completed(id);
            if (prior != null)
            {
                CheckLibrary(prior.libraryId, library);
                return Receipt(prior);
            }
            Session session = Find(id);
            string part;
            if (session.ConfirmedBytes != session.size || !ResolvePart(id, out part)) throw Incomplete(session);
            bool matches;
            using (FileStream file = new FileStream(part, FileMode.Open, FileAccess.ReadWrite, FileShare.None))
            {
                if (file.Length < session.size) throw Incomplete(session);
                if (file.Length > session.size) file.SetLength(session.size);
                file.Position = 0;
                matches = CompanionUploadStore.Matches(file, session);
            }
            if (!matches)
            {
                CompanionUploadStore.Remove(root, id);
                throw new Failure(422, "sha256_mismatch", "SHA-256 verification failed.");
            }

            Commit entry = new Commit { uploadId = id, libraryId = library, sha256 = session.sha256,
                size = session.size, targetRelativePath = store.Duplicate(root, session), status = "duplicate" };
            CheckLibrary(library, store.Library(RootPath(currentRoot())));
            if (entry.targetRelativePath != null)
            {
                store.Finish(root, entry);
                return Receipt(entry);
            }

            ValidateName(session.fileName);
            string folder = EnsureFolder(Archive(session));
            string stem = Path.GetFileNameWithoutExtension(session.fileName);
            string extension = Path.GetExtension(session.fileName);
            entry.status = "completed";
            for (int i = 0; ; i++)
            {
                string name = i == 0 ? session.fileName : stem + " (" + i + ")" + extension;
                string destination = Path.Combine(folder, name);
                if (File.Exists(destination) || Directory.Exists(destination)) continue;
                entry.targetRelativePath = PathGuard.RelativePath(root, destination);
                store.BeginCommit(entry);
                try { File.Move(part, destination); }
                catch (IOException)
                {
                    if (!File.Exists(destination) && !Directory.Exists(destination)) throw;
                    // Another writer won the name after the existence check.
                    store.Recover();
                    Commit recovered = store.Completed(id);
                    if (recovered != null) return Receipt(recovered);
                    continue;
                }
                store.Finish(root, entry);
                receivedFile = destination;
                return Receipt(entry);
            }
        }
    }
}
