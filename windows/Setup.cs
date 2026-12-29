// This bootstrapper runs on the .NET Framework included with Windows.
// The application payload includes its own .NET runtime.
using System;
using System.Drawing;
using System.Diagnostics;
using System.Globalization;
using System.IO;
using System.IO.Compression;
using System.Reflection;
using System.Windows.Forms;

[assembly: AssemblyTitle("ScanFerry Setup")]
[assembly: AssemblyProduct("ScanFerry")]
[assembly: AssemblyCompany("yuxioyr")]
[assembly: AssemblyVersion("1.3.0.0")]

internal static class Setup
{
    static string T(string zh, string en)
    {
        return CultureInfo.CurrentUICulture.TwoLetterISOLanguageName == "zh" ? zh : en;
    }

    static void CreateLink(string target, Environment.SpecialFolder special)
    {
        var folder = Environment.GetFolderPath(special);
        if (String.IsNullOrEmpty(folder) || !Directory.Exists(folder)) return;
        var path = Path.Combine(folder, "ScanFerry.lnk");
        dynamic shell = Activator.CreateInstance(Type.GetTypeFromProgID("WScript.Shell", true));
        dynamic link = shell.CreateShortcut(path);
        if (File.Exists(path) && !String.Equals(Path.GetFileName((string)link.TargetPath),
                "ScanFerry.exe", StringComparison.OrdinalIgnoreCase)) return;
        link.TargetPath = target;
        link.WorkingDirectory = Path.GetDirectoryName(target);
        link.IconLocation = target + ",0";
        link.Description = T("纸渡扫描 · ScanFerry", "ScanFerry");
        link.Save();
    }

    static string Extract(string parent)
    {
        var version = Assembly.GetExecutingAssembly().GetName().Version.ToString(3);
        string dir = Path.Combine(parent, "ScanFerry-" + version);
        if (Directory.Exists(dir))
            throw new IOException(T("此版本的目录已存在，请选择其他位置或打开已有程序。", "This version already exists. Choose another location or open the existing app.") + "\n" + dir);
        Directory.CreateDirectory(parent);
        string staging = Path.Combine(parent, ".ScanFerry-" + Guid.NewGuid().ToString("N"));
        using (var input = Assembly.GetExecutingAssembly().GetManifestResourceStream("engine.zip"))
        using (var zip = new ZipArchive(input, ZipArchiveMode.Read))
            zip.ExtractToDirectory(staging);
        foreach (var file in new[] {"ScanFerry.exe", "ScanFerry.dll", "NAPS2.Sdk.dll", "NAPS2.Worker.exe"})
            if (!File.Exists(Path.Combine(staging,file))) throw new InvalidDataException(file);
        Directory.Move(staging,dir);
        return Path.Combine(dir,"ScanFerry.exe");
    }

    [STAThread]
    static int Main()
    {
        Application.EnableVisualStyles();
        Application.SetCompatibleTextRenderingDefault(false);
        if (!Environment.Is64BitOperatingSystem) return 1;
        var version = Assembly.GetExecutingAssembly().GetName().Version.ToString(3);
        using (var form = new Form {
            Text = T("安装纸渡扫描", "Install ScanFerry"),
            Icon = Icon.ExtractAssociatedIcon(Application.ExecutablePath),
            StartPosition = FormStartPosition.CenterScreen, BackColor=Color.White,
            FormBorderStyle=FormBorderStyle.FixedDialog, MinimizeBox=false, MaximizeBox=false,
            Font = new Font("Microsoft YaHei UI",10), ClientSize = new Size(570,310)
        }) {
            var accent = Color.FromArgb(0,107,101);
            var title = new Label {Text=T("纸渡扫描 · ScanFerry","ScanFerry")+"  "+version,
                Bounds=new Rectangle(26,19,520,42), ForeColor=accent, Font=new Font(form.Font.FontFamily,17,FontStyle.Bold)};
            var info = new Label {Text=T("选择安装位置。程序会在此目录中新建版本文件夹。","Choose a location. Setup will create a version folder inside it."),
                Bounds=new Rectangle(28,72,520,34)};
            var location = new TextBox {Bounds=new Rectangle(28,111,410,32), ReadOnly=true,
                Text=Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),"Programs","ScanFerry")};
            var browse = new Button {Text=T("浏览…","Browse…"),Bounds=new Rectangle(446,108,96,34)};
            browse.Click += delegate {
                using (var picker = new FolderBrowserDialog()) {
                    if (picker.ShowDialog(form)==DialogResult.OK) location.Text=picker.SelectedPath;
                }
            };
            var shortcut = new CheckBox {Text=T("创建桌面快捷方式","Create a desktop shortcut"), Checked=true,
                Bounds=new Rectangle(28,161,510,27)};
            var launch = new CheckBox {Text=T("安装后打开纸渡扫描","Open ScanFerry after installation"), Checked=true,
                Bounds=new Rectangle(28,194,510,27)};
            var cancel = new Button {Text=T("取消","Cancel"),DialogResult=DialogResult.Cancel,Bounds=new Rectangle(292,243,112,42)};
            var install = new Button {Text=T("安装","Install"),BackColor=accent,ForeColor=Color.White,
                FlatStyle=FlatStyle.Flat,Bounds=new Rectangle(412,243,130,42)};
            form.AcceptButton=install;
            form.CancelButton=cancel;
            form.Controls.AddRange(new Control[]{title,info,location,browse,shortcut,launch,cancel,install});
            install.Click+=delegate {
                form.Enabled=false;
                form.UseWaitCursor=true;
                install.Text=T("安装中…","Installing…");
                form.Refresh();
                try {
                    var exe=Extract(location.Text);
                    try {
                        CreateLink(exe,Environment.SpecialFolder.Programs);
                        if (shortcut.Checked) CreateLink(exe,Environment.SpecialFolder.DesktopDirectory);
                        if (launch.Checked) Process.Start(new ProcessStartInfo(exe) {
                            UseShellExecute=false, WorkingDirectory=Path.GetDirectoryName(exe)});
                    } catch(Exception e) {
                        MessageBox.Show(form,T("已安装，请手动打开程序。","Installed. Open the app manually.")+"\n"+exe+"\n"+e.Message);
                    }
                    form.DialogResult=DialogResult.OK;
                } catch(Exception e) {
                    MessageBox.Show(form, e.Message, form.Text, MessageBoxButtons.OK, MessageBoxIcon.Error);
                } finally {form.Enabled=true;form.UseWaitCursor=false;install.Text=T("安装","Install");}
            };
            return form.ShowDialog()==DialogResult.OK ? 0 : 1;
        }
    }
}
