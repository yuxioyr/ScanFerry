using System;
using System.Drawing;
using System.IO;
using System.Linq;
using System.Windows.Forms;

internal sealed class Notices : Form
{
    internal Notices(bool help, string? baseDir = null)
    {
        Text = help ? Ui.T("纸渡扫描 · ScanFerry · 使用说明","ScanFerry · Help") : Ui.T("纸渡扫描 · ScanFerry · 开源许可","ScanFerry · Licenses");
        StartPosition = FormStartPosition.CenterParent;
        Font = new Font("Microsoft YaHei UI", 10);
        ClientSize = new Size(770, 560);
        MinimumSize = new Size(540, 360);
        BackColor = Color.White;
        Padding = new Padding(16);
        var dir = Path.Combine(baseDir ?? AppContext.BaseDirectory, "licenses");
        var content = new TextBox { ReadOnly = true, Multiline = true, ScrollBars = ScrollBars.Vertical,
            Dock = DockStyle.Fill, BackColor = Color.White, MaxLength = 0, BorderStyle = BorderStyle.FixedSingle };
        var picker = new ComboBox { DropDownStyle = ComboBoxStyle.DropDownList, Dock = DockStyle.Top, AccessibleName = Ui.T("开源组件","Components") };
        var bar = new FlowLayoutPanel { Dock = DockStyle.Bottom, Height = 45, FlowDirection = FlowDirection.RightToLeft, Padding = new Padding(0,6,0,0) };
        var close = new Button { Text = Ui.T("关闭","Close"), Width = 90, Height = 32, DialogResult = DialogResult.Cancel };
        bar.Controls.Add(close);
        CancelButton = close;
        Controls.Add(content);
        Controls.Add(bar);
        string resource = help ? Ui.T("Scanner.Help","Scanner.EnglishHelp") : "NAPS2.LICENSE";
        using var reader = new StreamReader(typeof(Notices).Assembly.GetManifestResourceStream(resource)!);
        var embedded = reader.ReadToEnd().ReplaceLineEndings();
        content.Text = embedded;
        if (help) return;
        Controls.Add(picker);
        picker.Items.Add(Ui.T("NAPS2 SDK 1.6.1   ·   LGPL 2.1 或后续版本","NAPS2 SDK 1.6.1 · LGPL 2.1 or later"));
        try {
            if (Directory.Exists(dir)) {
                foreach (var path in Directory.GetFiles(dir).OrderBy(Path.GetFileName)) {
                    var name = Path.GetFileName(path);
                    if (!name.EndsWith(".zip", StringComparison.OrdinalIgnoreCase) && name != "NAPS2.Sdk-1.6.1-LICENSE")
                        picker.Items.Add(name);
                }
            }
        } catch (Exception e) when (e is IOException or UnauthorizedAccessException) { /* Embedded license stays available. */ }
        picker.SelectedIndexChanged += (_, _) => {
            try {
                content.Text = picker.SelectedIndex == 0 ? embedded :
                    File.ReadAllText(Path.Combine(dir, (string)picker.SelectedItem!)).ReplaceLineEndings();
                content.Select(0,0);
                content.ScrollToCaret();
            } catch (Exception e) { content.Text = Ui.T("无法读取此文件。","Cannot read this file.") + e.Message; }
        };
        picker.SelectedIndex = 0;
        var source = Path.Combine(dir, "NAPS2-SDK-1.6.1-source.zip");
        var save = new Button { Text = Ui.T("另存 SDK 源码","Save SDK source"), Width = 150, Height = 32, Enabled = File.Exists(source) };
        save.Click += (_, _) => {
            using var dialog = new SaveFileDialog { FileName = Path.GetFileName(source), Filter = Ui.T("ZIP 文件|*.zip","ZIP file|*.zip") };
            if (dialog.ShowDialog(this) != DialogResult.OK) return;
            try { File.Copy(source, dialog.FileName, true); }
            catch (Exception e) { MessageBox.Show(this, e.Message, Ui.T("无法保存","Cannot save")); }
        };
        bar.Controls.Add(save);
    }
}
