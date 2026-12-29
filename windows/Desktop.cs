using System;
using System.Diagnostics;
using System.Drawing;
using System.IO;
using System.Linq;
using System.Threading;
using System.Threading.Tasks;
using System.Windows.Forms;
using System.Collections.Generic;
using NAPS2.Scan;
using NAPS2.Images;
using NAPS2.Images.Gdi;
using NAPS2.ImportExport;
using NAPS2.Pdf;

internal sealed partial class Desktop : Form
{
    static readonly Color Ink = Color.FromArgb(16, 59, 64);
    static readonly Color Muted = Color.FromArgb(86, 103, 130);
    static readonly Color Accent = Color.FromArgb(0, 107, 101);
    static readonly Color Surface = Color.FromArgb(242, 246, 246);
    static readonly string Scans = Path.Combine(Scanner.Root, "scans");
    readonly ScannerPreferences preferences;
    readonly Label defaultName = Caption(Ui.T("未设默认扫描仪","No default"), 9);
    readonly Button pin = ActionButton(Ui.T("设为默认扫描仪","Set default"));
    string? loadedDevice;
    readonly ComboBox devices = Picker(Ui.T("扫描仪","Scanner")), paper = Picker(Ui.T("纸张","Paper"));
    readonly Label paperLabel = Caption(Ui.T("纸张尺寸","Paper size"), 10, true);
    readonly TableLayoutPanel sizeRow = Grid([-44,-24,-8,-24],[-1],Color.White);
    readonly NumericUpDown width = Millimetres(Ui.T("纸张宽度（毫米）","Width (mm)"),1000,210), height = Millimetres(Ui.T("纸张高度（毫米）","Height (mm)"),2000,297);
    readonly CheckBox hidden = new() { Dock = DockStyle.Fill, ForeColor = Muted, Visible = false };
    readonly Label hint = Caption(Ui.T("扫描件保存在本机，可导出图片或 PDF。","Saved locally. Export to images or PDF."), 9);
    bool syncing, paperEdited;
    DeviceChoice[] detected = [];
    static NumericUpDown Millimetres(string name,int maximum,int value) => new() {
        AccessibleName = name, Dock = DockStyle.Fill, Minimum = 10, Maximum = maximum,
        Value = value, Margin = new Padding(2,5,0,0)
    };
    readonly Button refresh = ActionButton(Ui.T("查找网络","Network")), local = ActionButton(Ui.T("查找 USB 等","USB & local"));
    readonly Button start = ActionButton(Ui.T("开始双面扫描","Start duplex scan"), true);
    readonly Button advanced = ActionButton(Ui.T("高级设置","Settings")), pdf = ActionButton(Ui.T("导出 PDF","Save PDF")), images = ActionButton(Ui.T("导出图片","Images"));
    readonly Label feed = Caption(Ui.T("双面进纸","Duplex"), 10, true);
    ScanProfile profile = new();
    ScanProfile? pendingProfile;
    ScanProfile batchSettings = new();
    PageBatch currentBatch = new();
    bool exporting;
    readonly Label status = Caption(Ui.T("正在查找扫描仪…","Finding scanners…")), settings = Caption(""), counter = Caption(Ui.T("尚未扫描","No pages"));
    readonly PageGallery gallery = new();
    readonly Label empty = Caption(Ui.T("将纸张放入进纸器，选择设备后开始扫描。\n\n扫描后，点击缩略图可放大查看。","Choose a scanner and load the original.\n\nClick a thumbnail to zoom."), 11);
    DeviceChoice[] choices = Array.Empty<DeviceChoice>();
    CancellationTokenSource? operation;
    string? folder;
    bool scanning;

    static Label Caption(string text, float size = 10, bool bold = false) => new() {
        Text = text, Font = new Font("Microsoft YaHei UI", size, bold ? FontStyle.Bold : FontStyle.Regular),
        ForeColor = bold ? Ink : Muted, Dock = DockStyle.Fill, TextAlign = ContentAlignment.MiddleLeft,
        AutoEllipsis = true, UseMnemonic = false, Margin = Padding.Empty
    };
    static ComboBox Picker(string name) => new() {
        DropDownStyle = ComboBoxStyle.DropDownList, AccessibleName = name, Dock = DockStyle.Fill,
        IntegralHeight = true, DropDownWidth = 410, Margin = new Padding(0, 5, 0, 0)
    };
    sealed record DeviceEntry(DeviceChoice Device, bool IsDefault)
    {
        public string Label => $"{(Device.Connected ? "" : Ui.T("[未确认] ","[Unverified] "))}{Device.Name}   ·   {Device.Driver}";
        public override string ToString() => IsDefault ? Label + Ui.T("（默认）"," (Default)") : Label;
    }

    void DrawDevice(object? sender, DrawItemEventArgs e)
    {
        e.DrawBackground();
        if (e.Index < 0 || e.Index >= devices.Items.Count) return;
        var item = devices.Items[e.Index];
        var entry = item as DeviceEntry;
        var bounds = e.Bounds;
        var font = devices.Font;
        var flags = TextFormatFlags.SingleLine | TextFormatFlags.VerticalCenter | TextFormatFlags.NoPrefix;
        var color = devices.Enabled ? e.ForeColor : SystemColors.GrayText;
        if (entry?.IsDefault == true) {
            // Reserve the right edge even in the narrower, collapsed selection.
            int width = TextRenderer.MeasureText(e.Graphics, Ui.T(" 默认 "," Default "), font).Width;
            var tag = new Rectangle(bounds.Right - width, bounds.Y, width, bounds.Height);
            bool highlighted = (e.State & DrawItemState.Selected) != 0;
            TextRenderer.DrawText(e.Graphics, Ui.T("默认","Default"), font, tag,
                highlighted || !devices.Enabled || SystemInformation.HighContrast ? color : Accent,
                flags | TextFormatFlags.HorizontalCenter);
            bounds.Width = Math.Max(0, bounds.Width - width);
        }
        TextRenderer.DrawText(e.Graphics, entry?.Label ?? item?.ToString(), font, bounds, color,
            flags | TextFormatFlags.EndEllipsis);
        e.DrawFocusRectangle();
    }
    static Button ActionButton(string text, bool primary = false)
    {
        var b = new Button { Text = text, FlatStyle = FlatStyle.Flat, BackColor = primary ? Accent : Color.White,
            ForeColor = primary ? Color.White : Accent, Dock = DockStyle.Fill, Cursor = Cursors.Hand, Margin = new Padding(3) };
        b.FlatAppearance.BorderColor = primary ? Accent : Color.FromArgb(196, 219, 215);
        return b;
    }
    // Positive values are fixed lengths, negative values share the remaining space.
    static TableLayoutPanel Grid(int[] cols, int[] rows, Color background)
    {
        var grid = new TableLayoutPanel { Dock = DockStyle.Fill, Margin = Padding.Empty, BackColor = background,
            ColumnCount = cols.Length, RowCount = rows.Length };
        foreach (var n in cols) grid.ColumnStyles.Add(new ColumnStyle(n > 0 ? SizeType.Absolute : SizeType.Percent, Math.Abs(n)));
        foreach (var n in rows) grid.RowStyles.Add(new RowStyle(n > 0 ? SizeType.Absolute : SizeType.Percent, Math.Abs(n)));
        return grid;
    }

    public Desktop(ScannerPreferences? preferences = null)
    {
        this.preferences = preferences ?? new ScannerPreferences(Scanner.Root);
        Text = Ui.T("纸渡扫描 · ScanFerry","ScanFerry");
        AutoScaleMode = AutoScaleMode.Dpi;
        AutoScaleDimensions = new SizeF(96, 96);
        Font = new Font("Microsoft YaHei UI", 10);
        Icon = Icon.ExtractAssociatedIcon(Path.Combine(AppContext.BaseDirectory, "ScanFerry.exe"));
        StartPosition = FormStartPosition.CenterScreen;
        ClientSize = new Size(1020, 644);
        MinimumSize = new Size(910, 620);
        var body = Grid([358, -1], [74, -1, 48], Surface);
        Controls.Add(body);
        var top = Grid([50, -1, 102, 138, 105, 110], [-1], Color.White);
        top.Padding = new Padding(18, 14, 18, 14);
        body.Controls.Add(top, 0, 0);
        body.SetColumnSpan(top, 2);
        top.Controls.Add(new PictureBox { Image = Icon?.ToBitmap(), SizeMode = PictureBoxSizeMode.Zoom, Dock = DockStyle.Fill }, 0, 0);
        top.Controls.Add(Caption(Ui.T(" 纸渡扫描 · ScanFerry"," ScanFerry"), 16, true), 1, 0);
        var help = ActionButton(Ui.T("使用说明","Help"));
        var project = ActionButton("GitHub");
        top.Controls.Add(language, 2, 0);
        top.Controls.Add(printerInfo, 3, 0);
        top.Controls.Add(help, 4, 0);
        top.Controls.Add(project, 5, 0);
        help.Click += (_, _) => ShowNotices(true);
        project.Click += (_, _) => {
            try { Open("https://github.com/yuxioyr/ScanFerry"); }
            catch (Exception e) { status.Text = e.Message; }
        };

        var left = Grid([-1], [42, 36, 36, 30, 38, 36, 54, -1, 48, 46], Color.White);
        left.Margin = new Padding(18, 18, 8, 16);
        left.Padding = new Padding(18, 14, 18, 14);
        body.Controls.Add(left, 0, 1);
        var line = Grid([-1, 90, 108], [-1], Color.White);
        line.Controls.Add(Caption(Ui.T("扫描仪","Scanner"), 12, true), 0, 0);
        line.Controls.Add(refresh, 1, 0);
        line.Controls.Add(local, 2, 0);
        left.Controls.Add(line, 0, 0);
        devices.DrawMode = DrawMode.OwnerDrawFixed;
        devices.ItemHeight = devices.Font.Height + 4;
        devices.DrawItem += DrawDevice;
        left.Controls.Add(devices, 0, 1);
        var defaults = Grid([-1,138],[-1],Color.White);
        defaults.Controls.Add(defaultName,0,0);
        defaults.Controls.Add(pin,1,0);
        left.Controls.Add(defaults,0,2);
        pin.AccessibleName = Ui.T("默认扫描仪","Default scanner");
        pin.Click += (_,_) => ToggleDefault();
        left.Controls.Add(paperLabel, 0, 3);
        Ui.FormatPaper(paper);
        paper.Items.AddRange(ScanProfile.Papers);
        paper.SelectedIndex = 0;
        sizeRow.Controls.Add(paper,0,0);
        sizeRow.Controls.Add(width,1,0);
        var times = Caption("×");
        times.TextAlign = ContentAlignment.MiddleCenter;
        sizeRow.Controls.Add(times,2,0);
        sizeRow.Controls.Add(height,3,0);
        left.Controls.Add(sizeRow, 0, 4);
        var config = Grid([-1,116], [-1], Color.White);
        config.Controls.Add(feed,0,0);
        config.Controls.Add(advanced,1,0);
        advanced.Click += (_,_) => {
            var chosen = Selected;
            using var editor = new SettingsDialog(chosen,profile,(string)paper.SelectedItem!);
            if (editor.ShowDialog(this) != DialogResult.OK) return;
            profile = editor.Profile;
            // Discovery can complete while the pre-selection dialog is open.
            pendingProfile = Selected == null ? profile : null;
            paperEdited = false;
            SyncPaper();
        };
        left.Controls.Add(config, 0, 5);
        left.Controls.Add(settings, 0, 6);
        var note = new Panel { Dock = DockStyle.Fill, Margin = Padding.Empty };
        note.Controls.Add(hint);
        note.Controls.Add(hidden);
        left.Controls.Add(note, 0, 7);
        left.Controls.Add(start, 0, 8);
        var view = ActionButton(Ui.T("打开扫描文件夹","Open scan folder"));
        left.Controls.Add(view, 0, 9);
        view.Click += (_, _) => {
            try { Open(Directory.CreateDirectory(folder ?? (profile.Output.Length > 0 ? profile.Output : Scans)).FullName); }
            catch (Exception e) { status.Text = e.Message; }
        };

        var right = Grid([-1], [44, 0, -1, 28], Color.White);
        right.RowStyles[1].SizeType=SizeType.AutoSize;
        right.Padding = new Padding(16, 12, 16, 14);
        right.Margin = new Padding(8, 18, 18, 16);
        body.Controls.Add(right, 1, 1);
        var previewTop = Grid([-1,76,76,76,99,92],[-1],Color.White);
        previewTop.Controls.Add(Caption(Ui.T("扫描预览","Preview"), 12, true), 0, 0);
        pdf.Enabled = images.Enabled = false;
        pdf.Click += async (_,_) => await Export();
        images.Click += async (_,_) => await ExportImages();
        previewTop.Controls.Add(importButton,1,0);
        previewTop.Controls.Add(editButton,2,0);
        previewTop.Controls.Add(printButton,3,0);
        previewTop.Controls.Add(images,4,0);
        previewTop.Controls.Add(pdf,5,0);
        right.Controls.Add(previewTop, 0, 0);
        gallery.SelectionChanged += UpdatePreview;
        empty.TextAlign = ContentAlignment.MiddleCenter;
        empty.BackColor = Surface;
        var stage = new Panel { Dock = DockStyle.Fill, Margin = new Padding(0, 6, 0, 10) };
        stage.Controls.Add(gallery);
        stage.Controls.Add(empty);
        empty.BringToFront();
        right.Controls.Add(stage, 0, 2);
        right.Controls.Add(counter, 0, 3);
        InitEditor(right);
        var footer = Grid([-1, 172], [-1], Color.White);
        footer.Padding = new Padding(20, 4, 18, 4);
        footer.Controls.Add(status, 0, 0);
        var licenses = new LinkLabel {
            Text = Ui.T($"开源许可 · v{typeof(Desktop).Assembly.GetName().Version?.ToString(3)}",$"Licenses · v{typeof(Desktop).Assembly.GetName().Version?.ToString(3)}"),
            AutoSize = true, Anchor = AnchorStyles.Right, LinkBehavior = LinkBehavior.HoverUnderline,
            LinkColor = Muted, ActiveLinkColor = Accent, VisitedLinkColor = Muted,
            AccessibleName = Ui.T("开源许可","Licenses"), TabStop = true
        };
        licenses.LinkClicked += (_, _) => ShowNotices(false);
        footer.Controls.Add(licenses, 1, 0);
        body.Controls.Add(footer, 0, 2);
        body.SetColumnSpan(footer, 2);

        refresh.Click += async (_, _) => await Discover();
        local.Click += async (_, _) => await Discover(true);
        hidden.CheckedChanged += (_,_) => {
            if (!syncing) Populate(Selected?.Id ?? this.preferences.PreferredId);
        };
        devices.SelectedIndexChanged += (_, _) => {
            if (!syncing) LoadChoice();
        };
        paper.SelectedIndexChanged += (_, _) => EditPaper();
        width.ValueChanged += (_, _) => EditPaper();
        height.ValueChanged += (_, _) => EditPaper();
        start.Click += async (_, _) => {
            if (scanning) { operation?.Cancel(); start.Enabled = false; status.Text = Ui.T("正在停止，请等待进纸器停稳…","Stopping. Wait for the feeder to stop…"); }
            else await Scan();
        };
        FormClosing += (_, e) => {
            if (exporting) { e.Cancel = true; status.Text = Ui.T("请等待导出完成。","Wait for export to finish."); return; }
            if (scanning) { e.Cancel = true; status.Text = Ui.T("请先停止扫描，再关闭窗口。","Stop scanning before closing."); return; }
            operation?.Cancel();
        };
        start.EnabledChanged += (_, _) => start.BackColor = start.Enabled ? Accent : Surface;
        start.Enabled = false;
        devices.Items.Add(Ui.T("正在检测扫描仪…","Checking for scanners…"));
        devices.SelectedIndex = 0;
        SyncPaper();
        status.Text = Ui.T("正在查找网络扫描仪，USB 设备请点击「查找 USB 等」。","Finding network devices. Choose USB & local for installed drivers.");
        RestorePages();
    }

    void EditPaper()
    {
        if (syncing) return;
        paperEdited = Selected == null;
        profile = profile with { Paper = (string)paper.SelectedItem!, WidthMm = (int)width.Value, HeightMm = (int)height.Value };
        ShowDimensions();
        UpdateSettings();
    }

    void LoadChoice()
    {
        var id = Selected?.Id;
        if (id != null && id == loadedDevice) { UpdateSettings(); return; }
        loadedDevice = id;
        var saved = pendingProfile ?? (id != null ? preferences.Load(id) : new ScanProfile());
        profile = paperEdited ? saved with { Paper = profile.Paper, WidthMm = profile.WidthMm, HeightMm = profile.HeightMm } : saved;
        if (id != null) { pendingProfile = null; paperEdited = false; }
        SyncPaper();
    }

    void ToggleDefault()
    {
        if (operation != null) return;
        var device = Selected;
        var pinned = preferences.Pinned;
        bool clear = pinned != null && (device == null || device.Id == pinned.Id);
        if (!clear && device?.Connected != true) return;
        try {
            preferences.SetDefault(clear ? null : device);
            syncing = true;
            try {
                for (int i = 1; i < devices.Items.Count; i++) {
                    var entry = (DeviceEntry)devices.Items[i]!;
                    bool pinnedNow = !clear && entry.Device.Id == device!.Id;
                    if (entry.IsDefault != pinnedNow) devices.Items[i] = entry with { IsDefault = pinnedNow };
                }
            } finally { syncing = false; }
            devices.Invalidate();
            UpdateSettings();
            status.Text = clear ? Ui.T("已取消默认扫描仪，下次优先使用上次扫描成功的设备。","Default cleared. The last successful device will be preferred.") :
                Ui.T($"已将 {device!.Name} 设为默认扫描仪，临时使用其他设备不会更改默认选择。",$"Default set to {device!.Name}. Switching devices will not change it.");
        } catch (Exception ex) when (ex is IOException or UnauthorizedAccessException) {
            status.Text = Ui.T("无法保存默认扫描仪，请检查本机设置目录的写入权限。","Check permissions to save the default scanner.");
        }
    }

    void SyncPaper()
    {
        syncing = true;
        paper.SelectedItem = profile.Paper;
        width.Value = profile.WidthMm;
        height.Value = profile.HeightMm;
        syncing = false;
        ShowDimensions();
        UpdateSettings();
    }

    void ShowDimensions()
    {
        bool custom = paper.SelectedItem is "自定义";
        paperLabel.Text = custom ? Ui.T("纸张尺寸  ·  宽 × 高（毫米）","Paper size · W × H (mm)") : Ui.T("纸张尺寸","Paper size");
        sizeRow.SuspendLayout();
        int[] weights = custom ? [44,24,8,24] : [100,0,0,0];
        for (int i = 0; i < weights.Length; i++) {
            sizeRow.ColumnStyles[i].Width = weights[i];
        }
        foreach (Control control in sizeRow.Controls) control.Visible = control == paper || custom;
        sizeRow.ResumeLayout();
    }

    void ShowNotices(bool help)
    {
        using var viewer = new Notices(help);
        viewer.ShowDialog(this);
    }

    void Open(string path)
    {
        try { Process.Start(new ProcessStartInfo(path) { UseShellExecute = true }); }
        catch (Exception e) { status.Text = Ui.T("打开失败，请检查安装文件。","Check the installed files. ") + e.Message; }
    }

    DeviceChoice? Selected => devices.SelectedIndex > 0 && devices.SelectedIndex <= choices.Length
        ? choices[devices.SelectedIndex - 1] : null;

    void UpdateSettings()
    {
        if (operation != null) return;
        var device = Selected;
        var pinned = preferences.Pinned;
        bool clear = pinned != null && (device == null || device.Id == pinned.Id);
        defaultName.Text = pinned == null ? Ui.T("未设默认扫描仪","No default") :
            device?.Id == pinned.Id ? Ui.T("当前为默认扫描仪","Default scanner") : Ui.T("默认：","Default: ") + pinned.Name + " · " + pinned.Driver;
        pin.Text = clear ? Ui.T("取消默认","Unset default") : Ui.T("设为默认扫描仪","Set default");
        pin.Enabled = clear || device?.Connected == true;
        string size = (string)paper.SelectedItem!;
        feed.Text = profile.Feed;
        paper.Enabled = !profile.Native;
        width.Enabled = height.Enabled = !profile.Native;
        start.Text = profile.Native ? Ui.T("使用厂商界面扫描","Use driver interface") :
            Ui.T("开始","Start ") + (profile.Duplex ? Ui.T("双面扫描","duplex scan") : profile.Source == PaperSource.Feeder ? Ui.T("单面扫描","simplex scan") : Ui.T("平板扫描","flatbed scan"));
        advanced.Enabled = !scanning;
        start.Enabled = false;
        settings.Text = pendingProfile == null ? Ui.T("可先在高级设置中预设扫描参数。","Use Settings to configure a preset.") : Ui.T("已预设参数，选择扫描仪后生效。","Preset ready. Choose a scanner.");
        if (device == null) {
            status.Text = choices.Length == 0 ? Ui.T("未发现网络扫描仪，可点击「查找 USB 等」。","No network scanners found. Try USB & local.") : Ui.T("请选择扫描仪，扫描后将记住选择。","Select a scanner. The app will remember it.");
            if (pinned != null && !choices.Any(d => d.Connected && d.Id == pinned.Id))
                status.Text = Ui.T($"未检测到默认扫描仪 {pinned.Name}（{pinned.Driver}），请检查连接或手动选择其他设备。",$"Default scanner {pinned.Name} ({pinned.Driver}) unavailable. Select another device.");
            return;
        }
        try {
            var opts = profile.Options(null,device,size);
            string color = (profile.Color ?? opts.BitDepth) switch { BitDepth.Color => Ui.T("彩色","Color"), BitDepth.Grayscale => Ui.T("灰度","Gray"), _ => Ui.T("黑白","B&W") };
            if (profile.Color != null && profile.Color != opts.BitDepth) color += Ui.T("（转换）"," (converted)");
            settings.Text = $"{opts.Dpi} dpi  ·  {color}  ·  {profile.Extension.ToUpperInvariant()}  ·  " +
                (profile.SkipBlank ? Ui.T("排除空白页","Skip blanks") : Ui.T("保留空白页","Keep blanks")) + "\n" +
                (profile.Duplex ? (opts.FlipDuplexedPages ? Ui.T("背面旋转 180°","Rotate backs 180°") : Ui.T("背面保持原方向","Keep backs")) + "  ·  " : "") +
                (profile.Deskew ? Ui.T("自动纠偏","Deskew") : Ui.T("不纠偏","No deskew"));
            start.Enabled = !exporting;
            if (profile.Native) {
                settings.Text = Ui.T("扫描参数由厂商界面指定。\n按单页保存为 ","The driver controls scanning.\nSave pages as ") + profile.Extension.ToUpperInvariant();
                status.Text = Ui.T("确认扫描后将打开厂商设置窗口。","The driver interface will open after confirmation.");
                return;
            }
            status.Text = device.Caps == null ? Ui.T("将于扫描时核对驱动能力，建议先试扫一张。","Capabilities will be checked at scan time. Try a test page.") :
                profile.Source == PaperSource.Flatbed ? Ui.T("设备就绪，请将原稿放在平板上。","Ready. Place the original on the glass.") : Ui.T("设备就绪，请将纸张放入进纸器。","Ready. Load the document feeder.");
            if (size == "自定义") status.Text = Ui.T($"纸张 {profile.WidthMm} × {profile.HeightMm} mm，请核对进纸方向。",$"Check orientation for {profile.WidthMm} × {profile.HeightMm} mm paper.");
            if (!device.Connected) status.Text = Ui.T("未确认连接。请先核对设备，扫描时可能弹出厂商窗口。","Connection unverified. Check the device before scanning.");
        } catch (IOException e) { status.Text = e.Message; settings.Text = Ui.T("请修改纸张或高级设置。","Adjust paper size or settings."); }
    }

    internal async Task Discover(bool includeLocal = false)
    {
        if (operation != null) return;
        using var cts = new CancellationTokenSource();
        operation = cts;
        UpdatePreview();
        refresh.Enabled = local.Enabled = start.Enabled = devices.Enabled = hidden.Enabled = pin.Enabled = false;
        string? preferred = Selected?.Id ?? preferences.PreferredId;
        status.Text = Devices.DiscoveryDrivers(includeLocal,preferred).Any(d => d != Driver.Escl)
            ? Ui.T("正在查找网络和本机驱动，部分厂商可能显示窗口…","Finding scanners. A driver dialog may open…") : Ui.T("正在查找网络扫描仪，USB 设备请点击「查找 USB 等」。","Finding network devices. Choose USB & local for installed drivers.");
        try {
            var items = await Devices.List(cts.Token, includeLocal, preferred);
            if (IsDisposed) return;
            SetChoices(items, preferred);
        }
        catch (OperationCanceledException) { return; }
        catch (Exception e) { if (!IsDisposed) status.Text = Devices.Error(e); return; }
        finally {
            operation = null;
            if (!IsDisposed) {
                refresh.Enabled = local.Enabled = devices.Enabled = hidden.Enabled = true;
                pin.Enabled = Selected?.Connected == true || (Selected == null && preferences.Pinned != null);
                UpdatePreview();
            }
        }
        UpdateSettings();
    }

    internal void SetChoices(DeviceChoice[] items, string? preferred)
    {
        detected = items;
        syncing = true;
        hidden.Checked = false;
        int missing = items.Count(d => !d.Connected);
        hidden.Text = Ui.T($"显示未确认连接的驱动（{missing}）",$"Show unverified drivers ({missing})");
        hidden.Visible = missing > 0;
        hint.Visible = missing == 0;
        syncing = false;
        Populate(preferred);
    }

    void Populate(string? preferred)
    {
        syncing = true;
        var items = detected.Where(d => d.Connected || hidden.Checked).ToArray();
        devices.Items.Clear();
        choices = items;
        devices.Items.Add(items.Length == 0 ? Ui.T("未发现已连接的扫描仪","No connected devices") : Ui.T("请选择扫描仪","Select a scanner"));
        var pinnedId = preferences.Pinned?.Id;
        foreach (var d in items) devices.Items.Add(new DeviceEntry(d, d.Id == pinnedId));
        int index = Array.FindIndex(items, d => d.Connected && d.Id == preferred);
        if (preferred == null && items.Count(d => d.Connected && d.Issue == null) == 1)
            index = Array.FindIndex(items, d => d.Connected && d.Issue == null);
        devices.SelectedIndex = index + 1;
        syncing = false;
        LoadChoice();
    }

    internal static int[] GroupSheets(IEnumerable<int> pageNumbers, bool duplex) =>
        pageNumbers.Select(n => duplex ? (n + 1) / 2 : n).Distinct().Order().ToArray();

    void UpdatePreview()
    {
        counter.Text = currentBatch.Count == 0 ? Ui.T("尚未扫描","No pages") :
            Ui.T($"{gallery.CurrentLabel}    共 {currentBatch.Count} 张 / {currentBatch.Pages} 页",$"{gallery.CurrentLabel}    {currentBatch.Count} sheets / {currentBatch.Pages} pages") +
            (editBar.Visible ? Ui.T("   拖动整张排序，双击放大","   Drag sheets to move · Double-click to zoom") : "");
        empty.Visible = currentBatch.Count == 0;
        bool idle=operation==null && !scanning && !exporting;
        pdf.Enabled = images.Enabled = printButton.Enabled = editButton.Enabled = idle && currentBatch.Count>0;
        importButton.Enabled=language.Enabled=printerInfo.Enabled=idle;
        editBar.Enabled=gallery.Editing=editBar.Visible && editButton.Enabled;
    }

    internal void BeginBatch(string path, ScanProfile plan)
    {
        folder = path;
        batchSettings = plan;
        currentBatch=new PageBatch();
        editBar.Visible=false;
        editButton.Text=Ui.T("整理","Edit");
        gallery.ClearPages();
        UpdatePreview();
    }

    internal void AddPage(int number, string path)
    {
        currentBatch.Add(number,path,batchSettings.Duplex);
        gallery.Append(number, path, batchSettings.Duplex);
        UpdatePreview();
    }

    internal static async Task ExportPages(string[] paths, string output)
    {
        using var context = new ScanningContext(new GdiImageContext());
        var importer = new ImageImporter(context);
        var images = new List<ProcessedImage>();
        var tmp = output + "." + Guid.NewGuid().ToString("N") + ".tmp";
        try {
            foreach (var path in paths)
                await foreach (var image in importer.Import(path)) images.Add(image);
            if (images.Count != paths.Length || images.Count == 0)
                throw new IOException(Ui.T("读取的页数不完整，请核对扫描文件。","Missing pages. Check the files."));
            using (var stream = new FileStream(tmp, FileMode.CreateNew, FileAccess.ReadWrite))
                if (!await new PdfExporter(context).Export(stream, images)) throw new IOException(Ui.T("PDF 导出未完成。","PDF export incomplete."));
            File.Move(tmp,output,true);
        }
        finally {
            foreach (var img in images) img.Dispose();
            if (File.Exists(tmp)) File.Delete(tmp);
        }
    }

    internal static string[] SheetFiles(SortedDictionary<int,string> batch, int number, bool duplex) =>
        batch.Where(item => (duplex ? (item.Key+1)/2 : item.Key) == number).Select(item => item.Value).ToArray();

    async Task ExportImages()
    {
        if (currentBatch.Count == 0 || scanning || exporting || folder == null) return;
        var current = currentBatch.Rows[currentBatch.Find(gallery.CurrentSheet)];
        using var dialog = new ImageExport(currentBatch.Pages,current.Paths.Count(),Path.GetDirectoryName(folder)!);
        if (dialog.ShowDialog(this) != DialogResult.OK) return;
        var paths = dialog.CurrentOnly ? current.Paths.ToArray() : currentBatch.Paths;
        var names = dialog.CurrentOnly ? current.Names.ToArray() : currentBatch.Names;
        var target = dialog.Destination;
        var extension = dialog.Extension;
        exporting = true; UpdatePreview();
        pdf.Enabled = images.Enabled = start.Enabled = false;
        status.Text = Ui.T($"正在导出 {paths.Length} 页图片…",$"Saving {paths.Length} images…");
        string outcome;
        try {
            var result = await Task.Run(() => ImageExport.Write(paths,target,extension,batchSettings.Quality,names));
            outcome = Ui.T($"已导出 {paths.Length} 页图片到 {result}",$"Saved {paths.Length} images to {result}");
            if (MessageBox.Show(this, outcome + Ui.T("\n\n打开导出文件夹？","\n\nOpen folder?"), Ui.T("图片导出完成","Images saved"),
                MessageBoxButtons.YesNo, MessageBoxIcon.Information) == DialogResult.Yes) Open(result);
        }
        catch (Exception e) { outcome = Ui.T("图片导出未完成。","Export failed. ") + e.Message; }
        finally { exporting = false; UpdatePreview(); UpdateSettings(); }
        status.Text = outcome;
    }

    async Task Export()
    {
        if (currentBatch.Count == 0 || scanning || exporting) return;
        using var dialog = new SaveFileDialog { Filter = Ui.T("PDF 文档|*.pdf","PDF document|*.pdf"), DefaultExt = "pdf",
            FileName = Ui.T("扫描件-","Scan-") + Path.GetFileName(folder) + ".pdf", InitialDirectory = folder };
        if (dialog.ShowDialog(this) != DialogResult.OK) return;
        var output = dialog.FileName;
        var paths = currentBatch.Paths;
        if (paths.Contains(output, StringComparer.OrdinalIgnoreCase)) { status.Text = Ui.T("请选择新的 PDF 文件名。","Choose a new PDF name."); return; }
        exporting = true; UpdatePreview();
        pdf.Enabled = images.Enabled = start.Enabled = false;
        status.Text = Ui.T("正在导出多页 PDF…","Saving PDF…");
        string outcome;
        try {
            await Task.Run(() => ExportPages(paths, output));
            outcome = Ui.T($"已导出 {paths.Length} 页 PDF，原始图片已保留。",$"Saved {paths.Length} pages. Originals kept.");
        } catch (Exception e) { outcome = Ui.T("PDF 导出失败。","PDF export failed. ") + e.Message; }
        finally { exporting = false; UpdatePreview(); UpdateSettings(); }
        status.Text = outcome;
    }

    async Task Scan()
    {
        var device = Selected;
        if (device == null || operation != null || exporting) return;
        string size = (string)paper.SelectedItem!;
        var plan = profile with { Paper = size };
        if(currentBatch.Count>0){
            var action=MessageBox.Show(this,Ui.T("追加到当前批次？\n选“否”开始新批次，保留原扫描文件。","Append to this batch?\nChoose No to start a new batch. Original files are kept."),
                Text,MessageBoxButtons.YesNoCancel,MessageBoxIcon.Question);
            if(action==DialogResult.Cancel) return;
            if(action==DialogResult.Yes){await CaptureSheets(currentBatch.Count,false,true);return;}
        }
        var owner = Handle;
        var prompt = plan.Native ? Ui.T("请在厂商窗口中核对扫描设置。","Check settings in the driver window.") :
            plan.Source == PaperSource.Flatbed ? Ui.T("将扫描平板上的原稿。","Scan the flatbed original.") : Ui.T("将扫描进纸器内全部纸张。","Scan all sheets in the feeder.");
        if (plan.SkipBlank) prompt += Ui.T("\n已开启排除空白页，请核对页码，避免原稿缺页。","\nBlank removal is on. Check the page sequence.");
        string label = plan.Native ? Ui.T("由驱动指定","Driver settings") : size == "自定义" ? $"{plan.WidthMm} × {plan.HeightMm} mm" : size;
        string destination = plan.Output.Length == 0 ? Scans : plan.Output;
        if (MessageBox.Show(this, Ui.T($"{device.Name}\n{label} · {plan.Feed}\n{settings.Text}\n\n{prompt}\n保存到 {destination}\n确认开始？",$"{device.Name}\n{label} · {plan.Feed}\n{settings.Text}\n\n{prompt}\nSave to {destination}\nStart scanning?"),
            Text, MessageBoxButtons.OKCancel, MessageBoxIcon.Question, MessageBoxDefaultButton.Button2) != DialogResult.OK) return;
        using var cts = new CancellationTokenSource(TimeSpan.FromMinutes(20));
        operation = cts;
        scanning = true;
        UpdatePreview();
        start.Text = Ui.T("停止扫描","Stop scan");
        hidden.Enabled = width.Enabled = height.Enabled = images.Enabled = pin.Enabled = false;
        refresh.Enabled = local.Enabled = paper.Enabled = devices.Enabled = advanced.Enabled = pdf.Enabled = false;
        status.Text = Ui.T("正在连接扫描仪…","Connecting…");
        string? batch = null;
        var saved = new SortedDictionary<int,string>();
        IProgress<(int count, int number, string path)> progress = new Progress<(int count, int number, string path)>(page => {
            if (operation != cts) return;
            if (page.count == 0) return;
            if (folder!=batch) BeginBatch(batch!,plan);
            AddPage(page.number, page.path);
            status.Text = Ui.T($"正在扫描，已保存 {page.count} 页…",$"Scanning · {page.count} pages saved…");
        });
        string outcome;
        try {
            await Task.Run(() => {
                using var mutex = Scanner.AcquireScanner();
                try {
                    int current = 0;
                    Devices.Scan(device.Id, plan, d => {
                        batch = Scanner.NewFolder(plan.Output);
                        return d.Id == device.Id;
                    }, n => {
                        current = n;
                        return Path.Combine(batch!,plan.PageName(n));
                    }, n => {
                        if (n == 0) { progress.Report((0,0,batch!)); return; }
                        var path = Path.Combine(batch!,plan.PageName(current));
                        saved.Add(current,path);
                        progress.Report((n,current,path));
                    }, cts.Token, owner).GetAwaiter().GetResult();
                } finally { mutex.ReleaseMutex(); }
            });
            cts.Token.ThrowIfCancellationRequested();
            outcome = saved.Count == 0 ? Ui.T("未保存图片，请检查进纸器和空白页设置。","No pages saved. Check the feeder and blank removal settings.") :
                plan.Duplex && !plan.SkipBlank && saved.Count % 2 != 0 ? Ui.T($"仅收到 {saved.Count} 页，正反面不完整，请检查漏扫。",$"Only {saved.Count} pages received. Check for missing sides.") :
                Ui.T($"扫描完成，已保存 {saved.Count} 页。",$"Saved {saved.Count} pages. ") + (plan.SkipBlank ? Ui.T("已过滤空白页，请核对页码。","Blank pages removed. Check numbering.") : "");
            try {
                if (preferences.Remember(device.Id, plan, saved.Count)) outcome += Ui.T(" 已记住该扫描仪的设置。"," Settings saved.");
            } catch (Exception) { outcome += Ui.T(" 未能完整保存本次扫描设置。"," Could not save all settings."); }
        }
        catch (Exception e) { outcome = Devices.Error(e) + (saved.Count > 0 ? Ui.T($"。已保留 {saved.Count} 页，请核对。",$". Check the {saved.Count} saved pages.") : ""); }
        finally {
            scanning = false;
            operation = null;
            refresh.Enabled = local.Enabled = paper.Enabled = devices.Enabled = hidden.Enabled = true;
            UpdateSettings();
        }
        status.Text = outcome;
        if (batch != null && saved.Count>0) {
            BeginBatch(batch,plan);
            foreach (var entry in saved) AddPage(entry.Key, entry.Value);
            try { currentBatch.Store(preferences.BatchFile); }
            catch(Exception ex) { status.Text+=Ui.T(" 未保存页序。"," Order not saved. ")+ex.Message; }
        }
        UpdatePreview();
    }
}
