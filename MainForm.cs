using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.Drawing;
using System.Drawing.Drawing2D;
using System.IO;
using System.Runtime.InteropServices;
using System.Text;
using System.Windows.Forms;

namespace KTLanDrop
{
    public class MainForm : Form
    {
        [DllImport("user32.dll")]
        private static extern bool SetProcessDPIAware();

        private readonly string _settingsPath;
        private readonly bool _startMinimized;
        private HttpServer _server;

        private string _shareDir = Environment.GetFolderPath(Environment.SpecialFolder.DesktopDirectory);
        private string _receiveDir = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.DesktopDirectory), "iPad接收");
        private int _port = 8888;
        private int _preferredPort = 8888;

        private Label _lblStatus;
        private Label _lblPortWarn;
        private Button _btnToggle;
        private Label _lblFwStatus;
        private Button _btnFw;
        private Button _btnSettings;
        private Label _lblQrTip;
        private Button _btnNetMode;
        private readonly Timer _phoneTimer = new Timer { Interval = 5000 };
        private Action _refreshPhoneLink;
        private bool _useTailscaleUrl;
        private TextBox _txtUrl;
        private PictureBox _picQr;
        private TextBox _txtShareDir;
        private TextBox _txtReceiveDir;
        private NumericUpDown _numPort;
        private ListBox _lstQuickShare;
        private Label _lblQuickHint;
        private FlowLayoutPanel _chatFlow;
        private TextBox _txtChatInput;
        private Label _lblReceiveLog;
        private NotifyIcon _trayIcon;
        private bool _trayHintShown;

        private readonly List<string> _quickSharePaths = new List<string>();

        private static readonly Color BgCanvas = Color.FromArgb(244, 246, 251);
        private static readonly Color CardBg = Color.White;
        private static readonly Color CardBorder = Color.FromArgb(226, 232, 240);
        private static readonly Color PrimaryBlue = Color.FromArgb(37, 99, 235);
        private static readonly Color SoftSlate = Color.FromArgb(241, 245, 249);
        private static readonly Color TextMain = Color.FromArgb(15, 23, 42);
        private static readonly Color TextMuted = Color.FromArgb(100, 116, 139);
        private static readonly Color StatusGreen = Color.FromArgb(22, 163, 74);
        private static readonly Color StatusRed = Color.FromArgb(239, 68, 68);
        private static readonly Color StatusAmber = Color.FromArgb(217, 119, 6);

        public MainForm(bool startMinimized)
        {
            _startMinimized = startMinimized;
            string appDir = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "KTLanDrop");
            Directory.CreateDirectory(appDir);
            _settingsPath = Path.Combine(appDir, "settings.ini");
            LoadSettings();
            _preferredPort = _port;

            InitializeUi();
            InitializeTray();
            Application.AddMessageFilter(new ChatWheelFilter(_chatFlow));
            StartServer(autoFallbackPort: true);
            RefreshNetworkAndFirewall();
        }

        protected override void OnShown(EventArgs e)
        {
            base.OnShown(e);
            if (_startMinimized)
            {
                _trayHintShown = true;
                WindowState = FormWindowState.Minimized;
                Hide();
            }
        }

        private void InitializeUi()
        {
            Text = "KTLanDrop · 电脑 ↔ iPad 局域网互传";
            Size = new Size(1080, 720);
            MinimumSize = new Size(960, 640);
            StartPosition = FormStartPosition.CenterScreen;
            BackColor = BgCanvas;
            Font = new Font("Microsoft YaHei UI", 9.5f);
            DoubleBuffered = true;
            AllowDrop = true;
            DragEnter += HandleFileDragEnter;
            DragDrop += HandleFileDragDrop;

            // Top header
            Panel header = new Panel { Dock = DockStyle.Top, Height = 58, BackColor = Color.White, Padding = new Padding(16, 10, 16, 10) };
            header.Paint += (s, e) => e.Graphics.DrawLine(new Pen(CardBorder), 0, header.Height - 1, header.Width, header.Height - 1);

            FlowLayoutPanel headerLeft = new FlowLayoutPanel
            {
                Dock = DockStyle.Left,
                AutoSize = true,
                WrapContents = false,
                FlowDirection = FlowDirection.LeftToRight,
                Padding = new Padding(0, 4, 0, 0)
            };
            Label title = new Label
            {
                Text = "KTLanDrop",
                Font = new Font("Microsoft YaHei UI", 13f, FontStyle.Bold),
                ForeColor = TextMain,
                AutoSize = true,
                Margin = new Padding(0, 1, 12, 0)
            };
            _lblStatus = new Label
            {
                Text = "● 服务未启动",
                ForeColor = TextMuted,
                AutoSize = true,
                Font = new Font("Microsoft YaHei UI", 9.5f, FontStyle.Bold),
                Margin = new Padding(0, 5, 10, 0)
            };
            _lblPortWarn = new Label
            {
                Text = "",
                ForeColor = StatusAmber,
                AutoSize = true,
                Visible = false,
                Font = new Font("Microsoft YaHei UI", 8.5f, FontStyle.Bold),
                Margin = new Padding(0, 6, 0, 0)
            };
            headerLeft.Controls.Add(title);
            headerLeft.Controls.Add(_lblStatus);
            headerLeft.Controls.Add(_lblPortWarn);

            FlowLayoutPanel headerRight = new FlowLayoutPanel
            {
                Dock = DockStyle.Right,
                AutoSize = true,
                WrapContents = false,
                FlowDirection = FlowDirection.LeftToRight,
                Padding = new Padding(0, 2, 0, 0)
            };
            _lblFwStatus = new Label
            {
                Text = "防火墙检测中...",
                AutoSize = true,
                ForeColor = TextMuted,
                Margin = new Padding(0, 8, 10, 0)
            };
            _btnFw = CreateFlatButton("放行防火墙", SoftSlate, TextMain);
            _btnFw.Size = new Size(98, 34);
            _btnFw.Margin = new Padding(0, 0, 8, 0);
            _btnFw.Click += BtnFw_Click;

            _btnSettings = CreateFlatButton("设置与工具", SoftSlate, TextMain);
            _btnSettings.Size = new Size(98, 34);
            _btnSettings.Margin = new Padding(0, 0, 8, 0);
            _btnSettings.Click += (s, e) => OpenSettingsDialog();

            _btnToggle = CreateFlatButton("停止服务", StatusRed, Color.White);
            _btnToggle.Size = new Size(92, 34);
            _btnToggle.Margin = new Padding(0);
            _btnToggle.Click += (s, e) => { if (_server != null && _server.IsRunning) StopServer(); else StartServer(false); };

            headerRight.Controls.Add(_lblFwStatus);
            headerRight.Controls.Add(_btnFw);
            headerRight.Controls.Add(_btnSettings);
            headerRight.Controls.Add(_btnToggle);

            header.Controls.Add(headerRight);
            header.Controls.Add(headerLeft);

            // Main container
            TableLayoutPanel main = new TableLayoutPanel { Dock = DockStyle.Fill, ColumnCount = 2, RowCount = 1, Padding = new Padding(14) };
            main.ColumnStyles.Add(new ColumnStyle(SizeType.Absolute, 390));
            main.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 100));

            // Left column: Scrollable stack of 3 clean cards (QR, Quick Share Drop Box, Folders & Port)
            Panel leftCol = new Panel { Dock = DockStyle.Fill, AutoScroll = true, Margin = new Padding(0, 0, 12, 0), BackColor = BgCanvas };

            // Card 1: Connection & QR
            Panel qrCard = CreateRoundedCard(0, 0, 368, 254);
            qrCard.Anchor = AnchorStyles.Top | AnchorStyles.Left | AnchorStyles.Right;
            _lblQrTip = new Label { Text = "iPad 扫码或主屏幕直连", Font = new Font("Microsoft YaHei UI", 10f, FontStyle.Bold), ForeColor = TextMain, Location = new Point(14, 12), AutoSize = true };
            _btnNetMode = CreateFlatButton("Tailscale", SoftSlate, PrimaryBlue);
            _btnNetMode.Size = new Size(76, 24);
            _btnNetMode.Font = new Font("Microsoft YaHei UI", 8.5f, FontStyle.Bold);
            _btnNetMode.Location = new Point(208, 10);
            _btnNetMode.Visible = false;
            _btnNetMode.Click += (s, e) => { _useTailscaleUrl = !_useTailscaleUrl; RefreshNetworkAndFirewall(); };

            Button btnRefreshIp = CreateFlatButton("刷新 IP", SoftSlate, TextMain);
            btnRefreshIp.Size = new Size(64, 24);
            btnRefreshIp.Font = new Font("Microsoft YaHei UI", 8.5f);
            btnRefreshIp.Location = new Point(290, 10);
            btnRefreshIp.Click += (s, e) => RefreshNetworkAndFirewall();

            _picQr = new PictureBox { Location = new Point(104, 42), Size = new Size(160, 160), SizeMode = PictureBoxSizeMode.Zoom, BackColor = Color.White };
            _txtUrl = new TextBox { ReadOnly = true, Location = new Point(14, 212), Size = new Size(262, 28), BackColor = Color.FromArgb(248, 250, 252), BorderStyle = BorderStyle.FixedSingle, Font = new Font("Consolas", 10f) };
            Button btnCopyUrl = CreateFlatButton("复制", PrimaryBlue, Color.White);
            btnCopyUrl.Location = new Point(282, 210);
            btnCopyUrl.Size = new Size(72, 30);
            btnCopyUrl.Click += (s, e) => { if (!string.IsNullOrEmpty(_txtUrl.Text)) { Clipboard.SetText(_txtUrl.Text); btnCopyUrl.Text = "已复制"; } };
            qrCard.Controls.AddRange(new Control[] { _lblQrTip, _btnNetMode, btnRefreshIp, _picQr, _txtUrl, btnCopyUrl });

            // Card 2: Quick Drag-and-Drop Share Box
            Panel quickCard = CreateRoundedCard(0, 264, 368, 152);
            quickCard.Anchor = AnchorStyles.Top | AnchorStyles.Left | AnchorStyles.Right;
            quickCard.AllowDrop = true;
            quickCard.DragEnter += HandleFileDragEnter;
            quickCard.DragDrop += HandleFileDragDrop;

            Label lblQuickTitle = new Label { Text = "临时快捷分享（拖文件到窗口）", Font = new Font("Microsoft YaHei UI", 9.5f, FontStyle.Bold), ForeColor = TextMain, Location = new Point(14, 10), AutoSize = true };
            Button btnQuickAdd = CreateFlatButton("添加", SoftSlate, TextMain);
            btnQuickAdd.Size = new Size(48, 24);
            btnQuickAdd.Font = new Font("Microsoft YaHei UI", 8.5f);
            btnQuickAdd.Location = new Point(252, 8);
            btnQuickAdd.Click += BtnQuickAdd_Click;

            Button btnQuickClear = CreateFlatButton("清空", SoftSlate, TextMuted);
            btnQuickClear.Size = new Size(48, 24);
            btnQuickClear.Font = new Font("Microsoft YaHei UI", 8.5f);
            btnQuickClear.Location = new Point(306, 8);
            btnQuickClear.Click += (s, e) => ClearQuickSharesUi();

            _lstQuickShare = new ListBox
            {
                Location = new Point(14, 38),
                Size = new Size(340, 82),
                BorderStyle = BorderStyle.FixedSingle,
                BackColor = Color.FromArgb(248, 250, 252),
                Font = new Font("Microsoft YaHei UI", 8.5f),
                AllowDrop = true
            };
            _lstQuickShare.DragEnter += HandleFileDragEnter;
            _lstQuickShare.DragDrop += HandleFileDragDrop;
            _lstQuickShare.DoubleClick += (s, e) => RemoveSelectedQuickShare();

            _lblQuickHint = new Label
            {
                Text = "拖入任意文件会置顶在 iPad 文件页顶部，双击条目可移除",
                Location = new Point(14, 125),
                Size = new Size(340, 20),
                ForeColor = TextMuted,
                Font = new Font("Microsoft YaHei UI", 8f)
            };
            quickCard.Controls.AddRange(new Control[] { lblQuickTitle, btnQuickAdd, btnQuickClear, _lstQuickShare, _lblQuickHint });

            // Card 3: Folders & Port
            Panel dirCard = CreateRoundedCard(0, 426, 368, 206);
            dirCard.Anchor = AnchorStyles.Top | AnchorStyles.Left | AnchorStyles.Right;
            Label lblShare = new Label { Text = "共享给 iPad 的目录", Location = new Point(14, 12), AutoSize = true, ForeColor = TextMuted, Font = new Font("Microsoft YaHei UI", 8.5f, FontStyle.Bold) };
            _txtShareDir = new TextBox { ReadOnly = true, Text = _shareDir, Location = new Point(14, 34), Size = new Size(232, 26), BackColor = Color.FromArgb(248, 250, 252) };
            Button btnSharePick = CreateFlatButton("更改", SoftSlate, TextMain);
            btnSharePick.Location = new Point(252, 32); btnSharePick.Size = new Size(48, 28);
            btnSharePick.Click += (s, e) => PickFolder(ref _shareDir, _txtShareDir, true);
            Button btnShareOpen = CreateFlatButton("打开", SoftSlate, TextMain);
            btnShareOpen.Location = new Point(304, 32); btnShareOpen.Size = new Size(48, 28);
            btnShareOpen.Click += (s, e) => OpenFolder(_shareDir);

            Label lblRecv = new Label { Text = "iPad 上传接收目录", Location = new Point(14, 68), AutoSize = true, ForeColor = TextMuted, Font = new Font("Microsoft YaHei UI", 8.5f, FontStyle.Bold) };
            _txtReceiveDir = new TextBox { ReadOnly = true, Text = _receiveDir, Location = new Point(14, 90), Size = new Size(232, 26), BackColor = Color.FromArgb(248, 250, 252) };
            Button btnRecvPick = CreateFlatButton("更改", SoftSlate, TextMain);
            btnRecvPick.Location = new Point(252, 88); btnRecvPick.Size = new Size(48, 28);
            btnRecvPick.Click += (s, e) => PickFolder(ref _receiveDir, _txtReceiveDir, false);
            Button btnRecvOpen = CreateFlatButton("打开", SoftSlate, TextMain);
            btnRecvOpen.Location = new Point(304, 88); btnRecvOpen.Size = new Size(48, 28);
            btnRecvOpen.Click += (s, e) => { Directory.CreateDirectory(_receiveDir); OpenFolder(_receiveDir); };

            Label lblPort = new Label { Text = "服务端口", Location = new Point(14, 130), AutoSize = true, ForeColor = TextMuted, Font = new Font("Microsoft YaHei UI", 8.5f, FontStyle.Bold) };
            _numPort = new NumericUpDown { Minimum = 1024, Maximum = 65535, Value = _port, Location = new Point(84, 127), Size = new Size(80, 26) };
            Button btnApplyPort = CreateFlatButton("应用端口", SoftSlate, TextMain);
            btnApplyPort.Location = new Point(172, 126); btnApplyPort.Size = new Size(78, 28);
            btnApplyPort.Click += (s, e) => ApplyNewPort((int)_numPort.Value);

            _lblReceiveLog = new Label { Text = "提示：iPad 传来的文本不会自动覆盖电脑剪贴板。", Location = new Point(14, 164), Size = new Size(340, 34), ForeColor = TextMuted, Font = new Font("Microsoft YaHei UI", 8.5f) };
            dirCard.Controls.AddRange(new Control[] { lblShare, _txtShareDir, btnSharePick, btnShareOpen, lblRecv, _txtReceiveDir, btnRecvPick, btnRecvOpen, lblPort, _numPort, btnApplyPort, _lblReceiveLog });

            leftCol.Controls.Add(qrCard);
            leftCol.Controls.Add(quickCard);
            leftCol.Controls.Add(dirCard);
            InitializePhoneRow(qrCard, quickCard, dirCard);

            // Right column: Chat box
            Panel rightCard = new Panel { Dock = DockStyle.Fill, BackColor = CardBg, Padding = new Padding(1) };
            rightCard.Paint += (s, e) => DrawRoundedBorder(e.Graphics, rightCard.ClientRectangle, CardBorder, 10);

            Panel chatHeader = new Panel { Dock = DockStyle.Top, Height = 46, BackColor = Color.FromArgb(248, 250, 252), Padding = new Padding(14, 10, 14, 8) };
            chatHeader.Paint += (s, e) => e.Graphics.DrawLine(new Pen(CardBorder), 0, chatHeader.Height - 1, chatHeader.Width, chatHeader.Height - 1);
            Label lblChatTitle = new Label { Text = "文字互传（按需点复制，不覆盖剪贴板）", Font = new Font("Microsoft YaHei UI", 10f, FontStyle.Bold), ForeColor = TextMain, AutoSize = true, Location = new Point(14, 12) };
            Button btnClearChat = CreateFlatButton("清空记录", Color.White, TextMuted);
            btnClearChat.Size = new Size(76, 26);
            btnClearChat.Anchor = AnchorStyles.Top | AnchorStyles.Right;
            btnClearChat.Location = new Point(chatHeader.Width - 90, 10);
            btnClearChat.Click += (s, e) => { if (_server != null) _server.ClearMessages(); _chatFlow.Controls.Clear(); };
            chatHeader.Controls.AddRange(new Control[] { lblChatTitle, btnClearChat });

            _chatFlow = new FlowLayoutPanel { Dock = DockStyle.Fill, AutoScroll = true, FlowDirection = FlowDirection.TopDown, WrapContents = false, BackColor = Color.FromArgb(248, 250, 252), Padding = new Padding(14) };
            _chatFlow.SizeChanged += (s, e) => RelayoutChatCards();

            Panel chatBottom = new Panel { Dock = DockStyle.Bottom, Height = 82, BackColor = Color.White, Padding = new Padding(12) };
            chatBottom.Paint += (s, e) => e.Graphics.DrawLine(new Pen(CardBorder), 0, 0, chatBottom.Width, 0);
            TableLayoutPanel inputLayout = new TableLayoutPanel
            {
                Dock = DockStyle.Fill,
                ColumnCount = 2,
                RowCount = 1,
                BackColor = Color.White,
                Margin = new Padding(0)
            };
            inputLayout.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 100f));
            inputLayout.ColumnStyles.Add(new ColumnStyle(SizeType.Absolute, 104f));
            inputLayout.RowStyles.Add(new RowStyle(SizeType.Percent, 100f));

            _txtChatInput = new TextBox
            {
                Multiline = true,
                ScrollBars = ScrollBars.Vertical,
                Dock = DockStyle.Fill,
                Margin = new Padding(0, 0, 10, 0),
                BorderStyle = BorderStyle.FixedSingle,
                Font = new Font("Microsoft YaHei UI", 10f)
            };
            _txtChatInput.KeyDown += (s, e) => { if (e.KeyCode == Keys.Enter && !e.Shift) { e.SuppressKeyPress = true; SendPcMessage(); } };

            Button btnSend = CreateFlatButton("发送给 iPad", PrimaryBlue, Color.White);
            btnSend.Dock = DockStyle.Fill;
            btnSend.Margin = new Padding(0);
            btnSend.Click += (s, e) => SendPcMessage();

            inputLayout.Controls.Add(_txtChatInput, 0, 0);
            inputLayout.Controls.Add(btnSend, 1, 0);
            chatBottom.Controls.Add(inputLayout);

            rightCard.Controls.Add(_chatFlow);
            rightCard.Controls.Add(chatBottom);
            rightCard.Controls.Add(chatHeader);

            main.Controls.Add(leftCol, 0, 0);
            main.Controls.Add(rightCard, 1, 0);

            Controls.Add(main);
            Controls.Add(header);
        }

        private void HandleFileDragEnter(object sender, DragEventArgs e)
        {
            if (e.Data != null && e.Data.GetDataPresent(DataFormats.FileDrop))
                e.Effect = DragDropEffects.Copy;
            else
                e.Effect = DragDropEffects.None;
        }

        private void HandleFileDragDrop(object sender, DragEventArgs e)
        {
            if (e.Data == null || !e.Data.GetDataPresent(DataFormats.FileDrop)) return;
            string[] files = e.Data.GetData(DataFormats.FileDrop) as string[];
            if (files == null || files.Length == 0) return;
            AddQuickShareFiles(files);
        }

        private void BtnQuickAdd_Click(object sender, EventArgs e)
        {
            using (OpenFileDialog ofd = new OpenFileDialog { Multiselect = true, Title = "选择要临时分享给 iPad 的文件" })
            {
                if (ofd.ShowDialog() == DialogResult.OK)
                    AddQuickShareFiles(ofd.FileNames);
            }
        }

        private void AddQuickShareFiles(string[] paths)
        {
            int added = 0;
            foreach (string path in paths)
            {
                if (!File.Exists(path)) continue;
                string full = Path.GetFullPath(path);
                if (_server != null)
                {
                    if (_server.AddQuickShare(full) != null) added++;
                }
                if (!_quickSharePaths.Contains(full))
                    _quickSharePaths.Add(full);
            }
            RefreshQuickShareList();
            if (added > 0)
                _lblReceiveLog.Text = "已添加 " + added + " 个临时快捷分享文件到 iPad 顶部。";
        }

        private void RemoveSelectedQuickShare()
        {
            if (_lstQuickShare.SelectedIndex < 0) return;
            QuickShareListItem item = _lstQuickShare.SelectedItem as QuickShareListItem;
            if (item == null) return;
            if (_server != null && !string.IsNullOrEmpty(item.Id))
                _server.RemoveQuickShare(item.Id);
            _quickSharePaths.RemoveAll(p => string.Equals(p, item.FullPath, StringComparison.OrdinalIgnoreCase));
            RefreshQuickShareList();
        }

        private void ClearQuickSharesUi()
        {
            if (_server != null) _server.ClearQuickShares();
            _quickSharePaths.Clear();
            RefreshQuickShareList();
        }

        private void RefreshQuickShareList()
        {
            _lstQuickShare.BeginUpdate();
            _lstQuickShare.Items.Clear();
            if (_server != null)
            {
                List<QuickShareItem> items = _server.GetQuickShares();
                foreach (QuickShareItem q in items)
                    _lstQuickShare.Items.Add(new QuickShareListItem { Id = q.Id, Name = q.Name, FullPath = q.FullPath, Size = q.Size });
            }
            _lstQuickShare.EndUpdate();
            _lblQuickHint.Text = _lstQuickShare.Items.Count == 0
                ? "拖入任意文件会置顶在 iPad 文件页顶部，双击条目可移除"
                : ("当前置顶 " + _lstQuickShare.Items.Count + " 个文件 · 双击条目可移除");
        }

        private class QuickShareListItem
        {
            public string Id;
            public string Name;
            public string FullPath;
            public long Size;

            public override string ToString()
            {
                string sz = Size >= 1048576
                    ? (Size / 1048576.0).ToString("0.0") + " MB"
                    : (Size >= 1024 ? (Size / 1024.0).ToString("0.0") + " KB" : Size + " B");
                return Name + "  (" + sz + ")";
            }
        }

        private void OpenSettingsDialog()
        {
            using (Form dlg = new Form())
            {
                dlg.Text = "设置与扩展工具";
                dlg.Size = new Size(440, 320);
                dlg.FormBorderStyle = FormBorderStyle.FixedDialog;
                dlg.StartPosition = FormStartPosition.CenterParent;
                dlg.MaximizeBox = false;
                dlg.MinimizeBox = false;
                dlg.BackColor = BgCanvas;
                dlg.Font = new Font("Microsoft YaHei UI", 9.5f);

                // Section 1: Auto-start
                Panel startupCard = CreateRoundedCard(14, 14, 396, 86);
                Label lblAutoTitle = new Label { Text = "开机自启", Font = new Font("Microsoft YaHei UI", 10f, FontStyle.Bold), ForeColor = TextMain, Location = new Point(14, 12), AutoSize = true };
                CheckBox chkAutoStart = new CheckBox
                {
                    Text = "开机自动启动 KTLanDrop（静默最小化到系统托盘）",
                    Location = new Point(14, 42),
                    AutoSize = true,
                    ForeColor = TextMain,
                    Checked = StartupHelper.IsAutoStartEnabled()
                };
                chkAutoStart.CheckedChanged += (s, e) =>
                {
                    string err;
                    if (!StartupHelper.SetAutoStart(chkAutoStart.Checked, Application.ExecutablePath, out err))
                    {
                        MessageBox.Show("设置开机自启失败：" + err, "KTLanDrop", MessageBoxButtons.OK, MessageBoxIcon.Warning);
                        chkAutoStart.Checked = StartupHelper.IsAutoStartEnabled();
                    }
                };
                startupCard.Controls.AddRange(new Control[] { lblAutoTitle, chkAutoStart });

                // Section 2: Sunshine external tool
                Panel sunCard = CreateRoundedCard(14, 112, 396, 152);
                Label lblSunTitle = new Label { Text = "Sunshine 串流服务联动（外部工具）", Font = new Font("Microsoft YaHei UI", 10f, FontStyle.Bold), ForeColor = TextMain, Location = new Point(14, 12), AutoSize = true };
                Label lblSunState = new Label { Text = "检测中...", Location = new Point(14, 42), Size = new Size(368, 42), ForeColor = TextMuted };
                Button btnSunToggle = CreateFlatButton("开启串流服务", PrimaryBlue, Color.White);
                btnSunToggle.Location = new Point(14, 96);
                btnSunToggle.Size = new Size(140, 34);
                Button btnSunManual = CreateFlatButton("设为手动启动", SoftSlate, TextMain);
                btnSunManual.Location = new Point(164, 96);
                btnSunManual.Size = new Size(140, 34);

                Action refreshSun = () =>
                {
                    SunshineState st = SunshineHelper.GetState();
                    if (!st.Installed)
                    {
                        lblSunState.Text = "未检测到本机安装 SunshineService。如需串流，请前往 Sunshine 官方仓库自行安装后再使用本联动。";
                        btnSunToggle.Visible = false;
                        btnSunManual.Visible = false;
                        return;
                    }
                    lblSunState.Text = "服务状态：" + (st.IsRunning ? "运行中" : "已停止") + "   |   启动类型：" + (st.IsManual ? "手动启动" : "自动启动（开机自启）");
                    btnSunToggle.Visible = true;
                    btnSunToggle.Text = st.IsRunning ? "关闭串流服务" : "开启串流服务";
                    btnSunToggle.BackColor = st.IsRunning ? StatusRed : StatusGreen;
                    btnSunToggle.ForeColor = Color.White;

                    btnSunManual.Visible = !st.IsManual;
                };

                btnSunToggle.Click += (s, e) =>
                {
                    SunshineState st = SunshineHelper.GetState();
                    if (!st.Installed) return;
                    string err;
                    if (!SunshineHelper.SetRunningWithUac(!st.IsRunning, out err) && !string.IsNullOrEmpty(err))
                        MessageBox.Show("切换 Sunshine 服务失败：" + err, "KTLanDrop", MessageBoxButtons.OK, MessageBoxIcon.Warning);
                    refreshSun();
                };

                btnSunManual.Click += (s, e) =>
                {
                    string err;
                    if (SunshineHelper.SetManualStartWithUac(out err))
                    {
                        refreshSun();
                        MessageBox.Show("已将 SunshineService 改为手动启动（不影响当前运行状态）。", "KTLanDrop", MessageBoxButtons.OK, MessageBoxIcon.Information);
                    }
                    else if (!string.IsNullOrEmpty(err))
                    {
                        MessageBox.Show("修改启动类型失败：" + err, "KTLanDrop", MessageBoxButtons.OK, MessageBoxIcon.Warning);
                    }
                };

                refreshSun();
                sunCard.Controls.AddRange(new Control[] { lblSunTitle, lblSunState, btnSunToggle, btnSunManual });

                dlg.Controls.Add(startupCard);
                dlg.Controls.Add(sunCard);
                dlg.ShowDialog(this);
            }
        }

        private void SendPcMessage()
        {
            string txt = _txtChatInput.Text.Trim();
            if (string.IsNullOrEmpty(txt) || _server == null) return;
            _txtChatInput.Clear();
            _server.AddMessage("电脑", txt);
        }

        private const int CollapsedTextHeight = 112;

        private void AddMessageCard(ChatMessage msg)
        {
            if (InvokeRequired) { BeginInvoke(new Action<ChatMessage>(AddMessageCard), msg); return; }

            bool isPc = msg.Sender == "电脑";
            string displayTxt = (msg.Text ?? "").Replace("\r\n", "\n").Replace("\n", Environment.NewLine);
            Color cardBg = isPc ? Color.FromArgb(239, 246, 255) : Color.White;
            Color borderColor = isPc ? Color.FromArgb(191, 219, 254) : CardBorder;

            int cardWidth = Math.Max(220, _chatFlow.ClientSize.Width - 34);
            Panel card = new Panel
            {
                Width = cardWidth,
                BackColor = cardBg,
                Margin = new Padding(0, 0, 0, 10)
            };
            card.Paint += (s, e) => DrawRoundedBorder(e.Graphics, card.ClientRectangle, borderColor, 8);

            Label lblMeta = new Label
            {
                Text = (isPc ? "电脑" : "iPad") + " · " + msg.Time,
                ForeColor = isPc ? PrimaryBlue : TextMuted,
                Font = new Font("Microsoft YaHei UI", 8.5f, FontStyle.Bold),
                AutoSize = true,
                Location = new Point(12, 9)
            };

            Button btnCopy = CreateFlatButton("复制", SoftSlate, TextMain);
            btnCopy.Size = new Size(56, 24);
            btnCopy.Font = new Font("Microsoft YaHei UI", 8.5f);
            btnCopy.Anchor = AnchorStyles.Top | AnchorStyles.Right;
            btnCopy.Location = new Point(card.Width - 68, 6);
            btnCopy.Click += (s, e) => { Clipboard.SetText(msg.Text ?? ""); btnCopy.Text = "已复制"; };

            TextBox txtBody = new TextBox
            {
                Text = displayTxt,
                ReadOnly = true,
                Multiline = true,
                WordWrap = true,
                BorderStyle = BorderStyle.None,
                BackColor = cardBg,
                ForeColor = TextMain,
                Font = new Font("Microsoft YaHei UI", 9.5f),
                Location = new Point(12, 36),
                Width = card.Width - 24,
                Anchor = AnchorStyles.Top | AnchorStyles.Left | AnchorStyles.Right
            };

            Button btnExpand = CreateFlatButton("展开全文", SoftSlate, PrimaryBlue);
            btnExpand.Size = new Size(76, 24);
            btnExpand.Font = new Font("Microsoft YaHei UI", 8.5f);
            btnExpand.Anchor = AnchorStyles.Top | AnchorStyles.Right;
            btnExpand.Location = new Point(card.Width - 150, 6);
            btnExpand.Visible = false;

            bool isExpanded = false;
            Action updateLayout = () =>
            {
                int txtW = Math.Max(120, card.Width - 24);
                txtBody.Width = txtW;
                Size measured = TextRenderer.MeasureText(
                    string.IsNullOrEmpty(displayTxt) ? " " : displayTxt,
                    txtBody.Font,
                    new Size(txtW, int.MaxValue),
                    TextFormatFlags.WordBreak | TextFormatFlags.TextBoxControl);
                int fullH = Math.Max(22, measured.Height + 6);
                bool needCollapse = fullH > CollapsedTextHeight + 18;
                btnExpand.Visible = needCollapse;
                if (needCollapse && !isExpanded)
                {
                    txtBody.Height = CollapsedTextHeight;
                    btnExpand.Text = "展开全文";
                }
                else
                {
                    txtBody.Height = fullH;
                    btnExpand.Text = "收起";
                }
                card.Height = txtBody.Bottom + 10;
            };

            btnExpand.Click += (s, e) =>
            {
                isExpanded = !isExpanded;
                _chatFlow.SuspendLayout();
                updateLayout();
                _chatFlow.ResumeLayout(true);
            };

            card.Tag = updateLayout;
            updateLayout();

            card.Controls.AddRange(new Control[] { lblMeta, btnExpand, btnCopy, txtBody });
            _chatFlow.Controls.Add(card);
            _chatFlow.ScrollControlIntoView(card);
        }

        private void RelayoutChatCards()
        {
            int targetW = Math.Max(220, _chatFlow.ClientSize.Width - 34);
            _chatFlow.SuspendLayout();
            foreach (Control c in _chatFlow.Controls)
            {
                c.Width = targetW;
                Action act = c.Tag as Action;
                if (act != null) act();
            }
            _chatFlow.ResumeLayout(true);
        }

        private class ChatWheelFilter : IMessageFilter
        {
            private readonly FlowLayoutPanel _panel;
            private const int WM_MOUSEWHEEL = 0x020A;

            public ChatWheelFilter(FlowLayoutPanel panel)
            {
                _panel = panel;
            }

            public bool PreFilterMessage(ref Message m)
            {
                if (m.Msg != WM_MOUSEWHEEL || _panel.IsDisposed || !_panel.Visible) return false;
                Point pt = Cursor.Position;
                Rectangle rect = _panel.RectangleToScreen(_panel.ClientRectangle);
                if (!rect.Contains(pt)) return false;

                int delta = (short)((m.WParam.ToInt64() >> 16) & 0xFFFF);
                if (_panel.VerticalScroll.Visible)
                {
                    int step = -(delta / 120) * 48;
                    int next = Math.Max(_panel.VerticalScroll.Minimum,
                        Math.Min(_panel.VerticalScroll.Maximum - _panel.VerticalScroll.LargeChange + 1,
                        _panel.VerticalScroll.Value + step));
                    _panel.VerticalScroll.Value = Math.Max(0, next);
                    _panel.PerformLayout();
                    return true;
                }
                return false;
            }
        }

        private void InitializePhoneRow(Panel qrCard, Panel quickCard, Panel dirCard)
        {
            var row = new Panel { Location = new Point(14, 246), Size = new Size(340, 34), Visible = false };
            var name = new Label
            {
                Size = new Size(222, 28), TextAlign = ContentAlignment.MiddleLeft,
                AutoEllipsis = true, UseMnemonic = false, ForeColor = StatusGreen
            };
            var browse = CreateFlatButton("浏览手机文件", SoftSlate, PrimaryBlue);
            browse.SetBounds(228, 0, 112, 28);
            browse.Click += BrowsePhone;
            row.Controls.AddRange(new Control[] { name, browse });
            qrCard.Controls.Add(row);

            // Visible also reflects the tray-hidden form, so track expansion separately.
            bool expanded = false;
            _refreshPhoneLink = () =>
            {
                string phoneName = null, url;
                bool active = _server != null && _server.TryGetActivePhoneLink(out phoneName, out url);
                name.Text = active ? "● " + phoneName : "";
                if (active == expanded) return;
                expanded = active;
                int delta = active ? row.Height : -row.Height;
                qrCard.Height += delta;
                quickCard.Top += delta;
                dirCard.Top += delta;
                row.Visible = active;
                qrCard.Invalidate();
            };
            _phoneTimer.Tick += (s, e) => _refreshPhoneLink();
        }

        private void PhoneLinkChanged()
        {
            if (!IsHandleCreated || IsDisposed || Disposing) return;
            try { BeginInvoke(_refreshPhoneLink); }
            catch (InvalidOperationException) { } // Window closed during notification.
        }

        private void BrowsePhone(object sender, EventArgs e)
        {
            string name, url;
            if (_server == null || !_server.TryGetActivePhoneLink(out name, out url))
            {
                _refreshPhoneLink();
                MessageBox.Show(this, "手机共享已关闭或超时", "KTLanDrop");
                return;
            }
            try
            {
                Process.Start(new ProcessStartInfo(url) { UseShellExecute = true });
            }
            catch (System.ComponentModel.Win32Exception)
            {
                MessageBox.Show(this, "无法打开浏览器，请检查默认浏览器设置。", "KTLanDrop");
            }
        }

        private void StartServer(bool autoFallbackPort)
        {
            if (!Directory.Exists(_shareDir)) _shareDir = Environment.GetFolderPath(Environment.SpecialFolder.DesktopDirectory);
            int attempts = autoFallbackPort ? 10 : 1;
            Exception lastEx = null;

            for (int i = 0; i < attempts; i++)
            {
                int tryPort = _port + i;
                try
                {
                    var srv = new HttpServer(_shareDir, _receiveDir, tryPort);
                    srv.OnMessageAdded += AddMessageCard;
                    srv.OnPhoneLinkChanged += PhoneLinkChanged;
                    srv.OnFileReceived += path =>
                    {
                        if (InvokeRequired) BeginInvoke(new Action(() => _lblReceiveLog.Text = "收到新文件：" + Path.GetFileName(path)));
                    };
                    foreach (string p in _quickSharePaths)
                    {
                        if (File.Exists(p)) srv.AddQuickShare(p);
                    }
                    srv.Start();
                    _server = srv;
                    _phoneTimer.Start();
                    _port = tryPort;
                    if (_numPort != null) _numPort.Value = _port;
                    _lblStatus.Text = "● 运行中 (端口 " + _port + ")";
                    _lblStatus.ForeColor = StatusGreen;
                    if (autoFallbackPort && _port != _preferredPort)
                    {
                        _lblPortWarn.Text = "原端口 " + _preferredPort + " 被占，已顺延至 " + _port;
                        _lblPortWarn.Visible = true;
                    }
                    else
                    {
                        _lblPortWarn.Visible = false;
                    }
                    _btnToggle.Text = "停止服务";
                    _btnToggle.BackColor = StatusRed;
                    RefreshQuickShareList();
                    return;
                }
                catch (Exception ex)
                {
                    lastEx = ex;
                }
            }
            MessageBox.Show("启动服务失败：" + (lastEx != null ? lastEx.Message : "端口被占用"), "KTLanDrop", MessageBoxButtons.OK, MessageBoxIcon.Error);
        }

        private void ApplyNewPort(int newPort)
        {
            if (newPort == _port && _server != null && _server.IsRunning) return;
            StopServer();
            _port = newPort;
            _preferredPort = newPort;
            StartServer(false);
            SaveSettings();
            RefreshNetworkAndFirewall();
        }

        private void StopServer()
        {
            _phoneTimer.Stop();
            if (_server != null)
            {
                _server.OnPhoneLinkChanged -= PhoneLinkChanged;
                _server.Stop();
                _server = null;
            }
            _refreshPhoneLink();
            _lblStatus.Text = "● 已停止";
            _lblStatus.ForeColor = TextMuted;
            _lblPortWarn.Visible = false;
            _btnToggle.Text = "启动服务";
            _btnToggle.BackColor = PrimaryBlue;
        }

        private void RefreshNetworkAndFirewall()
        {
            string tsIp = FirewallHelper.GetTailscaleIp();
            bool hasTs = !string.IsNullOrEmpty(tsIp);
            if (!hasTs) _useTailscaleUrl = false;

            if (_btnNetMode != null)
            {
                _btnNetMode.Visible = hasTs;
                if (_useTailscaleUrl)
                {
                    _btnNetMode.Text = "切回局域网";
                    _btnNetMode.BackColor = PrimaryBlue;
                    _btnNetMode.ForeColor = Color.White;
                }
                else
                {
                    _btnNetMode.Text = "Tailscale";
                    _btnNetMode.BackColor = SoftSlate;
                    _btnNetMode.ForeColor = PrimaryBlue;
                }
            }
            if (_lblQrTip != null)
            {
                _lblQrTip.Text = _useTailscaleUrl ? "Tailscale 远程访问" : "iPad 扫码或主屏幕直连";
            }

            string ip = (_useTailscaleUrl && hasTs) ? tsIp : FirewallHelper.GetBestLanIp();
            string url = "http://" + ip + ":" + _port;
            _txtUrl.Text = url;
            if (_picQr.Image != null) _picQr.Image.Dispose();
            _picQr.Image = QrGenerator.Generate(url, 6);

            bool ok = FirewallHelper.IsFirewallRulePresent(_port);
            if (ok && hasTs)
            {
                bool tsOk = FirewallHelper.IsTailscaleRuleAllowed(_port);
                _lblFwStatus.Text = tsOk ? "防火墙已放行 (局域网+远程)" : "防火墙未放行 Tailscale";
                _lblFwStatus.ForeColor = tsOk ? StatusGreen : StatusAmber;
            }
            else
            {
                _lblFwStatus.Text = ok ? "防火墙已放行 (局域网)" : "未配置防火墙规则";
                _lblFwStatus.ForeColor = ok ? StatusGreen : StatusAmber;
            }
        }

        private void BtnFw_Click(object sender, EventArgs e)
        {
            string err;
            if (FirewallHelper.AddLanFirewallRuleWithUac(_port, out err))
            {
                RefreshNetworkAndFirewall();
                bool hasTs = !string.IsNullOrEmpty(FirewallHelper.GetTailscaleIp());
                string scope = hasTs ? "局域网 + Tailscale 远程" : "局域网";
                MessageBox.Show("已添加防火墙放行规则（端口 " + _port + "，" + scope + "），以后启动不再弹窗！", "KTLanDrop", MessageBoxButtons.OK, MessageBoxIcon.Information);
            }
            else
            {
                MessageBox.Show("未能添加规则：" + (err ?? "用户取消或权限不足"), "KTLanDrop", MessageBoxButtons.OK, MessageBoxIcon.Warning);
            }
        }

        private void PickFolder(ref string field, TextBox box, bool isShare)
        {
            using (FolderBrowserDialog fbd = new FolderBrowserDialog { SelectedPath = Directory.Exists(field) ? field : "" })
            {
                if (fbd.ShowDialog() == DialogResult.OK)
                {
                    field = fbd.SelectedPath;
                    box.Text = field;
                    if (_server != null)
                    {
                        if (isShare) _server.ShareRoot = field;
                        else _server.ReceiveRoot = field;
                    }
                    SaveSettings();
                }
            }
        }

        private static void OpenFolder(string path)
        {
            if (Directory.Exists(path)) Process.Start("explorer.exe", path);
        }

        private void LoadSettings()
        {
            if (!File.Exists(_settingsPath)) return;
            foreach (string line in File.ReadAllLines(_settingsPath, Encoding.UTF8))
            {
                int idx = line.IndexOf('=');
                if (idx <= 0) continue;
                string k = line.Substring(0, idx).Trim();
                string v = line.Substring(idx + 1).Trim();
                if (k == "ShareDir" && Directory.Exists(v)) _shareDir = v;
                else if (k == "ReceiveDir" && !string.IsNullOrEmpty(v)) _receiveDir = v;
                else if (k == "Port")
                {
                    int p;
                    if (int.TryParse(v, out p) && p >= 1024 && p <= 65535) _port = p;
                }
            }
        }

        private void SaveSettings()
        {
            File.WriteAllLines(_settingsPath, new[]
            {
                "ShareDir=" + _shareDir,
                "ReceiveDir=" + _receiveDir,
                "Port=" + _preferredPort
            }, Encoding.UTF8);
        }

        private void InitializeTray()
        {
            ContextMenuStrip menu = new ContextMenuStrip();
            menu.Items.Add("显示主界面", null, (s, e) => RestoreFromTray());
            menu.Items.Add("复制访问网址", null, (s, e) => { if (!string.IsNullOrEmpty(_txtUrl.Text)) Clipboard.SetText(_txtUrl.Text); });
            menu.Items.Add("手机回收文件 · 获取配对码", null, (s, e) =>
            {
                if (_server == null || !StudyRecycle.InStudy(_server.ShareRoot))
                {
                    MessageBox.Show(@"请先启动服务并共享 E:\study 或其子目录。", "手机回收文件");
                    return;
                }
                MessageBox.Show("一次性配对码：" + _server.Recycle.Enable()
                    + "\n\n30 分钟内有效。配对后长期授权，重新配对将替换原手机。\n仅在可信网络使用，请勿向他人透露。", "手机回收文件");
            });
            menu.Items.Add("手机回收文件 · 撤销授权", null, (s, e) =>
            {
                try
                {
                    (_server == null ? new StudyRecycle() : _server.Recycle).Revoke();
                    MessageBox.Show("已撤销手机授权，下一次回收文件需要重新配对。", "手机回收文件");
                }
                catch (Exception) { MessageBox.Show("撤销失败，请检查授权文件权限。", "手机回收文件"); }
            });
            menu.Items.Add("设置与工具...", null, (s, e) => { RestoreFromTray(); OpenSettingsDialog(); });
            menu.Items.Add(new ToolStripSeparator());
            menu.Items.Add("退出 KTLanDrop", null, (s, e) => Close());

            Icon appIcon = SystemIcons.Application;
            try { appIcon = Icon.ExtractAssociatedIcon(Application.ExecutablePath) ?? SystemIcons.Application; } catch { }

            _trayIcon = new NotifyIcon
            {
                Icon = appIcon,
                Text = "KTLanDrop 局域网互传",
                ContextMenuStrip = menu,
                Visible = true
            };
            _trayIcon.DoubleClick += (s, e) => RestoreFromTray();

            Resize += (s, e) =>
            {
                if (WindowState == FormWindowState.Minimized)
                {
                    Hide();
                    if (!_trayHintShown)
                    {
                        _trayHintShown = true;
                        _trayIcon.ShowBalloonTip(1500, "KTLanDrop", "已最小化到系统托盘，双击图标可恢复窗口", ToolTipIcon.Info);
                    }
                }
            };
        }

        private void RestoreFromTray()
        {
            Show();
            WindowState = FormWindowState.Normal;
            Activate();
        }

        protected override void OnFormClosing(FormClosingEventArgs e)
        {
            if (_trayIcon != null)
            {
                _trayIcon.Visible = false;
                _trayIcon.Dispose();
                _trayIcon = null;
            }
            SaveSettings();
            StopServer();
            _phoneTimer.Dispose();
            base.OnFormClosing(e);
        }

        private static Panel CreateRoundedCard(int x, int y, int w, int h)
        {
            Panel p = new Panel { Location = new Point(x, y), Size = new Size(w, h), BackColor = CardBg };
            p.Paint += (s, e) => DrawRoundedBorder(e.Graphics, p.ClientRectangle, CardBorder, 10);
            return p;
        }

        private static void DrawRoundedBorder(Graphics g, Rectangle bounds, Color borderColor, int radius)
        {
            g.SmoothingMode = SmoothingMode.AntiAlias;
            Rectangle rect = new Rectangle(bounds.X, bounds.Y, bounds.Width - 1, bounds.Height - 1);
            int d = radius * 2;
            using (GraphicsPath path = new GraphicsPath())
            {
                path.AddArc(rect.X, rect.Y, d, d, 180, 90);
                path.AddArc(rect.Right - d, rect.Y, d, d, 270, 90);
                path.AddArc(rect.Right - d, rect.Bottom - d, d, d, 0, 90);
                path.AddArc(rect.X, rect.Bottom - d, d, d, 90, 90);
                path.CloseFigure();
                using (Pen pen = new Pen(borderColor))
                {
                    g.DrawPath(pen, path);
                }
            }
        }

        private static Button CreateFlatButton(string text, Color bg, Color fg)
        {
            Button b = new Button { Text = text, BackColor = bg, ForeColor = fg, FlatStyle = FlatStyle.Flat, Cursor = Cursors.Hand };
            b.FlatAppearance.BorderSize = 0;
            return b;
        }

        [STAThread]
        public static void Main(string[] args)
        {
            bool startMinimized = false;
            if (args != null)
            {
                foreach (string a in args)
                {
                    if (string.Equals(a, "--minimized", StringComparison.OrdinalIgnoreCase) ||
                        string.Equals(a, "/minimized", StringComparison.OrdinalIgnoreCase))
                    {
                        startMinimized = true;
                    }
                }
            }
            try { SetProcessDPIAware(); } catch { }
            Application.EnableVisualStyles();
            Application.SetCompatibleTextRenderingDefault(false);
            Application.Run(new MainForm(startMinimized));
        }
    }
}
