using System;
using System.Collections.Generic;
using System.Drawing;
using System.IO;
using System.IO.Compression;
using System.Net.Sockets;
using System.Text;

namespace KTLanDrop
{
    public static class ComicHelper
    {
        private static readonly HashSet<string> ImageExts = new HashSet<string>(StringComparer.OrdinalIgnoreCase)
        {
            ".jpg", ".jpeg", ".png", ".webp", ".gif", ".bmp"
        };

        private static readonly HashSet<string> ArchiveExts = new HashSet<string>(StringComparer.OrdinalIgnoreCase)
        {
            ".zip", ".cbz"
        };

        public static bool IsImageFile(string name)
        {
            try { return ImageExts.Contains(Path.GetExtension(name ?? "")); }
            catch (ArgumentException) { return false; }
        }

        public static bool IsComicArchive(string name)
        {
            return ArchiveExts.Contains(Path.GetExtension(name ?? ""));
        }

        public static int NaturalCompare(string a, string b)
        {
            if (a == null && b == null) return 0;
            if (a == null) return -1;
            if (b == null) return 1;

            int ia = 0, ib = 0;
            while (ia < a.Length && ib < b.Length)
            {
                char ca = a[ia], cb = b[ib];
                if (char.IsDigit(ca) && char.IsDigit(cb))
                {
                    while (ia < a.Length && a[ia] == '0') ia++;
                    while (ib < b.Length && b[ib] == '0') ib++;
                    int sa = ia, sb = ib;
                    while (ia < a.Length && char.IsDigit(a[ia])) ia++;
                    while (ib < b.Length && char.IsDigit(b[ib])) ib++;
                    int lenA = ia - sa, lenB = ib - sb;
                    if (lenA != lenB) return lenA.CompareTo(lenB);
                    for (int k = 0; k < lenA; k++)
                    {
                        if (a[sa + k] != b[sb + k]) return a[sa + k].CompareTo(b[sb + k]);
                    }
                    if (sa != sb) return sa.CompareTo(sb);
                }
                else
                {
                    char ua = char.ToUpperInvariant(ca);
                    char ub = char.ToUpperInvariant(cb);
                    if (ua != ub) return ua.CompareTo(ub);
                    ia++;
                    ib++;
                }
            }
            return a.Length.CompareTo(b.Length);
        }

        private class ChapterItem
        {
            public string Name;
            public string RelPath;
            public string Type; // "zip" or "dir"
        }

        internal static bool IsCover(string file)
        {
            string name = Path.GetFileNameWithoutExtension(file).ToLowerInvariant();
            return name == "cover" || name == "folder" || name == "封面";
        }

        internal static bool HasDirectImages(string dirPath)
        {
            try
            {
                foreach (string f in Directory.GetFiles(dirPath))
                {
                    if (IsImageFile(f) && !IsCover(f) && !Path.GetFileName(f).StartsWith(".")
                        && (File.GetAttributes(f) & (FileAttributes.Hidden | FileAttributes.ReparsePoint)) == 0) return true;
                }
            }
            catch { }
            return false;
        }

        private static List<ChapterItem> ScanChaptersInDir(string shareRoot, string parentDir)
        {
            List<ChapterItem> list = new List<ChapterItem>();
            try
            {
                DirectoryInfo di = new DirectoryInfo(parentDir);
                foreach (DirectoryInfo sub in di.GetDirectories())
                {
                    if ((sub.Attributes & (FileAttributes.Hidden | FileAttributes.ReparsePoint)) != 0 || sub.Name.StartsWith(".")) continue;
                    if (HasDirectImages(sub.FullName))
                    {
                        string rel = PathGuard.RelativePath(shareRoot, sub.FullName);
                        list.Add(new ChapterItem { Name = sub.Name, RelPath = rel, Type = "dir" });
                    }
                }
                foreach (FileInfo fi in di.GetFiles())
                {
                    if ((fi.Attributes & (FileAttributes.Hidden | FileAttributes.ReparsePoint)) != 0 || fi.Name.StartsWith(".")) continue;
                    if (IsComicArchive(fi.Name))
                    {
                        string rel = PathGuard.RelativePath(shareRoot, fi.FullName);
                        list.Add(new ChapterItem { Name = Path.GetFileNameWithoutExtension(fi.Name), RelPath = rel, Type = "zip" });
                    }
                }
            }
            catch { }
            list.Sort((x, y) => NaturalCompare(x.Name, y.Name));
            return list;
        }

        public static string GetComicInfoJson(string shareRoot, string relPath)
        {
            return GetComicInfoJson(shareRoot, relPath, false);
        }

        public static string GetComicInfoJson(string shareRoot, string relPath, bool includeSizes)
        {
            string full;
            bool missing;
            if (!PathGuard.TryResolve(shareRoot, relPath, out full, out missing))
                return missing ? "{\"error\":\"Not found\"}" : "{\"error\":\"Forbidden\"}";
            string root = PathGuard.Normalize(shareRoot);

            bool isFile = File.Exists(full);
            bool isDir = Directory.Exists(full);
            if (!isFile && !isDir)
                return "{\"error\":\"Not found\"}";

            string seriesDir;
            string activeRel = PathGuard.RelativePath(root, full);
            if (activeRel.Length == 0) activeRel = "/";

            if (isDir && !HasDirectImages(full))
            {
                // User opened a series folder containing chapters (.zip or image subfolders)
                List<ChapterItem> childChapters = ScanChaptersInDir(root, full);
                if (childChapters.Count > 0)
                {
                    seriesDir = full;
                    activeRel = childChapters[0].RelPath;
                    if (!PathGuard.TryResolve(root, activeRel, out full))
                        return "{\"error\":\"Forbidden\"}";
                    isFile = File.Exists(full);
                    isDir = Directory.Exists(full);
                }
                else
                {
                    seriesDir = full;
                }
            }
            else
            {
                seriesDir = Path.GetDirectoryName(full) ?? root;
                if (!PathGuard.Contains(root, seriesDir)) seriesDir = root;
            }

            List<ChapterItem> chapters = ScanChaptersInDir(root, seriesDir);
            if (chapters.Count == 0 && (isFile || isDir))
            {
                chapters.Add(new ChapterItem
                {
                    Name = isFile ? Path.GetFileNameWithoutExtension(full) : Path.GetFileName(full),
                    RelPath = activeRel,
                    Type = isFile ? "zip" : "dir"
                });
            }

            List<string> pages = new List<string>();
            Dictionary<string, Size> sizes = includeSizes ? new Dictionary<string, Size>(StringComparer.Ordinal) : null;
            if (isFile && IsComicArchive(full))
            {
                try
                {
                    using (ZipArchive zip = ZipFile.OpenRead(full))
                    {
                        foreach (ZipArchiveEntry entry in zip.Entries)
                        {
                            if (string.IsNullOrEmpty(entry.Name) || entry.Length <= 0) continue;
                            if (IsImageFile(entry.Name))
                            {
                                pages.Add(entry.FullName);
                                if (sizes != null && !sizes.ContainsKey(entry.FullName))
                                    sizes.Add(entry.FullName, ReadPageSize(entry.Open));
                            }
                        }
                    }
                    pages.Sort(NaturalCompare);
                }
                catch { }
            }
            else if (isDir)
            {
                try
                {
                    foreach (string f in Directory.GetFiles(full))
                    {
                        if (IsImageFile(f) && !Path.GetFileName(f).StartsWith(".")
                            && (File.GetAttributes(f) & (FileAttributes.Hidden | FileAttributes.ReparsePoint)) == 0)
                        {
                            string name = Path.GetFileName(f);
                            pages.Add(name);
                            if (sizes != null) sizes.Add(name, ReadPageSize(() => File.OpenRead(f)));
                        }
                    }
                    pages.Sort(NaturalCompare);
                }
                catch { }
            }

            string seriesRel = seriesDir.Length == root.Length ? "/" : PathGuard.RelativePath(root, seriesDir);
            string currentName = isFile ? Path.GetFileNameWithoutExtension(full) : Path.GetFileName(full);

            StringBuilder sb = new StringBuilder();
            sb.Append("{\"series\":\"").Append(JsonEscape(seriesRel))
              .Append("\",\"current\":\"").Append(JsonEscape(activeRel))
              .Append("\",\"currentName\":\"").Append(JsonEscape(currentName))
              .Append("\",\"chapters\":[");
            for (int i = 0; i < chapters.Count; i++)
            {
                if (i > 0) sb.Append(",");
                sb.Append("{\"name\":\"").Append(JsonEscape(chapters[i].Name))
                  .Append("\",\"path\":\"").Append(JsonEscape(chapters[i].RelPath))
                  .Append("\",\"type\":\"").Append(chapters[i].Type).Append("\"}");
            }
            sb.Append("],\"pages\":[");
            for (int i = 0; i < pages.Count; i++)
            {
                if (i > 0) sb.Append(",");
                string pageUrl = "/api/comic/page?path=" + Uri.EscapeDataString(activeRel) + "&entry=" + Uri.EscapeDataString(pages[i]);
                sb.Append("\"").Append(JsonEscape(pageUrl)).Append("\"");
            }
            sb.Append(']');
            if (sizes != null)
            {
                sb.Append(",\"pageSizes\":[");
                for (int i = 0; i < pages.Count; i++)
                {
                    if (i > 0) sb.Append(',');
                    Size size;
                    if (sizes.TryGetValue(pages[i], out size) && size.Width > 0 && size.Height > 0)
                        sb.Append('[').Append(size.Width).Append(',').Append(size.Height).Append(']');
                    else
                        sb.Append("null");
                }
                sb.Append(']');
            }
            sb.Append('}');
            return sb.ToString();
        }

        private static Size ReadPageSize(Func<Stream> open)
        {
            try
            {
                using (BinaryReader reader = new BinaryReader(open()))
                {
                    byte first = reader.ReadByte();
                    byte second = reader.ReadByte();
                    if (first == 0xff && second == 0xd8) return ReadJpegSize(reader);

                    byte[] rest = reader.ReadBytes(28);
                    byte[] header = new byte[rest.Length + 2];
                    header[0] = first;
                    header[1] = second;
                    Array.Copy(rest, 0, header, 2, rest.Length);
                    return ReadFixedHeaderSize(header);
                }
            }
            catch (IOException) { return Size.Empty; }
            catch (InvalidDataException) { return Size.Empty; }
            catch (UnauthorizedAccessException) { return Size.Empty; }
            catch (NotSupportedException) { return Size.Empty; }
        }

        private static Size ReadFixedHeaderSize(byte[] header)
        {
            if (header.Length >= 24 && header[0] == 0x89 && HasTag(header, 1, "PNG\r\n\u001a\n")
                && HasTag(header, 12, "IHDR"))
                return ValidSize(Read32(header, 16, false), Read32(header, 20, false));

            if (header.Length >= 10 && (HasTag(header, 0, "GIF87a") || HasTag(header, 0, "GIF89a")))
                return ValidSize(Read16(header, 6, true), Read16(header, 8, true));

            if (header.Length >= 26 && HasTag(header, 0, "BM"))
            {
                int dibSize = Read32(header, 14, true);
                if (dibSize == 12)
                    return ValidSize(Read16(header, 18, true), Read16(header, 20, true));
                int height = Read32(header, 22, true);
                if (dibSize >= 40 && height != int.MinValue)
                    return ValidSize(Read32(header, 18, true), Math.Abs(height));
            }

            if (header.Length >= 25 && HasTag(header, 0, "RIFF") && HasTag(header, 8, "WEBP"))
            {
                if (header.Length >= 30 && HasTag(header, 12, "VP8X"))
                    return ValidSize(1 + Read24LE(header, 24), 1 + Read24LE(header, 27));
                if (HasTag(header, 12, "VP8L") && header[20] == 0x2f)
                {
                    int bits = Read32(header, 21, true);
                    return ValidSize(1 + (bits & 0x3fff), 1 + ((bits >> 14) & 0x3fff));
                }
                if (header.Length >= 30 && HasTag(header, 12, "VP8 ")
                    && header[23] == 0x9d && header[24] == 0x01 && header[25] == 0x2a)
                    return ValidSize(Read16(header, 26, true) & 0x3fff, Read16(header, 28, true) & 0x3fff);
            }
            return Size.Empty;
        }

        private static Size ReadJpegSize(BinaryReader reader)
        {
            // Stop before image data; cap marker reads for non-seekable ZIP entry streams.
            const int maxHeader = 256 * 1024;
            Size size = Size.Empty;
            bool swapAxes = false;
            int offset = 2;
            while (offset < maxHeader - 3)
            {
                if (reader.ReadByte() != 0xff) break;
                offset++;
                int marker;
                do
                {
                    marker = reader.ReadByte();
                    offset++;
                }
                while (marker == 0xff && offset < maxHeader - 2);
                if (marker == 0xda || marker == 0xd9 || marker == 0xff || marker == 0) break;
                if (marker == 0x01 || (marker >= 0xd0 && marker <= 0xd7)) continue;

                int length = (reader.ReadByte() << 8) + reader.ReadByte() - 2;
                offset += 2;
                if (length < 0 || length > maxHeader - offset) break;

                bool frame = marker >= 0xc0 && marker <= 0xcf && marker != 0xc4 && marker != 0xc8 && marker != 0xcc;
                if (frame && length >= 6)
                {
                    byte[] dimensions = reader.ReadBytes(5);
                    if (dimensions.Length != 5) return Size.Empty;
                    size = ValidSize(Read16(dimensions, 3, false), Read16(dimensions, 1, false));
                    SkipMarkerBytes(reader, length - 5);
                }
                else if (marker == 0xe1)
                {
                    byte[] metadata = reader.ReadBytes(length);
                    if (metadata.Length != length) return Size.Empty;
                    swapAxes |= JpegExifSwapsAxes(metadata);
                }
                else
                    SkipMarkerBytes(reader, length);
                offset += length;
            }
            return swapAxes ? new Size(size.Height, size.Width) : size;
        }

        private static void SkipMarkerBytes(BinaryReader reader, int count)
        {
            if (reader.BaseStream.CanSeek)
                reader.BaseStream.Seek(count, SeekOrigin.Current);
            else if (reader.ReadBytes(count).Length != count)
                throw new EndOfStreamException();
        }

        private static bool JpegExifSwapsAxes(byte[] metadata)
        {
            const int tiff = 6;
            if (metadata.Length < tiff + 8 || !HasTag(metadata, 0, "Exif\0\0")) return false;
            bool littleEndian = HasTag(metadata, tiff, "II");
            if ((!littleEndian && !HasTag(metadata, tiff, "MM")) || Read16(metadata, tiff + 2, littleEndian) != 42)
                return false;

            int directory = Read32(metadata, tiff + 4, littleEndian);
            if (directory < 8 || directory > metadata.Length - tiff - 2) return false;
            directory += tiff;
            int entries = Read16(metadata, directory, littleEndian);
            int field = directory + 2;
            for (int i = 0; i < entries && field <= metadata.Length - 12; i++, field += 12)
            {
                if (Read16(metadata, field, littleEndian) != 0x0112
                    || Read16(metadata, field + 2, littleEndian) != 3
                    || Read32(metadata, field + 4, littleEndian) != 1) continue;
                int orientation = Read16(metadata, field + 8, littleEndian);
                return orientation >= 5 && orientation <= 8;
            }
            return false;
        }

        private static Size ValidSize(int width, int height)
        {
            return width > 0 && height > 0 ? new Size(width, height) : Size.Empty;
        }

        private static bool HasTag(byte[] data, int start, string tag)
        {
            for (int i = 0; i < tag.Length; i++)
            {
                if (data[start + i] != tag[i]) return false;
            }
            return true;
        }

        private static int Read16(byte[] data, int start, bool littleEndian)
        {
            return littleEndian ? data[start] | (data[start + 1] << 8) : (data[start] << 8) | data[start + 1];
        }

        private static int Read24LE(byte[] data, int start)
        {
            return Read16(data, start, true) | (data[start + 2] << 16);
        }

        private static int Read32(byte[] data, int start, bool littleEndian)
        {
            return littleEndian ? Read24LE(data, start) | (data[start + 3] << 24)
                : (Read16(data, start, false) << 16) | Read16(data, start + 2, false);
        }

        public static void ServeComicPage(NetworkStream stream, string shareRoot, string relPath, string entry, bool headOnly)
        {
            string full;
            if (string.IsNullOrEmpty(entry) || !PathGuard.TryResolve(shareRoot, relPath, out full))
            {
                Send404(stream, headOnly);
                return;
            }

            if (File.Exists(full) && IsComicArchive(full))
            {
                ZipArchive zip;
                try { zip = ZipFile.OpenRead(full); }
                catch (IOException) { Send404(stream, headOnly); return; }
                catch (InvalidDataException) { Send404(stream, headOnly); return; }
                catch (UnauthorizedAccessException) { Send404(stream, headOnly); return; }

                using (zip)
                {
                    ZipArchiveEntry page;
                    try { page = zip.GetEntry(entry); }
                    catch (InvalidDataException) { Send404(stream, headOnly); return; }

                    if (page == null || page.Length <= 0 || !IsImageFile(page.Name))
                    {
                        Send404(stream, headOnly);
                        return;
                    }

                    Stream content;
                    try { content = headOnly ? null : page.Open(); }
                    catch (InvalidDataException) { Send404(stream, headOnly); return; }

                    using (content)
                        SendImage(stream, content, page.Name, page.Length);
                }
                return;
            }

            string image;
            if (!Directory.Exists(full) || entry.IndexOfAny(Path.GetInvalidFileNameChars()) >= 0
                || !IsImageFile(entry) || !PathGuard.TryResolve(full, entry, out image) || !File.Exists(image))
            {
                Send404(stream, headOnly);
                return;
            }

            FileStream file;
            try { file = File.OpenRead(image); }
            catch (IOException) { Send404(stream, headOnly); return; }
            catch (UnauthorizedAccessException) { Send404(stream, headOnly); return; }

            using (file)
                SendImage(stream, headOnly ? null : file, image, file.Length);
        }

        private static void SendImage(NetworkStream stream, Stream content, string name, long length)
        {
            string header = string.Format("HTTP/1.1 200 OK\r\nContent-Type: {0}\r\nContent-Length: {1}\r\n"
                + "X-Content-Type-Options: nosniff\r\nCache-Control: private, max-age=3600\r\nConnection: close\r\n\r\n",
                GetImageContentType(name), length);
            byte[] bytes = Encoding.ASCII.GetBytes(header);
            stream.Write(bytes, 0, bytes.Length);
            if (content != null) content.CopyTo(stream);
        }

        private static string GetImageContentType(string name)
        {
            switch (Path.GetExtension(name ?? "").ToLowerInvariant())
            {
                case ".jpg": case ".jpeg": return "image/jpeg";
                case ".png": return "image/png";
                case ".webp": return "image/webp";
                case ".gif": return "image/gif";
                case ".bmp": return "image/bmp";
                default: return "application/octet-stream";
            }
        }

        private static void Send404(NetworkStream stream, bool headOnly)
        {
            byte[] bytes = Encoding.ASCII.GetBytes("HTTP/1.1 404 Not Found\r\nContent-Length: 9\r\n"
                + "X-Content-Type-Options: nosniff\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n"
                + (headOnly ? "" : "Not Found"));
            stream.Write(bytes, 0, bytes.Length);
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
    }
}
