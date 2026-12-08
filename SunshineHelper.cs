using System;
using System.Diagnostics;
using System.ServiceProcess;
using System.Text;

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
            ServiceControllerStatus status;
            string error;
            if (!TryGetStatus(out status, out error)) return new SunshineState();

            return new SunshineState
            {
                Installed = true,
                IsRunning = status == ServiceControllerStatus.Running,
                IsManual = IsManualStart()
            };
        }

        public static bool SetRunningWithUac(bool start, out string error)
        {
            ServiceControllerStatus desired = start ? ServiceControllerStatus.Running : ServiceControllerStatus.Stopped;
            ServiceControllerStatus status;
            if (!TryGetStatus(out status, out error)) return false;
            if (status == desired) return true;

            string command = start ? "net start " : "net stop ";
            if (!RunElevatedCmd(command + ServiceName, out error)) return false;
            return VerifyStatus(desired, out error);
        }

        public static bool SetManualStartWithUac(out string error)
        {
            if (!RunElevatedCmd("sc config " + ServiceName + " start= demand", out error)) return false;
            return VerifyManualStart(out error);
        }

        public static bool SetManualAndStopWithUac(out string error)
        {
            ServiceControllerStatus status;
            if (!TryGetStatus(out status, out error)) return false;
            if (status == ServiceControllerStatus.Stopped) return SetManualStartWithUac(out error);

            string command = "sc config " + ServiceName + " start= demand && net stop " + ServiceName;
            if (!RunElevatedCmd(command, out error)) return false;
            return VerifyManualStart(out error) && VerifyStatus(ServiceControllerStatus.Stopped, out error);
        }

        private static bool VerifyStatus(ServiceControllerStatus desired, out string error)
        {
            ServiceControllerStatus actual;
            if (!TryGetStatus(out actual, out error)) return false;
            if (actual == desired) return true;
            error = "Sunshine 服务未达到预期状态（当前：" + actual + "，预期：" + desired + "）。";
            return false;
        }

        private static bool VerifyManualStart(out string error)
        {
            error = IsManualStart() ? null : "无法确认 Sunshine 服务的启动类型已改为手动。";
            return error == null;
        }

        private static bool TryGetStatus(out ServiceControllerStatus status, out string error)
        {
            status = ServiceControllerStatus.Stopped;
            error = null;
            try
            {
                using (ServiceController service = new ServiceController(ServiceName))
                    status = service.Status;
                return true;
            }
            catch (Exception ex)
            {
                error = "无法查询 Sunshine 服务：" + ex.Message;
                return false;
            }
        }

        private static bool IsManualStart()
        {
            ProcessStartInfo info = new ProcessStartInfo("sc.exe", "qc " + ServiceName)
            {
                CreateNoWindow = true,
                UseShellExecute = false,
                RedirectStandardOutput = true
            };
            try
            {
                using (Process process = Process.Start(info))
                {
                    StringBuilder output = new StringBuilder();
                    process.OutputDataReceived += (sender, args) => { if (args.Data != null) output.AppendLine(args.Data); };
                    process.BeginOutputReadLine();
                    if (!process.WaitForExit(3000))
                    {
                        try { process.Kill(); } catch (InvalidOperationException) { }
                        return false;
                    }
                    process.WaitForExit();
                    return process.ExitCode == 0
                        && output.ToString().IndexOf("DEMAND_START", StringComparison.OrdinalIgnoreCase) >= 0;
                }
            }
            catch { return false; }
        }

        private static bool RunElevatedCmd(string command, out string error)
        {
            error = null;
            try
            {
                ProcessStartInfo info = new ProcessStartInfo("cmd.exe", "/d /c " + command)
                {
                    Verb = "runas",
                    UseShellExecute = true,
                    WindowStyle = ProcessWindowStyle.Hidden
                };
                using (Process process = Process.Start(info))
                {
                    if (!process.WaitForExit(20000))
                    {
                        error = "Sunshine 操作超时，服务状态尚未确认。";
                        return false;
                    }
                    if (process.ExitCode == 0) return true;
                    error = "Sunshine 命令执行失败（退出码 " + process.ExitCode + "）：" + command;
                    return false;
                }
            }
            catch (Exception ex)
            {
                error = "无法执行 Sunshine 操作：" + ex.Message;
                return false;
            }
        }
    }
}
