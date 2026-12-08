using System;
using System.Collections.Generic;
using System.IO;
using System.Text;
using System.Web.Script.Serialization;

namespace KTLanDrop
{
    public static class ComicProgressStore
    {
        private sealed class Progress
        {
            public string Path { get; set; }
            public int Page { get; set; }
        }

        private static readonly object Sync = new object();
        private static readonly string StorePath = Path.Combine(
            Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),
            "KTLanDrop", "comic_progress.json");
        private static readonly JavaScriptSerializer Serializer = new JavaScriptSerializer();
        private static Dictionary<string, Progress> _entries;

        public static bool GetProgress(string series, out string chapterPath, out int page)
        {
            lock (Sync)
            {
                EnsureLoaded();
                Progress progress;
                if (series != null && _entries.TryGetValue(series, out progress) && progress != null)
                {
                    chapterPath = progress.Path ?? "";
                    page = progress.Page;
                    return true;
                }

                chapterPath = "";
                page = 0;
                return false;
            }
        }

        public static void SaveProgress(string series, string chapterPath, int page)
        {
            if (string.IsNullOrEmpty(series)) throw new ArgumentException("Missing series.", "series");
            if (chapterPath == null) throw new ArgumentNullException("chapterPath");
            if (page < 0) throw new ArgumentOutOfRangeException("page");

            lock (Sync)
            {
                EnsureLoaded();
                Progress current;
                if (_entries.TryGetValue(series, out current) && current != null
                    && current.Path == chapterPath && current.Page == page) return;

                Dictionary<string, Progress> updated = new Dictionary<string, Progress>(
                    _entries, StringComparer.OrdinalIgnoreCase);
                updated[series] = new Progress { Path = chapterPath, Page = page };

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
