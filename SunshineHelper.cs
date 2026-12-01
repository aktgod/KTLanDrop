using System;
using System.Diagnostics;

namespace KTLanDrop
{
    public struct SunshineState
    {
        public bool Installed;
        public bool IsRunning;
        public bool IsManual;
    }

    public static class SunshineHelper
    {
        private const string ServiceName = "SunshineService";

        public static SunshineState GetState()
        {
            SunshineState state = new SunshineState();
            try
            {
                string qOut = RunSc("query " + ServiceName);
                if (string.IsNullOrEmpty(qOut) || qOut.IndexOf("1060", StringComparison.Ordinal) >= 0)
                    return state;

                state.Installed = true;
                state.IsRunning = qOut.IndexOf("RUNNING", StringComparison.OrdinalIgnoreCase) >= 0;

                string cOut = RunSc("qc " + ServiceName);
                state.IsManual = cOut != null && cOut.IndexOf("DEMAND_START", StringComparison.OrdinalIgnoreCase) >= 0;
            }
            catch { }
            return state;
        }

        public static bool SetRunningWithUac(bool start, out string error)
        {
            string cmd = start
                ? "/c net start " + ServiceName
                : "/c net stop " + ServiceName;
            return RunElevatedCmd(cmd, out error);
        }

        public static bool SetManualAndStopWithUac(out string error)
        {
            string cmd = "/c sc config " + ServiceName + " start= demand && (net stop " + ServiceName + " >nul 2>&1 || exit /b 0)";
            return RunElevatedCmd(cmd, out error);
        }

        private static string RunSc(string args)
        {
            ProcessStartInfo psi = new ProcessStartInfo("sc.exe", args)
            {
                CreateNoWindow = true,
                UseShellExecute = false,
                RedirectStandardOutput = true,
                RedirectStandardError = true
            };
            using (Process p = Process.Start(psi))
            {
                string output = p.StandardOutput.ReadToEnd();
                p.WaitForExit(3000);
                return output;
            }
        }

        private static bool RunElevatedCmd(string args, out string error)
        {
            error = null;
            try
            {
                ProcessStartInfo psi = new ProcessStartInfo("cmd.exe", args)
                {
                    Verb = "runas",
                    UseShellExecute = true,
                    WindowStyle = ProcessWindowStyle.Hidden
                };
                using (Process p = Process.Start(psi))
                {
                    p.WaitForExit(20000);
                    if (p.ExitCode != 0)
                    {
                        error = "操作返回状态码: " + p.ExitCode;
                        return false;
                    }
                    return true;
                }
            }
            catch (Exception ex)
            {
                error = ex.Message;
                return false;
            }
        }
    }
}
