using System;
using System.IO;
using System.Threading;
using System.Windows.Forms;

internal static class Scanner
{
    internal static readonly string Root = Path.Combine(Environment.GetFolderPath(
        Environment.SpecialFolder.LocalApplicationData), "ScanFerry");
    internal static string NewFolder(string output = "")
    {
        var path = Path.Combine(output.Length == 0 ? Path.Combine(Root, "scans") : output, DateTime.Now.ToString("yyyyMMdd-HHmmss") + "-" +
            Guid.NewGuid().ToString("N").Substring(0, 8));
        return Directory.CreateDirectory(path).FullName;
    }

    internal static Mutex AcquireScanner()
    {
        var mutex = new Mutex(false, @"Local\ScanFerry");
        try { if (mutex.WaitOne(0)) return mutex; }
        catch (AbandonedMutexException) { return mutex; }
        mutex.Dispose();
        throw new IOException(Ui.T("另一窗口正在扫描，请稍后重试","Scanner in use. Try later."));
    }

    [STAThread]
    static void Main()
    {
        ApplicationConfiguration.Initialize();
        var preferences = new ScannerPreferences(Root);
        do {
            Ui.Use(preferences.Language);
            using var desktop = new Desktop(preferences);
            desktop.Shown += async (_,_) => await desktop.Discover();
            Application.Run(desktop);
            if (!desktop.ReloadLanguage) break;
        } while (true);
    }
}
