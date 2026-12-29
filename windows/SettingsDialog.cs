using System;
using System.Drawing;
using System.Linq;
using System.Windows.Forms;
using NAPS2.Images;
using NAPS2.Images.Transforms;
using NAPS2.Scan;

internal sealed class SettingsDialog : Form
{
    internal ScanProfile Profile { get; private set; }
    static readonly int[] Resolutions = [0,75,100,150,200,240,250,300,400,600,1200];
    static readonly PaperSource[] Sources = [PaperSource.Duplex,PaperSource.Feeder,PaperSource.Flatbed];
    static readonly string[] Formats = ["jpg","png","tif"];
    static readonly bool?[] Flips = [null,true,false];

    public SettingsDialog(DeviceChoice? device, ScanProfile profile, string paper)
    {
        Profile = profile;
        Text = Ui.T("高级设置 · ","Settings · ") + (device?.Name ?? Ui.T("预设扫描参数","Preset"));
        StartPosition = FormStartPosition.CenterParent;
        AutoScaleMode = AutoScaleMode.Dpi;
        Font = new Font("Microsoft YaHei UI", 10);
        BackColor = Color.White;
        ClientSize = new Size(660, 518);
        MinimumSize = new Size(565, 470);
        Padding = new Padding(14);
        var tabs = new TabControl { Dock = DockStyle.Fill };
        var bottom = new FlowLayoutPanel { Dock = DockStyle.Bottom, Height = 54, Padding = new Padding(0,10,0,0),
            FlowDirection = FlowDirection.RightToLeft };
        Controls.Add(tabs);
        Controls.Add(bottom);
        var save = new Button { Text = Ui.T("应用设置","Apply"), Size = new Size(112,35), ForeColor = Color.White, BackColor = Color.FromArgb(0,107,101), FlatStyle = FlatStyle.Flat };
        var cancel = new Button { Text = Ui.T("取消","Cancel"), Size = new Size(90,35), DialogResult = DialogResult.Cancel };
        var reset = new Button { Text = Ui.T("恢复默认","Reset"), Size = new Size(108,35) };
        bottom.Controls.AddRange([save,cancel,reset]);
        CancelButton = cancel;
        TableLayoutPanel Tab(string title)
        {
            var page = new TabPage(title) { BackColor = Color.White, AutoScroll = true, Padding = new Padding(14,14,14,6) };
            var grid = new TableLayoutPanel { Dock = DockStyle.Top, AutoSize = true, ColumnCount = 2, RowCount = 0 };
            grid.ColumnStyles.Add(new ColumnStyle(SizeType.Absolute,185));
            grid.ColumnStyles.Add(new ColumnStyle(SizeType.Percent,100));
            page.Controls.Add(grid);
            tabs.TabPages.Add(page);
            return grid;
        }
        static void Row(TableLayoutPanel grid, string title, Control field, int height = 43)
        {
            int n = grid.RowCount++;
            grid.RowStyles.Add(new RowStyle(SizeType.Absolute,height));
            field.Anchor = AnchorStyles.Left | AnchorStyles.Right;
            field.AccessibleName = title.Length > 0 ? title : field.Text;
            if (title.Length > 0) {
                grid.Controls.Add(new Label { Text=title, Dock=DockStyle.Fill, TextAlign=ContentAlignment.MiddleLeft },0,n);
                grid.Controls.Add(field,1,n);
            } else {
                grid.Controls.Add(field,0,n);
                grid.SetColumnSpan(field,2);
            }
        }
        static ComboBox List(TableLayoutPanel g, string title, params string[] names)
        {
            var c = new ComboBox {DropDownStyle=ComboBoxStyle.DropDownList};
            c.Items.AddRange(names);
            Row(g,title,c);
            return c;
        }
        static NumericUpDown Number(TableLayoutPanel g,string title,int min,int max)
        {
            var c = new NumericUpDown {Minimum=min,Maximum=max};
            Row(g,title,c);
            return c;
        }
        static CheckBox Toggle(TableLayoutPanel g,string text)
        {
            var c = new CheckBox { Text=text,AutoSize=true };
            Row(g,"",c,38);
            return c;
        }
        static void Hint(TableLayoutPanel g,string text) =>
            Row(g,"",new Label { Text=text, ForeColor=Color.FromArgb(69,94,132), Height=52,TextAlign=ContentAlignment.MiddleLeft },58);

        var basic = Tab(Ui.T("扫描与输出","Scanning"));
        var feed = List(basic,Ui.T("进纸方式","Source"),Ui.T("自动进纸器 · 双面","Feeder · duplex"),Ui.T("自动进纸器 · 单面","Feeder · simplex"),Ui.T("平板","Flatbed"));
        var dpi = List(basic,Ui.T("分辨率","Resolution"),Resolutions.Select(n => n == 0 ? Ui.T("自动（优先 300 dpi）","Auto (prefer 300 dpi)") : n + " dpi").ToArray());
        var color = List(basic,Ui.T("色彩模式","Color mode"),Ui.T("自动（优先彩色）","Auto (prefer color)"),Ui.T("彩色","Color"),Ui.T("灰度","Gray"),Ui.T("黑白","B&W"));
        var align = List(basic,Ui.T("纸张对齐","Alignment"),Ui.T("右对齐","Right"),Ui.T("居中","Center"),Ui.T("左对齐","Left"));
        var scale = Number(basic,Ui.T("缩小倍数（1 为原图）","Scale divisor (1 = full)"),1,8);
        var format = List(basic,Ui.T("图片格式","Format"),"JPEG","PNG","TIFF");
        var quality = Number(basic,Ui.T("JPEG 质量（1–100）","JPEG quality (1–100)"),1,100);
        var lossless = Toggle(basic,Ui.T("最佳质量（选择 JPEG 时自动改存为无损 PNG）","Best quality (save as lossless PNG instead of JPEG)"));
        if (device == null) save.Text = Ui.T("应用预设","Use preset");
        Hint(basic,device == null ? Ui.T("预设应用到接下来选择的扫描仪，成功扫描后按设备保存。","Applies to the next device. Settings are saved after a successful scan.") :
            Ui.T("成功扫描后，自动记住此设备的参数。","Settings are saved for this device after a successful scan."));

        var image = Tab(Ui.T("图像处理","Processing"));
        var brightness = Number(image,Ui.T("亮度（-1000 至 1000）","Brightness (±1000)"),-1000,1000);
        var contrast = Number(image,Ui.T("对比度（-1000 至 1000）","Contrast (±1000)"),-1000,1000);
        var after = Toggle(image,Ui.T("在扫描后调整亮度和对比度","Adjust brightness and contrast after scanning"));
        var deskew = Toggle(image,Ui.T("自动校正倾斜","Deskew"));
        var autoCrop = Toggle(image,Ui.T("自动裁掉页面边缘（请检查页边内容）","Auto crop (check the edges after scanning)"));
        var correction = List(image,Ui.T("图像增强","Enhance"),Ui.T("关闭","Off"),Ui.T("文档","Document"),Ui.T("照片","Photo"));
        var rotation = List(image,Ui.T("整页旋转","Rotation"),Ui.T("不旋转","No rotation"),"90°","180°","270°");
        var flip = List(image,Ui.T("双面扫描的背面","Duplex backs"),Ui.T("跟随纸张（A4 旋转，A3 不旋转）","Auto (rotate for A4 only)"),Ui.T("旋转 180°","Rotate 180°"),Ui.T("保持原方向","Keep orientation"));

        var blank = Tab(Ui.T("空白页","Blanks"));
        var skip = Toggle(blank,Ui.T("排除空白页","Skip blanks"));
        var white = Number(blank,Ui.T("白色阈值（0–100）","White (0–100)"),0,100);
        var coverage = Number(blank,Ui.T("覆盖阈值（0–100）","Coverage (0–100)"),0,100);
        Hint(blank,Ui.T("双面原稿建议保留空白页。排除后文件编号可能跳号，导出前请核对页序。","Keep blank sides to preserve page order. Check numbering before exporting."));

        var driver = Tab(Ui.T("驱动与兼容性","Drivers"));
        var native = Toggle(driver,Ui.T("扫描时显示厂商设置界面（进纸和分辨率以厂商界面为准）","Use driver settings window (driver controls feed and resolution)"));
        native.Enabled = device?.Driver is "WIA" or "TWAIN";
        var stretch = Toggle(driver,Ui.T("扩展到纸张大小","Stretch to page"));
        var crop = Toggle(driver,Ui.T("裁剪到纸张大小","Crop to page"));
        var offset = Toggle(driver,Ui.T("基于对齐的偏移宽度（WIA）","Offset width by alignment (WIA)"));
        var wia = List(driver,Ui.T("WIA 版本","WIA version"),Ui.T("默认","Default"),"1.0","2.0");
        var transfer = List(driver,Ui.T("TWAIN 传输方式","TWAIN transfer"),Ui.T("默认","Default"),Ui.T("内存传输","Memory"),Ui.T("本地传输","Native transfer"));
        var progress = Toggle(driver,Ui.T("显示本地 TWAIN 进程","Show TWAIN progress"));
        offset.Enabled = wia.Enabled = device?.Driver == "WIA";
        transfer.Enabled = progress.Enabled = device?.Driver == "TWAIN";
        Hint(driver,device == null ? Ui.T("先在主界面选择扫描仪，即可调整对应驱动的选项。","Select a scanner first to configure its driver.") :
            Ui.T("当前驱动为 ","Current driver: ") + device.Driver + Ui.T("。仅可修改对应驱动的选项。请在主界面通过「查找 USB 等」选择本机驱动。",". Only relevant options are enabled. Use USB & local to choose a local driver."));

        var output = Tab(Ui.T("纸张与保存","Output"));
        var size = List(output,Ui.T("纸张尺寸","Paper size"),ScanProfile.Papers);
        Ui.FormatPaper(size);
        var width = Number(output,Ui.T("自定义宽度（毫米）","Custom width (mm)"),10,1000);
        var height = Number(output,Ui.T("自定义高度（毫米）","Custom height (mm)"),10,2000);
        var directory = new TextBox { ReadOnly=true, BackColor=Color.White };
        Row(output,Ui.T("图片保存目录","Save folder"),directory);
        var browse = new Button { Text=Ui.T("选择保存目录…","Browse…"),Height=32 };
        Row(output,"",browse);
        var clear = new Button { Text=Ui.T("使用默认目录","Use default folder"),Height=32 };
        Row(output,"",clear);
        Hint(output,Ui.T("每次扫描自动新建独立的批次文件夹。厂商设置界面可能更改页序，开启后按单页编号保存。","Each scan creates a folder. Driver dialogs may change page order. Their output is numbered as individual pages."));
        string path = "";
        void SetPath(string value) {
            path = value;
            directory.Text = value.Length == 0 ? System.IO.Path.Combine(Scanner.Root,"scans") : value;
        }
        browse.Click += (_,_) => {
            using var dialog = new FolderBrowserDialog { Description=Ui.T("选择扫描件保存目录","Choose a scan folder"), UseDescriptionForTitle=true };
            if (dialog.ShowDialog(this) == DialogResult.OK) SetPath(dialog.SelectedPath);
        };
        clear.Click += (_,_) => SetPath("");

        void State()
        {
            quality.Enabled = !lossless.Checked && format.SelectedIndex == 0;
            coverage.Enabled = skip.Checked;
            white.Enabled = skip.Checked && color.SelectedIndex != 3;
            flip.Enabled = !native.Checked && feed.SelectedIndex == 0;
            feed.Enabled = dpi.Enabled = color.Enabled = scale.Enabled = align.Enabled = size.Enabled = !native.Checked;
            width.Enabled = height.Enabled = !native.Checked && size.SelectedItem is "自定义";
        }
        void Fill(ScanProfile p)
        {
            feed.SelectedIndex = Array.IndexOf(Sources,p.Source);
            dpi.SelectedIndex = Array.IndexOf(Resolutions,p.Dpi);
            color.SelectedIndex = p.Color.HasValue ? (int)p.Color.Value+1 : 0;
            align.SelectedIndex = (int)p.Align;
            scale.Value = p.Scale;
            format.SelectedIndex = Array.IndexOf(Formats,p.Format);
            quality.Value = p.Quality;
            lossless.Checked = p.MaxQuality;
            brightness.Value = p.Brightness;
            contrast.Value = p.Contrast;
            after.Checked = p.AfterScan;
            deskew.Checked = p.Deskew;
            autoCrop.Checked = p.AutoCrop;
            correction.SelectedIndex = (int)p.Correction;
            rotation.SelectedIndex = p.Rotation/90;
            flip.SelectedIndex = Array.IndexOf(Flips,p.Flip);
            skip.Checked = p.SkipBlank;
            white.Value = p.White;
            coverage.Value = p.Coverage;
            stretch.Checked = p.Stretch;
            crop.Checked = p.Crop;
            offset.Checked = p.Offset;
            wia.SelectedIndex = (int)p.Wia;
            transfer.SelectedIndex = (int)p.Transfer;
            progress.Checked = p.TwainProgress;
            native.Checked = p.Native;
            size.SelectedItem = p.Paper;
            width.Value = p.WidthMm;
            height.Value = p.HeightMm;
            SetPath(p.Output);
            State();
        }
        Fill(profile with { Paper = paper });
        foreach (var c in new[]{feed,color,format,size}) c.SelectedIndexChanged += (_,_) => State();
        foreach (var c in new[]{lossless,skip,native}) c.CheckedChanged += (_,_) => State();
        reset.Click += (_,_) => Fill(new ScanProfile());
        save.Click += (_,_) => {
            var p = new ScanProfile {
                Source=Sources[feed.SelectedIndex], Dpi=Resolutions[dpi.SelectedIndex],
                Color=color.SelectedIndex == 0 ? null : (BitDepth)(color.SelectedIndex-1),
                Align=(HorizontalAlign)align.SelectedIndex, Scale=(int)scale.Value,
                Format=Formats[format.SelectedIndex], Quality=(int)quality.Value, MaxQuality=lossless.Checked,
                Brightness=(int)brightness.Value, Contrast=(int)contrast.Value, AfterScan=after.Checked,
                Deskew=deskew.Checked, AutoCrop=autoCrop.Checked, Correction=(CorrectionMode)correction.SelectedIndex,
                Rotation=rotation.SelectedIndex*90, Flip=Flips[flip.SelectedIndex],
                SkipBlank=skip.Checked, White=(int)white.Value, Coverage=(int)coverage.Value,
                Stretch=stretch.Checked, Crop=crop.Checked, Offset=offset.Checked,
                Wia=(WiaApiVersion)wia.SelectedIndex, Transfer=(TwainTransferMode)transfer.SelectedIndex,
                TwainProgress=progress.Checked, Native=native.Checked, Paper=(string)size.SelectedItem!,
                WidthMm=(int)width.Value, HeightMm=(int)height.Value, Output=path
            };
            try {
                if (device != null) p.Options(null,device,p.Paper);
                else p.Validate();
                Profile = p;
                DialogResult = DialogResult.OK;
            } catch (Exception e) { MessageBox.Show(this,e.Message,Ui.T("无法应用设置","Cannot apply settings")); }
        };
    }
}
