using System;
using System.Collections.Generic;
using System.Globalization;
using System.IO;
using System.Security.Cryptography;
using System.Text;
using System.Web.Script.Serialization;

namespace KTLanDrop
{
    // Accessed under the manager's process-wide lock, including during server restarts.
    internal sealed class CompanionUploadStore
    {
        internal const string Staging = ".ktlandrop-staging";
        private static string ResolveDirectoryPath()
        {
            string custom = Environment.GetEnvironmentVariable("KTLANDROP_STORE_DIR");
            if (!string.IsNullOrWhiteSpace(custom)) return Path.GetFullPath(custom.Trim());
            return Path.Combine(
                Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "KTLanDrop");
        }

        private static readonly string DirectoryPath = ResolveDirectoryPath();
        private static readonly string MetaPath = Path.Combine(DirectoryPath, "companion_meta.json");
        private static readonly string IndexPath = Path.Combine(DirectoryPath, "companion_index.json");
        private readonly JavaScriptSerializer json = new JavaScriptSerializer { MaxJsonLength = int.MaxValue };

        private sealed class Metadata
        {
            public string pcId = Guid.NewGuid().ToString("N");
            public Dictionary<string, string> libraries = new Dictionary<string, string>();
        }

        internal class Commit
        {
            public string uploadId { get; set; }
            public string libraryId { get; set; }
            public string sha256 { get; set; }
            public long size { get; set; }
            public string targetRelativePath { get; set; }
            public string status { get; set; }

            internal string Key { get { return sha256 + ":" + size.ToString(CultureInfo.InvariantCulture); } }
        }

        internal sealed class Session : Commit
        {
            public string fileName { get; set; }
            public string category { get; set; }
            public long takenAtMs { get; set; }
            public long ConfirmedBytes { get; set; }
            public DateTime LastActivityUtc { get; set; }
        }

        private sealed class Index
        {
            public Dictionary<string, Dictionary<string, string>> entries =
                new Dictionary<string, Dictionary<string, string>>();
            public List<Commit> pendingCommits = new List<Commit>();
            public List<Commit> completedUploads = new List<Commit>();
        }

        private readonly Metadata meta;
        private readonly Index index;
        internal string PcId { get { return meta.pcId; } }

        internal CompanionUploadStore()
        {
            Directory.CreateDirectory(DirectoryPath);
            if (File.Exists(MetaPath))
                meta = Read<Metadata>(MetaPath);
            else
            {
                meta = new Metadata();
                Save(MetaPath, meta);
            }
            meta.libraries = new Dictionary<string, string>(meta.libraries, StringComparer.OrdinalIgnoreCase);
            index = File.Exists(IndexPath) ? Read<Index>(IndexPath) : new Index();
        }

        internal string Library(string root)
        {
            if (root.Length == 0) return "";
            string id;
            if (!meta.libraries.TryGetValue(root, out id))
            {
                id = Guid.NewGuid().ToString("N");
                meta.libraries.Add(root, id);
                Save(MetaPath, meta);
            }
            return id;
        }

        private T Read<T>(string path) where T : class
        {
            T value = json.Deserialize<T>(File.ReadAllText(path, Encoding.UTF8));
            if (value == null) throw new InvalidDataException("Empty companion metadata.");
            return value;
        }

        private void Save(string path, object value)
        {
            string temp = Path.Combine(Path.GetDirectoryName(path), "." + Guid.NewGuid().ToString("N") + ".part");
            try
            {
                byte[] bytes = Encoding.UTF8.GetBytes(json.Serialize(value));
                using (FileStream file = new FileStream(temp, FileMode.CreateNew, FileAccess.Write, FileShare.None))
                {
                    file.Write(bytes, 0, bytes.Length);
                    file.Flush(true);
                }
                if (File.Exists(path)) File.Replace(temp, path, null);
                else File.Move(temp, path);
            }
            finally { TryDelete(temp); }
        }

        internal static void TryDelete(string path)
        {
            try { File.Delete(path); }
            catch (IOException) { }
            catch (UnauthorizedAccessException) { }
        }

        internal static string Part(string root, string id)
        {
            return Path.Combine(root, Staging, id + ".part");
        }

        private static string SessionPath(string root, string id)
        {
            return Path.Combine(root, Staging, id + ".meta.json");
        }

        internal static void Remove(string root, string id)
        {
            string folder;
            if (!PathGuard.TryResolve(root, Staging, out folder)) return;
            TryDelete(Part(root, id));
            TryDelete(SessionPath(root, id));
        }

        internal void SaveSession(string root, Session session)
        {
            session.LastActivityUtc = DateTime.UtcNow;
            Save(SessionPath(root, session.uploadId), session);
        }

        internal Session LoadSession(string root, string id)
        {
            string path;
            if (!PathGuard.TryResolve(root, Path.Combine(Staging, id + ".meta.json"), out path)) return null;
            Session session = Read<Session>(path);
            if (session.uploadId != id || session.libraryId != Library(root)) return null;
            if (session.LastActivityUtc < DateTime.UtcNow.AddDays(-7) || Completed(id) != null)
            {
                Remove(root, id);
                return null;
            }
            return session;
        }

        internal string OtherLibrary(string current, string id)
        {
            foreach (var pair in meta.libraries)
            {
                string path;
                if (pair.Value != current && PathGuard.TryResolve(pair.Key,
                    Path.Combine(Staging, id + ".meta.json"), out path)) return pair.Value;
            }
            return null;
        }

        internal static bool Matches(Stream file, Commit entry)
        {
            if (file.Length != entry.size) return false;
            using (SHA256 hash = SHA256.Create())
                return BitConverter.ToString(hash.ComputeHash(file)).Replace("-", "")
                    .Equals(entry.sha256, StringComparison.OrdinalIgnoreCase);
        }

        private static bool Verify(string root, string relative, Commit entry)
        {
            string path;
            if (!PathGuard.TryResolve(root, relative, out path) || !File.Exists(path)) return false;
            using (FileStream file = File.OpenRead(path)) return Matches(file, entry);
        }

        internal string Duplicate(string root, Commit entry)
        {
            Dictionary<string, string> files;
            string relative;
            if (!index.entries.TryGetValue(entry.libraryId, out files)
                || !files.TryGetValue(entry.Key, out relative)) return null;
            if (Verify(root, relative, entry)) return relative;
            files.Remove(entry.Key);
            Save(IndexPath, index);
            return null;
        }

        internal Commit Completed(string id)
        {
            return index.completedUploads.Find(item => item.uploadId == id);
        }

        internal void BeginCommit(Commit entry)
        {
            index.pendingCommits.Add(entry);
            Save(IndexPath, index);
        }

        internal void Finish(string root, Commit entry)
        {
            Dictionary<string, string> files;
            if (!index.entries.TryGetValue(entry.libraryId, out files))
            {
                files = new Dictionary<string, string>();
                index.entries.Add(entry.libraryId, files);
            }
            files[entry.Key] = entry.targetRelativePath;
            index.pendingCommits.RemoveAll(item => item.uploadId == entry.uploadId);
            index.completedUploads.Add(entry);
            if (index.completedUploads.Count > 256) index.completedUploads.RemoveAt(0);
            Save(IndexPath, index);
            Remove(root, entry.uploadId);
        }

        internal void Recover()
        {
            foreach (Commit entry in index.pendingCommits.ToArray())
            {
                foreach (var pair in meta.libraries)
                {
                    if (pair.Value != entry.libraryId) continue;
                    string root = pair.Key;
                    if (!Directory.Exists(root)) break; // Removable library currently offline.
                    if (Verify(root, entry.targetRelativePath, entry))
                    {
                        entry.status = "completed";
                        Finish(root, entry);
                    }
                    else
                    {
                        index.pendingCommits.Remove(entry);
                        Save(IndexPath, index);
                    }
                    break;
                }
            }
        }
    }
}
