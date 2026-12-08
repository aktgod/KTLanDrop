using System;
using System.IO;
using System.Security;

namespace KTLanDrop
{
    internal static class PathGuard
    {
        internal static string Normalize(string path)
        {
            string fullPath = Path.GetFullPath(path);
            string volume = Path.GetPathRoot(fullPath);
            return fullPath.Length == volume.Length ? volume : fullPath.TrimEnd('\\');
        }

        internal static bool Contains(string root, string candidate)
        {
            return candidate.Equals(root, StringComparison.OrdinalIgnoreCase)
                || candidate.StartsWith(WithSeparator(root), StringComparison.OrdinalIgnoreCase);
        }

        internal static string RelativePath(string root, string candidate)
        {
            return candidate.Length == root.Length ? ""
                : candidate.Substring(WithSeparator(root).Length).Replace('\\', '/');
        }

        internal static bool TryResolve(string root, string relativePath, out string candidate)
        {
            bool missing;
            return TryResolve(root, relativePath, out candidate, out missing);
        }

        internal static bool TryResolve(string root, string relativePath, out string candidate, out bool missing)
        {
            candidate = null;
            missing = false;
            if (string.IsNullOrWhiteSpace(root)) return false;

            string relative = (relativePath ?? "").Replace('/', '\\');
            if (relative == "\\") relative = "";
            if (relative.IndexOfAny(Path.GetInvalidPathChars()) >= 0 || Path.IsPathRooted(relative)) return false;
            foreach (string component in relative.Split('\\'))
            {
                if (component != "." && component != ".." && !IsOrdinaryComponent(component)) return false;
            }

            try
            {
                string normalizedRoot = Normalize(root);
                string full = Normalize(Path.Combine(normalizedRoot, relative));
                if (!Contains(normalizedRoot, full) || !HasSafeAttributes(full)) return false;
                candidate = full;
                return true;
            }
            catch (ArgumentException) { return false; }
            catch (FileNotFoundException) { missing = true; return false; }
            catch (DirectoryNotFoundException) { missing = true; return false; }
            catch (IOException) { return false; }
            catch (NotSupportedException) { return false; }
            catch (UnauthorizedAccessException) { return false; }
            catch (SecurityException) { return false; }
        }

        internal static bool IsOrdinaryComponent(string name)
        {
            if (name.Length == 0) return true;
            if (name.EndsWith(".") || name.EndsWith(" ") || name.IndexOfAny(Path.GetInvalidFileNameChars()) >= 0)
                return false;

            string stem = name.Split('.')[0].TrimEnd(' ').ToUpperInvariant();
            if (stem == "CON" || stem == "PRN" || stem == "AUX" || stem == "NUL"
                || stem == "CONIN$" || stem == "CONOUT$") return false;
            return stem.Length != 4 || !(stem.StartsWith("COM", StringComparison.Ordinal)
                || stem.StartsWith("LPT", StringComparison.Ordinal)) || "123456789\u00b9\u00b2\u00b3".IndexOf(stem[3]) < 0;
        }

        private static string WithSeparator(string path)
        {
            return path.EndsWith("\\", StringComparison.Ordinal) ? path : path + "\\";
        }

        private static bool HasSafeAttributes(string path)
        {
            // Check ancestors of the root too, so a junction above the share cannot redirect it.
            if (path.StartsWith(@"\\?\", StringComparison.Ordinal) || path.StartsWith(@"\\.\", StringComparison.Ordinal))
                return false;
            string volume = Path.GetPathRoot(path);
            string current = volume;
            if ((File.GetAttributes(current) & FileAttributes.ReparsePoint) != 0) return false;
            foreach (string component in path.Substring(volume.Length).Split('\\'))
            {
                if (component.Length == 0) continue;
                if (!IsOrdinaryComponent(component)) return false;
                current = Path.Combine(current, component);
                if ((File.GetAttributes(current) & FileAttributes.ReparsePoint) != 0) return false;
            }
            return true;
        }
    }
}
