using System;
using System.IO;
using System.Collections.Generic;
using System.Text;
using System.Runtime.InteropServices;
using System.Security.Cryptography;
using System.Threading;

namespace KTLanDrop
{
    public sealed class StudyRecycle
    {
        internal const string Root = @"E:\study";
        private readonly object gate = new object();
        private string code;
        private int failures;
        private DateTime expires;
        private bool busy;
        private readonly Dictionary<string, DateTime> challenges = new Dictionary<string, DateTime>();
        private static readonly string KeyPath = Path.Combine(
            Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),
            "KTLanDrop", "recycle-phone.pub");

        internal void ResetSession()
        {
            lock (gate) { code = null; challenges.Clear(); }
        }

        internal void Revoke()
        {
            lock (gate)
            {
                ResetSession();
                File.Delete(KeyPath);
            }
        }

        private static byte[] LoadKey()
        {
            if (!File.Exists(KeyPath)) return null;
            var key = File.ReadAllBytes(KeyPath);
            return key.Length == 256 ? key : null;
        }

        internal string KeyId()
        {
            try
            {
                lock (gate)
                {
                    var key = LoadKey();
                    using (var hash = SHA256.Create())
                        return key == null ? "" : Convert.ToBase64String(hash.ComputeHash(key));
                }
            }
            catch (IOException) { return ""; }
            catch (UnauthorizedAccessException) { return ""; }
        }

        private static RSAParameters PublicKey(byte[] modulus)
        {
            return new RSAParameters { Modulus = modulus, Exponent = new byte[] { 1, 0, 1 } };
        }

        internal int Pair(string pin, string modulus)
        {
            lock (gate)
            {
                if (code == null || DateTime.UtcNow >= expires) return 403;
                if (code != pin)
                {
                    if (++failures >= 5) code = null;
                    return 403;
                }
                var key = Convert.FromBase64String(modulus ?? "");
                if (key.Length != 256 || key[0] < 128 || (key[255] & 1) == 0) return 400;
                using (var rsa = new RSACryptoServiceProvider())
                {
                    rsa.PersistKeyInCsp = false;
                    rsa.ImportParameters(PublicKey(key));
                }
                Directory.CreateDirectory(Path.GetDirectoryName(KeyPath));
                string tmp = KeyPath + "." + Guid.NewGuid().ToString("N") + ".tmp";
                try
                {
                    File.WriteAllBytes(tmp, key);
                    if (File.Exists(KeyPath)) File.Replace(tmp, KeyPath, null);
                    else File.Move(tmp, KeyPath);
                }
                finally { if (File.Exists(tmp)) File.Delete(tmp); }
                ResetSession();
                return 200;
            }
        }

        internal string Challenge()
        {
            lock (gate)
            {
                if (challenges.Count >= 128)
                {
                    foreach (var id in new List<string>(challenges.Keys))
                        if (challenges[id] <= DateTime.UtcNow) challenges.Remove(id);
                    if (challenges.Count >= 128) return null;
                }
                string nonce = Guid.NewGuid().ToString("N");
                challenges[nonce] = DateTime.UtcNow.AddMinutes(1);
                return nonce;
            }
        }

        private bool Verify(bool comic, string nonce, string signature, string relative, string revision)
        {
            DateTime expiry;
            if (nonce == null || signature == null || !challenges.TryGetValue(nonce, out expiry)
                || expiry <= DateTime.UtcNow) return false;
            var key = LoadKey();
            if (key == null) return false;
            string domain = comic ? "KTLanDrop-comic-recycle-v1" : "KTLanDrop-recycle-v1";
            var data = Encoding.UTF8.GetBytes(domain + "\n" + nonce + "\n" + relative + "\n" + revision);
            using (var rsa = new RSACryptoServiceProvider())
            {
                rsa.PersistKeyInCsp = false;
                rsa.ImportParameters(PublicKey(key));
                if (!rsa.VerifyData(data, "SHA256", Convert.FromBase64String(signature))) return false;
            }
            challenges.Remove(nonce);
            return true;
        }

        internal string Enable()
        {
            lock (gate)
            {
                byte[] random = new byte[4];
                using (var rng = RandomNumberGenerator.Create()) rng.GetBytes(random);
                code = (BitConverter.ToUInt32(random, 0) % 100000000).ToString("D8");
                expires = DateTime.UtcNow.AddMinutes(30);
                failures = 0;
                return code;
            }
        }


        internal static bool InStudy(string path)
        {
            return !String.IsNullOrWhiteSpace(path) && PathGuard.Contains(Root, path);
        }

        private static bool Eligible(string root, string relative, string revision, out string full)
        {
            full = null;
            if (!InStudy(root) || String.IsNullOrEmpty(relative) ||
                !PathGuard.TryResolve(root, relative, out full) || !File.Exists(full)
                || !InStudy(full) || PathGuard.RelativePath(root, full) != relative) return false;
            string current = full;
            while (!String.Equals(current, Root, StringComparison.OrdinalIgnoreCase))
            {
                var attrs = File.GetAttributes(current);
                if ((attrs & (FileAttributes.Hidden | FileAttributes.System | FileAttributes.ReparsePoint)) != 0
                    || Path.GetFileName(current).StartsWith(".")) return false;
                current = Path.GetDirectoryName(current);
            }
            var file = new FileInfo(full);
            return (file.Attributes & FileAttributes.ReadOnly) == 0 && Revision(file) == revision;
        }

        internal static string Revision(FileInfo file)
        {
            return file.Length + "-" + file.LastWriteTimeUtc.Ticks + "-" + file.CreationTimeUtc.Ticks;
        }

        internal int Execute(ComicLibrary library, Func<string> root, string nonce, string signature, string relative, string revision)
        {
            lock (gate)
            {
                if (!Verify(library != null, nonce, signature, relative, revision)) return 403;
                if (busy) return 423;
                busy = true;
            }
            try
            {
                int status = 500;
                string selectedRoot = root();
                var worker = new Thread(delegate()
                {
                    try
                    {
                        string file;
                        if (library != null)
                        {
                            var plan = library.Inspect(selectedRoot, relative);
                            if (plan == null || plan.Revision != revision) { status = 409; return; }
                            file = plan.FullPath;
                        }
                        else if (!Eligible(selectedRoot, relative, revision, out file)) { status = 409; return; }
                        if (selectedRoot != root()) { status = 409; return; }
                        status = MoveToBin(file, library != null) ? 200 : 500;
                        if (library != null) library.Invalidate();
                    }
                    catch (Exception) { status = 500; }
                });
                worker.SetApartmentState(ApartmentState.STA);
                worker.Start();
                worker.Join();
                return status;
            }
            finally { lock (gate) busy = false; }
        }

        [DllImport("shell32.dll", CharSet = CharSet.Unicode, PreserveSig = false)]
        private static extern void SHCreateItemFromParsingName(string path, IntPtr context, ref Guid iid,
            out IShellItem item);

        [DllImport("kernel32.dll", CharSet = CharSet.Unicode)]
        private static extern bool CreateHardLink(string link, string existing, IntPtr security);

        private static bool MoveToBin(string path, bool directory)
        {
            Guid iid = new Guid("43826D1E-E718-42EE-BC55-A1E261C37BFE");
            IShellItem item;
            SHCreateItemFromParsingName(path, IntPtr.Zero, ref iid, out item);
            var operation = (IFileOperation)Activator.CreateInstance(Type.GetTypeFromCLSID(
                new Guid("3AD05575-8857-4850-9277-11B85BDB8E09")));
            var sink = new RecycleSink();
            // Keep a second NTFS name until the shell confirms a recycle destination.
            string guard = Path.Combine(Path.GetDirectoryName(path), ".kt-recovery-" + Guid.NewGuid().ToString("N"));
            bool linked = false;
            try
            {
                const uint recycle = 0x80000, earlyFailure = 0x100000, noUi = 0x0614, allowUndo = 0x40;
                operation.SetOperationFlags(recycle | earlyFailure | noUi | allowUndo);
                operation.DeleteItem(item, sink);
                // Folders are one Shell item. Never traverse or delete their contents ourselves.
                if (!directory)
                {
                    linked = CreateHardLink(guard, path, IntPtr.Zero);
                    if (!linked) return false;
                }
                operation.PerformOperations();
                return sink.Recycled && !Directory.Exists(path) && !File.Exists(path);
            }
            finally
            {
                Marshal.ReleaseComObject(operation);
                Marshal.ReleaseComObject(item);
                if (linked)
                {
                    if (!sink.Recycled && !File.Exists(path)) File.Move(guard, path);
                    else File.Delete(guard); // remove only our temporary hard link
                }
            }
        }

        [ComImport, Guid("43826D1E-E718-42EE-BC55-A1E261C37BFE"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
        private interface IShellItem { }

        // Unused COM slots are declared in vtable order and never invoked.
        [ComImport, Guid("947AAB5F-0A5C-4C13-B4D6-4BF7836FC9F8"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
        private interface IFileOperation
        {
            void Advise(); void Unadvise();
            void SetOperationFlags(uint flags);
            void SetProgressMessage(); void SetProgressDialog(); void SetProperties(); void SetOwnerWindow();
            void ApplyPropertiesToItem(); void ApplyPropertiesToItems(); void RenameItem(); void RenameItems();
            void MoveItem(); void MoveItems(); void CopyItem(); void CopyItems();
            void DeleteItem(IShellItem item, IRecycleSink sink);
            void DeleteItems(); void NewItem();
            void PerformOperations();
        }

        [ComVisible(true), Guid("04B0F1A7-9490-44BC-96E1-4296A31252E2"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
        public interface IRecycleSink
        {
            void StartOperations(); void FinishOperations(int hr);
            void PreRenameItem(uint f, IntPtr a, IntPtr b);
            void PostRenameItem(uint f, IntPtr a, IntPtr b, int hr, IntPtr c);
            void PreMoveItem(uint f, IntPtr a, IntPtr b, IntPtr c);
            void PostMoveItem(uint f, IntPtr a, IntPtr b, IntPtr c, int hr, IntPtr d);
            void PreCopyItem(uint f, IntPtr a, IntPtr b, IntPtr c);
            void PostCopyItem(uint f, IntPtr a, IntPtr b, IntPtr c, int hr, IntPtr d);
            [PreserveSig] int PreDeleteItem(uint flags, IntPtr item);
            void PostDeleteItem(uint flags, IntPtr item, int hr, IntPtr created);
            void PreNewItem(uint f, IntPtr a, IntPtr b);
            void PostNewItem(uint f, IntPtr a, IntPtr b, IntPtr c, uint attr, int hr, IntPtr d);
            void UpdateProgress(uint total, uint done);
            void ResetTimer(); void PauseTimer(); void ResumeTimer();
        }

        [ComVisible(true), ClassInterface(ClassInterfaceType.None)]
        private sealed class RecycleSink : IRecycleSink
        {
            internal bool Recycled;
            public int PreDeleteItem(uint flags, IntPtr item)
            {
                // TSF_DELETE_RECYCLE_IF_POSSIBLE. Veto any permanent deletion.
                return (flags & 0x80) != 0 ? 0 : unchecked((int)0x80004004);
            }
            public void PostDeleteItem(uint flags, IntPtr item, int hr, IntPtr created)
            {
                Recycled = hr >= 0 && created != IntPtr.Zero;
            }
            public void StartOperations() { }
            public void FinishOperations(int hr) { }
            public void PreRenameItem(uint f, IntPtr a, IntPtr b) { }
            public void PostRenameItem(uint f, IntPtr a, IntPtr b, int hr, IntPtr c) { }
            public void PreMoveItem(uint f, IntPtr a, IntPtr b, IntPtr c) { }
            public void PostMoveItem(uint f, IntPtr a, IntPtr b, IntPtr c, int hr, IntPtr d) { }
            public void PreCopyItem(uint f, IntPtr a, IntPtr b, IntPtr c) { }
            public void PostCopyItem(uint f, IntPtr a, IntPtr b, IntPtr c, int hr, IntPtr d) { }
            public void PreNewItem(uint f, IntPtr a, IntPtr b) { }
            public void PostNewItem(uint f, IntPtr a, IntPtr b, IntPtr c, uint attr, int hr, IntPtr d) { }
            public void UpdateProgress(uint total, uint done) { }
            public void ResetTimer() { }
            public void PauseTimer() { }
            public void ResumeTimer() { }
        }
    }
}
