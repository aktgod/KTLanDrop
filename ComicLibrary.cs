using System;
using System.Collections.Generic;
using System.IO;
using System.IO.Compression;
using System.Web.Script.Serialization;

namespace KTLanDrop
{
    // Only cache filesystem metadata. Progress and favorites are fetched afresh on every visit.
    internal sealed class ComicLibrary
    {
        private sealed class Book
        {
            public string Series, First, Cover;
        }

        private readonly object sync = new object();
        private string cachedRoot;
        private DateTime scanned;
        private Dictionary<string, Book> books;
        private bool partial;

        private static bool Visible(FileSystemInfo item)
        {
            return !item.Name.StartsWith(".") &&
                (item.Attributes & (FileAttributes.Hidden | FileAttributes.System | FileAttributes.ReparsePoint)) == 0;
        }

        private static bool DownloaderFolder(string name)
        {
            return String.Equals(name, "jm", StringComparison.OrdinalIgnoreCase)
                || String.Equals(name, "bika", StringComparison.OrdinalIgnoreCase);
        }

        private static bool LibraryName(string name)
        {
            if (DownloaderFolder(name)) return true;
            switch (name.ToLowerInvariant())
            {
                case "comic": case "comics": case "manga": case "漫画": case "漫画库": return true;
                default: return false;
            }
        }

        private static bool LooksLikeChapter(string name)
        {
            return name.StartsWith("第") || name.StartsWith("Chapter", StringComparison.OrdinalIgnoreCase)
                || name.StartsWith("Vol.", StringComparison.OrdinalIgnoreCase);
        }

        private static string PageUrl(string path, string entry)
        {
            return "/api/comic/page?path=" + Uri.EscapeDataString(path) + "&entry=" + Uri.EscapeDataString(entry);
        }

        private static string FirstImage(string path)
        {
            string first = null;
            if (Directory.Exists(path))
            {
                foreach (var file in new DirectoryInfo(path).EnumerateFiles())
                    if (Visible(file) && ComicHelper.IsImageFile(file.Name)
                        && (first == null || ComicHelper.NaturalCompare(file.Name, first) < 0)) first = file.Name;
            }
            else if (ComicHelper.IsComicArchive(path))
            {
                using (var zip = ZipFile.OpenRead(path))
                    foreach (var entry in zip.Entries)
                        if (entry.Length > 0 && ComicHelper.IsImageFile(entry.Name)
                            && (first == null || ComicHelper.NaturalCompare(entry.FullName, first) < 0)) first = entry.FullName;
            }
            return first;
        }

        private static string Relative(string root, string full)
        {
            return full == root ? "/" : PathGuard.RelativePath(root, full);
        }

        private void Scan(string root, DirectoryInfo dir, bool inLibrary, int depth, ref int remaining)
        {
            if (depth > 14 || --remaining < 0) { partial = true; return; }
            try
            {
                string verified;
                string series = Relative(root, dir.FullName);
                if (!PathGuard.TryResolve(root, series, out verified)) return;
                var children = new List<DirectoryInfo>();
                var candidates = new List<FileSystemInfo>();
                string cover = null;
                bool direct = false;
                foreach (var item in dir.EnumerateFileSystemInfos())
                {
                    if (!Visible(item)) continue;
                    var sub = item as DirectoryInfo;
                    if (sub != null) children.Add(sub);
                    else if (ComicHelper.IsComicArchive(item.Name)) candidates.Add(item);
                    else if (ComicHelper.IsImageFile(item.Name))
                    {
                        if (ComicHelper.IsCover(item.Name)) cover = item.Name;
                        else direct = true;
                    }
                }
                // A mixed share (e.g. study) may also contain family photos or downloads.
                // Prefer dedicated comic libraries, never walk unrelated siblings in that case.
                bool dedicated = depth == 0 && !inLibrary && children.Exists(d => LibraryName(d.Name));
                if (dedicated) candidates.Clear();
                foreach (var sub in children)
                {
                    if (remaining <= 0) { partial = true; break; }
                    bool library = LibraryName(sub.Name);
                    if (dedicated && !library) continue;
                    if (!library && ComicHelper.HasDirectImages(sub.FullName))
                    {
                        if (inLibrary || cover != null || LooksLikeChapter(sub.Name)) candidates.Add(sub);
                    }
                    else Scan(root, sub, inLibrary || library, depth + 1, ref remaining);
                }
                // Downloader folders group series. Traverse their children but never list the group.
                if (DownloaderFolder(dir.Name)) return;
                if (direct && depth == 0 && (inLibrary || cover != null)) candidates.Add(dir);
                candidates.Sort((a,b) => ComicHelper.NaturalCompare(a.Name,b.Name));
                foreach (var chapter in candidates)
                {
                    string path = Relative(root, chapter.FullName);
                    if (!PathGuard.TryResolve(root, path, out verified)) continue;
                    string first;
                    try { first = FirstImage(verified); }
                    catch (InvalidDataException) { continue; }
                    catch (IOException) { continue; }
                    catch (UnauthorizedAccessException) { continue; }
                    if (first == null) continue;
                    books[series] = new Book { Series = series, First = path,
                        Cover = cover == null ? PageUrl(path, first) : PageUrl(series, cover) };
                    break;
                }
            }
            catch (IOException) { partial = true; }
            catch (UnauthorizedAccessException) { partial = true; }
        }

        internal string List(string root, bool refresh)
        {
            string full;
            if (!PathGuard.TryResolve(root, "/", out full)) return "{\"books\":[],\"unavailable\":true}";
            root = full;
            Dictionary<string, Book> snapshot;
            bool limited;
            lock (sync)
            {
                var age = DateTime.UtcNow - scanned;
                if (root != cachedRoot || age.TotalSeconds >= 60 || (refresh && age.TotalSeconds >= 2))
                {
                    books = new Dictionary<string, Book>(StringComparer.OrdinalIgnoreCase);
                    partial = false;
                    int remaining = 10000;
                    var dir = new DirectoryInfo(root);
                    Scan(root, dir, LibraryName(dir.Name), 0, ref remaining);
                    cachedRoot = root;
                    scanned = DateTime.UtcNow;
                }
                snapshot = new Dictionary<string, Book>(books, StringComparer.OrdinalIgnoreCase);
                limited = partial;
            }
            var progress = ComicProgressStore.Snapshot(root + "|");
            foreach (var item in progress)
            {
                // Old readers sometimes saved a downloader folder as the series.
                if (DownloaderFolder(item.Key == "/" ? Path.GetFileName(root) : Path.GetFileName(item.Key))) continue;
                if (snapshot.ContainsKey(item.Key) || !ValidChapter(root, item.Key, item.Value.Path)) continue;
                string image;
                if (!PathGuard.TryResolve(root, item.Value.Path, out full)) continue;
                try { image = FirstImage(full); }
                catch (InvalidDataException) { continue; }
                catch (IOException) { continue; }
                catch (UnauthorizedAccessException) { continue; }
                if (image != null) snapshot[item.Key] = new Book { Series = item.Key, First = item.Value.Path,
                    Cover = PageUrl(item.Value.Path, image) };
            }
            var result = new List<object>();
            var sorted = new List<Book>(snapshot.Values);
            sorted.Sort((a,b) => ComicHelper.NaturalCompare(a.Series,b.Series));
            foreach (var book in sorted)
            {
                ComicProgressStore.Progress p;
                if (!progress.TryGetValue(book.Series, out p)) p = new ComicProgressStore.Progress();
                bool read = ValidChapter(root, book.Series, p.Path);
                string path = read ? p.Path : book.First;
                string name = Path.GetFileName(path);
                if (ComicHelper.IsComicArchive(name)) name = Path.GetFileNameWithoutExtension(name);
                result.Add(new { series = book.Series, title = book.Series == "/" ? new DirectoryInfo(root).Name : Path.GetFileName(book.Series),
                    path = path, chapter = name, cover = book.Cover, favorite = p.Favorite, mode = p.Mode ?? "",
                    read = read, last = p.Last, page = read ? p.Page : 0, total = read ? p.Total : 0 });
            }
            return new JavaScriptSerializer { MaxJsonLength = 16777216 }.Serialize(new { books = result, partial = limited });
        }

        internal static bool ValidChapter(string root, string series, string chapter)
        {
            string dir, path;
            if (String.IsNullOrEmpty(series) || String.IsNullOrEmpty(chapter)
                || !PathGuard.TryResolve(root, series, out dir) || !Directory.Exists(dir)
                || !PathGuard.TryResolve(root, chapter, out path)) return false;
            if (Relative(root, dir) != series || Relative(root, path) != chapter) return false;
            if (series == "/" && chapter == "/") return true;
            return String.Equals(Path.GetDirectoryName(path), dir, StringComparison.OrdinalIgnoreCase)
                && (Directory.Exists(path) || ComicHelper.IsComicArchive(path));
        }
    }
}
