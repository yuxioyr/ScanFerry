using System;
using System.IO;
using System.Drawing;
using System.Linq;
using System.Threading;
using System.Windows.Forms;
using NAPS2.Images;
using NAPS2.Scan;

static void Check(bool condition, string name)
{
    if (!condition) throw new Exception(name);
}
static void Blocked(Action action)
{
    try { action(); }
    catch (IOException) { return; }
    throw new Exception("Expected unsupported scan settings to be rejected");
}

try {
if (args.Length==2 && args[0]=="--printer") {
    var result=PrinterInfo.Query(args[1],CancellationToken.None).GetAwaiter().GetResult();
    foreach (var key in new[]{"printer-make-and-model","printer-state","printer-state-reasons","queued-job-count"})
        if(result.TryGetValue(key,out var values)) Console.WriteLine(key+" "+string.Join(", ",values));
    foreach(var item in PrinterInfo.Supplies(result)) Console.WriteLine(item);
    return;
}
Blocked(()=>PrinterInfo.Endpoint("8.8.8.8"));
Check(PrinterInfo.Request(PrinterInfo.Endpoint("192.168.1.2"))[3]==11,"only IPP Get-Printer-Attributes");
Check(PrinterInfo.Supplies(new(){["marker-levels"]=["0","-3","99"]}).Select(x=>x.level).SequenceEqual([0,-1,99]),"unknown toner");
Check(PrinterInfo.Supplies(new(){["printer-supply"]=["level=1000;maxcapacity=2000;"]}).Single().level==50,"supply level");

var device = new ScanDevice(Driver.Wia, "test-id", "模拟扫描仪");
Check(Devices.DiscoveryDrivers(false).SequenceEqual([Driver.Escl]), "no vendor drivers at startup");
Check(UsbDevices.Matches("Canon iR4700 series",["Canon IR-4700 Series"]), "USB friendly name");
Check(!UsbDevices.Matches("Samsung SCX-4623 Series",["Samsung SCX-4624 Series"]), "reject similar model");
Check(!UsbDevices.Matches("TypeGeneric Network Scanner",[]), "driver alone is not a connection");
Console.WriteLine($"USB imaging device names: {UsbDevices.Present().Count}");
Check(Devices.DiscoveryDrivers(true).Contains(Driver.Wia) && Devices.DiscoveryDrivers(true).Contains(Driver.Twain),
    "manual local driver discovery");
var choice = Devices.Describe(device, null);
Check(Devices.DiscoveryDrivers(false,choice.Id).SequenceEqual([Driver.Escl,Driver.Wia]), "restore only preferred local driver");
Check(!choice.Verified && choice.Issue == null, "missing capabilities");
Check(Devices.Key(device) != Devices.Key(new ScanDevice(Driver.Twain, device.ID, device.Name)), "driver identity");
var simplex = Devices.Describe(device, new ScanCaps {
    PaperSourceCaps = new PaperSourceCaps { SupportsDuplex = false }
});
Blocked(() => new ScanProfile().Options(device,simplex,"A4"));
var small = Devices.Describe(device, new ScanCaps {
    PaperSourceCaps = new PaperSourceCaps { SupportsDuplex = true },
    DuplexCaps = new PerSourceCaps {
        PageSizeCaps = new PageSizeCaps { ScanArea = PageSize.A4 },
        DpiCaps = DpiCaps.ForRange(100, 200, 100)
    }
});
var defaults = new ScanProfile();
var colorGlass=Devices.Describe(device,new ScanCaps {
    PaperSourceCaps = new PaperSourceCaps { SupportsFlatbed=true },
    FlatbedCaps = new PerSourceCaps { BitDepthCaps=new BitDepthCaps { SupportsColor=true } }
});
foreach(var mode in new[]{BitDepth.Grayscale,BitDepth.BlackAndWhite}) {
    var glass=(defaults with {Source=PaperSource.Flatbed,Color=mode,AutoCrop=true}).Options(device,colorGlass,"A4");
    Check(glass.BitDepth==BitDepth.Color && glass.PaperSource==PaperSource.Flatbed && glass.AutoDeskew && glass.AutoCrop,"flatbed software conversion");
}
Check(defaults.Options(device,small,"A4").Dpi == 200, "desktop still supports automatic dpi");
Check(defaults.Options(device, choice, "A4").FlipDuplexedPages && !defaults.Options(device, choice, "A3").FlipDuplexedPages, "desktop flip defaults");
var custom = defaults with {
    Source = PaperSource.Feeder, Dpi = 200, Color = BitDepth.Grayscale,
    SkipBlank = true, Coverage = 25, White = 70, Quality = 89, Offset = true,
    Rotation = 90, Wia = WiaApiVersion.Wia20, Transfer = TwainTransferMode.Native,
    Brightness = 150, Contrast = -300, Deskew = false, AutoCrop = true, TwainProgress = true
};
var mapped = custom.Options(device,choice,"A4");
Check(!mapped.FlipDuplexedPages && mapped.PaperSource == PaperSource.Feeder && mapped.Dpi == 200 &&
    mapped.BitDepth == BitDepth.Grayscale && mapped.Quality == 89 && !mapped.AutoDeskew && mapped.AutoCrop &&
    mapped.Brightness == 150 && mapped.Contrast == -300 && mapped.RotateDegrees == 90 &&
    mapped.WiaOptions.OffsetWidth && mapped.WiaOptions.WiaApiVersion == WiaApiVersion.Wia20 &&
    mapped.TwainOptions.TransferMode == TwainTransferMode.Native && mapped.TwainOptions.ShowProgress &&
    mapped.ExcludeBlankPages && mapped.BlankPageWhiteThreshold == 70 && mapped.BlankPageCoverageThreshold == 25, "advanced options");
Blocked(() => defaults.Options(device,small,"A3"));
Blocked(() => (defaults with { Dpi = 600 }).Options(device,small,"A4"));
Check((defaults with { MaxQuality = true }).PageName(4) == "scan0002B.png", "lossless back");
Check(Desktop.GroupSheets([1,3,4,8], true).SequenceEqual([1,2,4]) &&
    Desktop.GroupSheets([1,3,4],false).SequenceEqual([1,3,4]), "skipping blanks must not shift sides");
Check(custom.PageName(3) == "page0003.jpg" && defaults.PageName(3) == "scan0002A.jpg", "page numbering");
Check((defaults with { Native=true }).Options(device,choice,"A4").UseNativeUI,"native WIA");
Blocked(() => (defaults with { Native=true }).Options(null,choice with { Driver="eSCL" },"A4"));
Check((defaults with { WidthMm=120,HeightMm=180 }).Options(device,choice,"自定义").PageSize!.WidthInMm == 120,
    "custom dimensions");
Check(System.Text.Json.JsonSerializer.Deserialize<ScanProfile>(System.Text.Json.JsonSerializer.Serialize(custom)) == custom,
    "settings round trip");
if (args.Length == 2 && args[0] == "--preview") {
    var thread = new Thread(() => {
        try {
        Application.EnableVisualStyles();
        Application.SetHighDpiMode(HighDpiMode.SystemAware);
        var configDir = Directory.CreateTempSubdirectory("ScannerChecks-").FullName;
        var prefs = new ScannerPreferences(configDir);
        using var form = new Desktop(prefs);
        form.ShowInTaskbar = false;
        form.Opacity = 0;
        form.Show();
        static System.Collections.Generic.IEnumerable<Control> Descendants(Control root) =>
            root.Controls.Cast<Control>().SelectMany(c => Descendants(c).Prepend(c));
        var controls = Descendants(form).ToArray();
        Check(!controls.OfType<Button>().Any(b => b.Text is "上一张" or "下一张"), "no sheet pagination in gallery");
        Check(!controls.Single(c => c.Text == "开始双面扫描").Enabled, "no device");
        Check(controls.OfType<Button>().Single(c => c.Text == "高级设置").Enabled, "settings before device");
        var licenseLink = controls.OfType<LinkLabel>().Single(c => c.AccessibleName == "开源许可");
        Check(licenseLink.Visible && licenseLink.TabStop && licenseLink.Links.Count == 1 &&
            licenseLink.LinkBehavior == LinkBehavior.HoverUnderline, "license text link");
        using var preset = new SettingsDialog(null,defaults,"A4");
        Render(preset,"preset");
        Descendants(preset).OfType<Button>().Single(c => c.Text == "应用预设").PerformClick();
        Check(preset.DialogResult == DialogResult.OK && preset.Profile.Paper == "A4", "apply without scanner");
        preset.Hide();
        var paper = controls.OfType<ComboBox>().Single(c => c.AccessibleName == "纸张");
        Check(paper.Text == "A4", "default paper");
        var width = controls.OfType<NumericUpDown>().Single(c => c.AccessibleName!.Contains("宽度"));
        var height = controls.OfType<NumericUpDown>().Single(c => c.AccessibleName!.Contains("高度"));
        paper.SelectedItem = "自定义";
        Check(width.Visible && height.Visible && width.Enabled && height.Enabled, "edit before selecting device");
        width.Value = 182;
        height.Value = 258;
        var active = choice with { Connected=true, Id="active-test", Name="模拟在线扫描仪" };
        var inactive = choice with { Connected=false, Id="test-offline", Name="未连接测试设备" };
        form.SetChoices([active,inactive],inactive.Id);
        var list = controls.OfType<ComboBox>().Single(c => c.AccessibleName == "扫描仪");
        var pin = controls.OfType<Button>().Single(c => c.AccessibleName == "默认扫描仪");
        Check(!pin.Enabled, "cannot pin without device");
        Check(list.Items.Count == 2 && list.SelectedIndex == 0, "hide stale preferred device");
        var hidden = controls.OfType<CheckBox>().Single();
        hidden.Checked = true;
        Check(list.Items.Count == 3 && list.Items[2]!.ToString()!.Contains("未确认"), "manual drivers");
        list.SelectedIndex = 2;
        Check(!pin.Enabled, "do not pin offline driver");
        hidden.Checked = false;
        paper.SelectedItem = "自定义";
        width.Value = 182;
        height.Value = 258;
        list.SelectedIndex = 1;
        Check(paper.Text=="自定义" && width.Value==182 && height.Value==258, "keep size when selecting scanner");
        Render(form,"custom");
        paper.SelectedIndex = 1;
        Check(!width.Visible && !height.Visible, "standard paper");
        Check(controls.Any(c => c.Text.Contains("背面保持原方向")), "A3 notice");
        paper.SelectedIndex = 0;
        Check(controls.Any(c => c.Text.Contains("背面旋转 180°")), "A4 notice");
        Check(controls.Single(c => c.Text == "开始双面扫描").Enabled, "device selected");
        using var preview = new Bitmap(form.Width, form.Height);
        form.DrawToBitmap(preview, new Rectangle(Point.Empty, preview.Size));
        preview.Save(args[1], System.Drawing.Imaging.ImageFormat.Png);
        pin.PerformClick();
        Check(pin.Text == "取消默认" && prefs.Pinned?.Id == active.Id, "pin before first scan");
        Check(list.SelectedItem?.ToString()?.EndsWith("（默认）") == true, "show default immediately");
        Render(form,"pinned");
        var other = active with { Id = "other-test", Name = "另一台扫描仪" };
        var longName = active with { Name = "RICOH MP C3504ex (192.0.2.100) · 长名称测试", Driver = "eSCL" };
        form.SetChoices([other,longName], active.Id);
        Render(form,"long-device");
        list.SelectedIndex = 1;
        Check(!list.Text.Contains("默认") && list.Items[2]!.ToString()!.Contains("默认"), "temporary selection keeps pin");
        pin.PerformClick();
        Check(list.Text.Contains("默认") && !list.Items[2]!.ToString()!.Contains("默认"), "move default label");
        pin.PerformClick();
        Check(!list.Items.Cast<object>().Any(item=>item.ToString()!.Contains("默认")), "remove default label");
        list.SelectedIndex = 2;
        pin.PerformClick();
        var firstPlan = defaults with { Paper = "自定义", WidthMm = 180, HeightMm = 255, Format = "png", Output = configDir };
        var secondPlan = custom with { Paper = "A3" };
        Check(prefs.Remember(active.Id,firstPlan,2) && prefs.Remember(other.Id,secondPlan,1), "successful scans");
        Check(!prefs.Remember(active.Id,defaults,0) && !prefs.Remember(active.Id,defaults,1), "ignore empty or incomplete");
        var restored = new ScannerPreferences(configDir);
        Check(restored.PreferredId == active.Id && restored.Load(active.Id) == firstPlan &&
            restored.Load(other.Id) == secondPlan, "per-device profile and independent pin");
        using var reopened = new Desktop(restored);
        reopened.SetChoices([other,active],restored.PreferredId);
        Render(reopened,"restored");
        var restoredControls = Descendants(reopened).ToArray();
        var restoredList = restoredControls.OfType<ComboBox>().Single(c => c.AccessibleName == "扫描仪");
        var restoredPaper = restoredControls.OfType<ComboBox>().Single(c => c.AccessibleName == "纸张");
        Check(restoredList.SelectedIndex == 2 && restoredPaper.Text == "自定义" &&
            restoredControls.Any(c=>c.Text.Contains("PNG")), "auto select pinned scanner after restart");
        restoredPaper.SelectedItem = "A5";
        restoredList.SelectedIndex = 1;
        Check(restoredPaper.Text == "A3" && restoredControls.Any(c=>c.Text.Contains("200 dpi")), "do not carry paper to other device");
        restoredList.SelectedIndex = 2;
        Check(restoredPaper.Text == "自定义", "discard unscanned edits");
        reopened.SetChoices([other,active with { Connected = false }], restored.PreferredId);
        Check(restoredList.SelectedIndex == 0 && restoredControls.Any(c=>c.Text.Contains("未检测到默认扫描仪")), "offline default");
        restoredControls.OfType<Button>().Single(c=>c.AccessibleName=="默认扫描仪").PerformClick();
        Check(restored.Pinned == null && restored.PreferredId == other.Id, "unpin restores last success");
        static void WaitFor(Func<bool> ready, string what) {
            var timer = System.Diagnostics.Stopwatch.StartNew();
            while (!ready() && timer.ElapsedMilliseconds < 8000) {
                Application.DoEvents();
                Thread.Sleep(12);
            }
            Check(ready(), what);
        }
        var gallery = controls.OfType<Desktop.PageGallery>().Single();
        form.BeginBatch(configDir, defaults);
        using var heading = new Font("Microsoft YaHei UI", 34, FontStyle.Bold);
        using var bodyFont = new Font("Microsoft YaHei UI", 24);
        for (int i = 1; i <= 12; i++) {
            using var page = i == 4 ? new Bitmap(1400,1000) : new Bitmap(1000,1400);
            using (var g = Graphics.FromImage(page)) {
                g.Clear(Color.White);
                g.DrawString($"ScanFerry   {(i+1)/2:D2}  ·  {(i%2 == 1 ? "正面" : "背面")}", heading, Brushes.MidnightBlue, 90, 76);
                g.DrawLine(Pens.SlateGray, 90, 176, page.Width - 90, 176);
                for (int j = 0; j < 10; j++) {
                    int y = 224 + j * (page.Height - 300) / 10;
                    g.DrawString($"{j+1,2}.    {i+j} + {i*2} = ________", bodyFont, Brushes.Black, 90, y);
                    g.DrawString((3*i+j).ToString(), bodyFont, Brushes.RoyalBlue, 340, y);
                }
            }
            string path = Path.Combine(configDir,defaults.PageName(i));
            page.Save(path,System.Drawing.Imaging.ImageFormat.Jpeg);
            form.AddPage(i,path);
        }
        WaitFor(()=>gallery.VisiblePagesReady && gallery.CachedCount >= 8, "visible thumbnails");
        Render(form,"gallery");
        Check(controls.Any(c => c.Text.Contains("共 6 张 / 12 页")), "gallery shows total sheets and pages");
        Check(gallery.VerticalScroll.Visible && gallery.CurrentSheet == 1, "scrollable gallery");
        var click = typeof(Desktop.PageGallery).GetMethod("OnMouseClick",
            System.Reflection.BindingFlags.Instance | System.Reflection.BindingFlags.NonPublic)!;
        click.Invoke(gallery,[new MouseEventArgs(MouseButtons.Left,1, gallery.ClientSize.Width * 3/8,70,0)]);
        var viewer = form.OwnedForms.Single();
        viewer.Opacity = 0;
        var canvas = Descendants(viewer).OfType<Desktop.PageCanvas>().Single();
        var actions = Descendants(viewer).OfType<Button>().ToArray();
        WaitFor(()=>canvas.ScaleFactor > 0, "original page");
        Check(gallery.CurrentLabel == "第 1 张 · 背面" && viewer.Text.Contains("2 / 12"), "clicked second thumbnail");
        Render(viewer,"enlarged");
        float fitScale = canvas.ScaleFactor;
        actions.Single(b=>b.AccessibleName=="放大").PerformClick();
        Check(canvas.ScaleFactor > fitScale, "zoom in");
        actions.Single(b=>b.Text=="原尺寸").PerformClick();
        Check(canvas.ScaleFactor == 1, "actual pixels");
        actions.Single(b=>b.Text=="适应窗口").PerformClick();
        Check(canvas.ScaleFactor == fitScale, "fit again");
        var wheel = typeof(Desktop.PageCanvas).GetMethod("OnMouseWheel",
            System.Reflection.BindingFlags.Instance | System.Reflection.BindingFlags.NonPublic)!;
        wheel.Invoke(canvas,[new MouseEventArgs(MouseButtons.None,0,400,250,120)]);
        Check(canvas.ScaleFactor > fitScale, "wheel zoom");
        actions.Single(b=>b.Text=="下一页").PerformClick();
        actions.Single(b=>b.Text=="下一页").PerformClick();
        WaitFor(()=>canvas.ScaleFactor > 0, "switch pages");
        Check(gallery.CurrentSheet == 2 && viewer.Text.Contains("4 / 12"), "selection follows viewer");
        Render(viewer,"landscape");
        actions.Single(b=>b.Text=="返回").PerformClick();
        Check(form.OwnedForms.Length == 0 && gallery.CurrentSheet == 2, "return to gallery");
        gallery.SelectPage(10);
        WaitFor(()=>gallery.CachedCount == 12,"scroll to last row");
        Check(gallery.AutoScrollPosition.Y < 0, "selected sheet scrolled into view");
        Render(form,"scrolled");
        form.BeginBatch(configDir,defaults);
        form.AddPage(4,Path.Combine(configDir,defaults.PageName(4)));
        Check(gallery.CurrentLabel == "第 2 张 · 背面" && gallery.AutoScrollPosition.Y == 0, "filtered blank sides");
        form.BeginBatch(configDir,defaults with { Source=PaperSource.Feeder });
        for (int i=1; i<=500; i++) form.AddPage(i,Path.Combine(configDir,defaults.PageName(1)));
        gallery.SelectPage(499);
        WaitFor(()=>gallery.VisiblePagesReady,"large batch");
        Check(gallery.CurrentLabel == "第 500 页" && gallery.CachedCount <= 48, "bounded preview memory");
        for (int i=1; i<=65; i+=8) {
            gallery.SelectPage(i-1);
            WaitFor(()=>gallery.VisiblePagesReady,"scroll through large batch");
            Check(gallery.CachedCount <= 48, "evict off-screen thumbnails");
        }
        gallery.SelectPage(499);
        form.BeginBatch(configDir,defaults);
        form.AddPage(1,Path.Combine(configDir,"missing.jpg"));
        WaitFor(()=>gallery.CachedCount==1,"missing file placeholder after batch change");
        form.BeginBatch(configDir,defaults);
        void Render(Form window,string name) {
            window.Opacity = 0;
            window.ShowInTaskbar = false;
            if (!window.Visible) window.Show();
            using var shot = new Bitmap(window.Width,window.Height);
            window.DrawToBitmap(shot, new Rectangle(Point.Empty,shot.Size));
            shot.Save(Path.ChangeExtension(args[1],name+".png"),System.Drawing.Imaging.ImageFormat.Png);
        }
        using var notices = new Notices(false);
        Render(notices,"license");
        Check(notices.Controls.OfType<TextBox>().Single().Text.Contains("GNU LESSER GENERAL PUBLIC LICENSE"),"offline license");
        using var settings = new SettingsDialog(choice,custom,"A4");
        Render(settings,"settings");
        var tabs = Descendants(settings).OfType<TabControl>().Single();
        Check(tabs.TabCount == 5, "advanced sections");
        tabs.SelectedIndex = 3;
        Render(settings,"driver");
        tabs.SelectedIndex = 4;
        Render(settings,"save");
        using var help = new Notices(true);
        using var export = new ImageExport(4,2,Path.GetDirectoryName(args[1])!);
        Render(export,"images");
        var batch = new System.Collections.Generic.SortedDictionary<int,string> { [1]="a",[3]="c",[4]="d" };
        Check(Desktop.SheetFiles(batch,1,true).SequenceEqual(["a"]) && Desktop.SheetFiles(batch,2,true).SequenceEqual(["c","d"]),"one sheet only");
        Check(help.Controls.OfType<TextBox>().Single().Text.Contains("高级设置"),"offline help");
        var gdi = new NAPS2.Images.Gdi.GdiImageContext();
        using var sample = gdi.Load(args[1]);
        foreach (var fmt in new[] { "jpg","png","tif" }) {
            string file = Path.ChangeExtension(args[1],"sample." + fmt);
            sample.Save(file,ImageFileFormat.Unknown,new ImageSaveOptions { Quality=85 });
            using var result = Image.FromFile(file);
            Check(result.Width == preview.Width,fmt+" output");
            var output = ImageExport.Write([args[1],Path.ChangeExtension(args[1],"settings.png")],
                Path.Combine(Path.GetDirectoryName(args[1])!, "image-export-check"),fmt,85);
            Check(Directory.GetFiles(output).Length == 2,"image count");
            using var converted = Image.FromFile(Path.Combine(output,"desktop-ui."+fmt));
            Check(converted.RawFormat.Guid == result.RawFormat.Guid && converted.Height == preview.Height, "export type "+fmt);
        }
        var paths = new[] { args[1], Path.ChangeExtension(args[1],"settings.png") };
        System.Threading.Tasks.Task.Run(async ()=>{
            using var ctx=new ScanningContext(new NAPS2.Images.Gdi.GdiImageContext());
            using(var source=new Bitmap(90,30)){
                using var g=Graphics.FromImage(source);
                g.Clear(Color.White);
                g.FillRectangle(Brushes.Black,0,0,30,30);
                g.FillRectangle(Brushes.Red,30,0,30,30);
                source.Save(Path.Combine(configDir,"source.png"),System.Drawing.Imaging.ImageFormat.Png);
            }
            await foreach(var frame in new NAPS2.ImportExport.ImageImporter(ctx).Import(Path.Combine(configDir,"source.png")))
            using(frame) foreach(var mode in new[]{BitDepth.Grayscale,BitDepth.BlackAndWhite}){
                var file=Path.Combine(configDir,mode+".png");
                Devices.SavePage(frame,file,defaults with {Color=mode},BitDepth.Color);
                using var bitmap=new Bitmap(file);
                var pixel=bitmap.GetPixel(45,15);
                Check(pixel.R==pixel.G && pixel.G==pixel.B && (pixel.R is 0 or 255)==(mode==BitDepth.BlackAndWhite)
                    && bitmap.GetPixel(15,15).R==0 && bitmap.GetPixel(75,15).R==255,"pixel conversion "+mode);
            }
        }).GetAwaiter().GetResult();
        var pdfPath = Path.ChangeExtension(args[1],"test.pdf");
        System.Threading.Tasks.Task.Run(() => Desktop.ExportPages(paths,pdfPath)).GetAwaiter().GetResult();
        Check(File.ReadAllBytes(pdfPath).Take(4).SequenceEqual("%PDF"u8.ToArray()),"PDF header");
        var imported=System.Threading.Tasks.Task.Run(()=>Desktop.ImportFiles([paths[0],pdfPath],configDir)).GetAwaiter().GetResult();
        Check(imported.Pages==3 && imported.Paths.All(f=>File.Exists(f)),"PNG + multi-page PDF import");
        var sheets=new PageBatch();
        sheets.Add(1,paths[0],true);sheets.Add(2,paths[1],true);
        var ordered=sheets.Insert(1,imported).Move(0,2);
        Check(ordered.Rows[2].Paths.SequenceEqual(paths) && ordered.Names.SequenceEqual(ordered.Names.Order()),"sheet order");
        Blocked(()=>ordered.Replace(2,false,true,[paths[0]]));
        var reduced=ordered.Delete(2,false,false).Replace(2,true,false,[paths[0]]);
        reduced.Store(prefs.BatchFile);
        Check(PageBatch.Load(prefs.BatchFile).Rows[2]==new ScanSheet(3,true,null,paths[0]),"side replacement and restore");
        Ui.Use("en");
        using var english=new Desktop(prefs);
        english.ShowInTaskbar=false;english.Opacity=0;english.Show();
        using var englishHelp=new Notices(true);
        Check(englishHelp.Controls.OfType<TextBox>().Single().Text.StartsWith("ScanFerry"),"English help");
        english.SetChoices([choice with {Name="Demo scanner", Connected=true}],choice.Id);
        english.BeginBatch(configDir,defaults);
        for(int i=1;i<=12;i++) english.AddPage(i,Path.Combine(configDir,defaults.PageName(i)));
        Descendants(english).OfType<Button>().Single(b=>b.Text=="Edit").PerformClick();
        Check(Descendants(english).Any(c=>c.Text=="Rescan" && c.Visible),"English edit mode");
        var enGallery=Descendants(english).OfType<Desktop.PageGallery>().Single();
        WaitFor(()=>enGallery.VisiblePagesReady,"English thumbnails");
        Render(english,"english");
        Ui.Use("zh");
        english.Close();
        Directory.Delete(configDir, true);
        } catch (Exception ex) { Console.Error.WriteLine(ex); Environment.ExitCode = 1; }
    });
    thread.SetApartmentState(ApartmentState.STA);
    thread.Start();
    thread.Join();
}
if (Environment.ExitCode == 0) Console.WriteLine("Scanner checks passed");
} catch (Exception ex) { Console.Error.WriteLine(ex); Environment.ExitCode = 1; }
