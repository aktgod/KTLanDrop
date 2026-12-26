using System;
using System.Collections.Generic;
using System.IO;
using System.Text;
using System.Web.Script.Serialization;

namespace KTLanDrop
{
    public static class ComicProgressStore
    {
        public sealed class Progress
        {
            public string Path { get; set; }
            public int Page { get; set; }
            public int Total { get; set; }
            public long Last { get; set; }
            public string Mode { get; set; }
            public bool Favorite { get; set; }
        }

        private static readonly object Sync = new object();
        private static readonly string StorePath = Path.Combine(
            Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),
            "KTLanDrop", "comic_progress.json");
        private static readonly JavaScriptSerializer Serializer = new JavaScriptSerializer { MaxJsonLength = 16777216 };
        private static Dictionary<string, Progress> _entries;

        public static Dictionary<string, Progress> Snapshot(string prefix)
        {
            lock (Sync)
            {
                EnsureLoaded();
                var result = new Dictionary<string, Progress>(StringComparer.OrdinalIgnoreCase);
                foreach (var item in _entries)
                    if (item.Key.StartsWith(prefix, StringComparison.OrdinalIgnoreCase) && item.Value != null)
                        result[item.Key.Substring(prefix.Length)] = item.Value;
                return result;
            }
        }

        public static Progress Read(string key)
        {
            lock (Sync)
            {
                EnsureLoaded();
                Progress value;
                return _entries.TryGetValue(key, out value) && value != null ? value : new Progress();
            }
        }

        // Replace immutable snapshots so a star change never resets a concurrent page update.
        public static void Update(string key, string path, int page, int total, string mode, bool? favorite)
        {
            lock (Sync)
            {
                Progress old = Read(key);
                long now = (DateTime.UtcNow.Ticks - 621355968000000000L) / TimeSpan.TicksPerMillisecond;
                var updated = new Dictionary<string, Progress>(_entries, StringComparer.OrdinalIgnoreCase);
                updated[key] = new Progress {
                    Path = path ?? old.Path, Page = path == null ? old.Page : page,
                    Total = total > 0 ? total : (path == null || path == old.Path ? old.Total : 0),
                    Last = path == null ? old.Last : now, Mode = mode ?? old.Mode,
                    Favorite = favorite ?? old.Favorite
                };

                string directory = Path.GetDirectoryName(StorePath);
                Directory.CreateDirectory(directory);
                string temporary = Path.Combine(directory, "." + Guid.NewGuid().ToString("N") + ".part");
                try
                {
                    File.WriteAllText(temporary, Serializer.Serialize(updated), new UTF8Encoding(false));
                    if (File.Exists(StorePath))
                        File.Replace(temporary, StorePath, null);
                    else
                        File.Move(temporary, StorePath);
                    _entries = updated;
                }
                finally
                {
                    try { File.Delete(temporary); }
                    catch (IOException) { }
                    catch (UnauthorizedAccessException) { }
                }
            }
        }

        private static void EnsureLoaded()
        {
            if (_entries != null) return;
            Dictionary<string, Progress> entries = new Dictionary<string, Progress>(StringComparer.OrdinalIgnoreCase);
            if (File.Exists(StorePath))
            {
                string json = File.ReadAllText(StorePath, Encoding.UTF8);
                Dictionary<string, Progress> saved = Serializer.Deserialize<Dictionary<string, Progress>>(json);
                if (saved != null)
                {
                    foreach (KeyValuePair<string, Progress> item in saved)
                        entries[item.Key] = item.Value;
                }
            }
            _entries = entries;
        }
    }
}
