using System;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using System.Security.Cryptography;
using System.Text;
using System.Threading;
using System.Threading.Tasks;
using NAPS2.Images;
using NAPS2.Images.Gdi;
using NAPS2.Images.Transforms;
using NAPS2.Scan;
using NAPS2.Scan.Exceptions;

internal sealed record DeviceChoice(string Id, string Name, string Driver, string[] Sizes,
    string? Issue, bool Verified, int Dpi, bool Color)
{
    [System.Text.Json.Serialization.JsonIgnore]
    internal ScanCaps? Caps { get; init; }
    // Duplex support and device presence are independent.
    public bool Connected { get; init; }
}

internal static class Devices
{
    static readonly Driver[] Drivers = { Driver.Escl, Driver.Wia, Driver.Twain };

    internal static string Key(ScanDevice device) =>
        device.Driver + "-" + Convert.ToHexString(SHA256.HashData(Encoding.UTF8.GetBytes(device.ID)));

    internal static DeviceChoice Describe(ScanDevice device, ScanCaps? caps, string? issue = null)
    {
        var source = caps?.DuplexCaps;
        var sizes = new List<string>();
        if (source?.PageSizeCaps?.Fits(PageSize.A4) != false) sizes.Add("A4");
        if (source?.PageSizeCaps?.Fits(PageSize.A3) != false) sizes.Add("A3");
        if (caps?.PaperSourceCaps?.SupportsDuplex == false) issue = Ui.T("此驱动不支持双面进纸","Driver does not support duplex");
        if (sizes.Count == 0) issue = Ui.T("不支持 A3 或 A4 纸张","A3 and A4 unsupported");
        var values = source?.DpiCaps?.Values;
        int dpi = values is { Count: > 0 } ? values.MinBy(v => Math.Abs(v - 300)) : 300;
        bool color = source?.BitDepthCaps?.SupportsColor != false;
        if (!color && source?.BitDepthCaps?.SupportsGrayscale == false) issue = Ui.T("设备不支持彩色或灰度扫描","Color and grayscale unsupported");
        return new(Key(device), device.Name, device.Driver == Driver.Escl ? "eSCL" :
            device.Driver.ToString().ToUpperInvariant(), sizes.ToArray(), issue,
            caps?.PaperSourceCaps?.SupportsDuplex == true, dpi, color) {
                Caps = caps, Connected = device.Driver == Driver.Escl && caps != null
            };
    }

    internal static string Error(Exception ex) => ex switch
    {
        DeviceFeederEmptyException => Ui.T("进纸器缺纸，请放好纸张再扫描","Feeder empty. Load paper."),
        DeviceOfflineException or DeviceNotFoundException => Ui.T("扫描仪离线，请检查电源和连接后重新检测","Scanner offline. Check power and connections."),
        DeviceCommunicationException => Ui.T("无法连接扫描仪，请检查网络或数据线","Cannot connect to scanner. Check network or cable."),
        DevicePaperJamException => Ui.T("扫描仪卡纸，请清理后检查已扫页序再重试","Clear the paper jam and check page order."),
        DeviceBusyException => Ui.T("扫描仪正被占用，请稍后重试","Scanner busy. Try again later."),
        DeviceCoverOpenException => Ui.T("请合上扫描仪盖板","Close the scanner cover."),
        DeviceWarmingUpException => Ui.T("扫描仪正在预热，请稍后重试","Scanner warming up."),
        NoDuplexSupportException or NoFeederSupportException => Ui.T("此设备或驱动不支持双面自动进纸","Duplex feed unavailable."),
        DriverNotSupportedException => Ui.T("此扫描驱动不受支持，请安装厂商驱动","Install the vendor driver."),
        OperationCanceledException or TimeoutException => Ui.T("扫描已取消或设备响应超时，请重新检测","Scan cancelled or timed out. Check the device."),
        IOException => ex.Message,
        _ => Ui.T("扫描失败，请检查设备、驱动及纸张尺寸，或切换扫描设备后重试","Check scanner, driver and paper size.")
    };

    static ScanningContext Open(Driver driver)
    {
        var context = new ScanningContext(new GdiImageContext());
        if (driver == Driver.Twain) context.SetUpWin32Worker();
        return context;
    }

    static async Task<DeviceChoice> Inspect(ScanController controller, ScanDevice device, CancellationToken token, ScanProfile? profile = null)
    {
        using var timeout = CancellationTokenSource.CreateLinkedTokenSource(token);
        timeout.CancelAfter(TimeSpan.FromSeconds(4));
        try {
            var query = new ScanOptions { Driver = device.Driver, Device = device };
            if (profile != null) query.WiaOptions.WiaApiVersion = profile.Wia;
            return Describe(device, await controller.GetCaps(query, timeout.Token));
        }
        catch (Exception ex) when (ex is DeviceOfflineException or DeviceBusyException or DeviceCommunicationException)
        {
            return Describe(device, null, Error(ex));
        }
        catch (Exception) when (!token.IsCancellationRequested)
        {
            // Some drivers allow scanning but do not expose a capabilities query.
            return Describe(device, null);
        }
    }

    static async Task Discover(Driver driver, Action<DeviceChoice> found, CancellationToken token)
    {
        using var context = Open(driver);
        var controller = new ScanController(context);
        await foreach (var device in controller.GetDevices(driver, token))
            // Some vendor drivers open a modal dialog even for GetCaps. Only inspect
            // the chosen local device at scan time, never every installed driver.
            found(driver == Driver.Escl ? await Inspect(controller, device, token) : Describe(device, null));
    }

    internal static IEnumerable<Driver> DiscoveryDrivers(bool includeLocal, string? preferredId = null) =>
        Drivers.Where(d => includeLocal || d == Driver.Escl || preferredId?.StartsWith(d + "-", StringComparison.Ordinal) == true);

    public static async Task<DeviceChoice[]> List(CancellationToken token, bool includeLocal = false, string? preferredId = null)
    {
        var choices = new System.Collections.Concurrent.ConcurrentDictionary<string, DeviceChoice>();
        using var timeout = CancellationTokenSource.CreateLinkedTokenSource(token);
        // Allow for cold driver startup and multiple network devices on the first lookup.
        timeout.CancelAfter(TimeSpan.FromSeconds(12));
        var drivers = DiscoveryDrivers(includeLocal, preferredId).ToArray();
        var jobs = drivers.Select(driver => Task.Run(async () =>
        {
            try { await Discover(driver, d => choices.TryAdd(d.Id, d), timeout.Token); }
            catch (Exception) { /* Other providers remain available if a driver fails. */ }
        })).ToArray();
        await Task.WhenAny(Task.WhenAll(jobs), Task.Delay(12500, token));
        token.ThrowIfCancellationRequested();
        var usb = drivers.Any(d => d != Driver.Escl) ? UsbDevices.Present() : new List<string>();
        return choices.Values.Select(d => d.Driver == "eSCL" ? d :
                d with { Connected = UsbDevices.Matches(d.Name,usb) })
            .OrderByDescending(x => x.Connected).ThenBy(x => x.Issue != null).ThenByDescending(x => x.Verified)
            .ThenBy(x => x.Driver == "eSCL" ? 0 : 1).ThenBy(x => x.Name).ToArray();
    }

    internal static void SavePage(ProcessedImage image, string name, ScanProfile profile, BitDepth input)
    {
        using var converted = profile.Native || profile.Color == input ? null : profile.Color switch {
            BitDepth.BlackAndWhite => image.WithTransform(new BlackWhiteTransform()),
            BitDepth.Grayscale => image.WithTransform(new GrayscaleTransform()),
            _ => null
        };
        (converted ?? image).Save(name, ImageFileFormat.Unknown, new ImageSaveOptions { Quality = profile.Quality });
    }

    public static async Task Scan(string key, ScanProfile profile, Func<DeviceChoice, bool> confirm,
        Func<int, string> path, Action<int> report, CancellationToken token,
        IntPtr parent = default)
    {
        var driver = Drivers.SingleOrDefault(d => key.StartsWith(d + "-", StringComparison.Ordinal));
        if (driver == Driver.Default) throw new IOException(Ui.T("请重新选择扫描设备","Select a scanner again."));
        using var context = Open(driver);
        var controller = new ScanController(context);
        ScanDevice? selected = null;
        using (var search = CancellationTokenSource.CreateLinkedTokenSource(token))
        {
            search.CancelAfter(TimeSpan.FromSeconds(15));
            var query = new ScanOptions { Driver = driver };
            query.WiaOptions.WiaApiVersion = profile.Wia;
            await foreach (var candidate in controller.GetDevices(query, search.Token))
                if (Key(candidate) == key) { selected = candidate; break; }
        }
        if (selected == null) throw new IOException(Ui.T("找不到选定的扫描仪，请检查连接后重新检测","Scanner not found. Check connection."));
        var info = profile.Native ? Describe(selected,null) : await Inspect(controller, selected, token, profile);
        var options = profile.Options(selected, info, profile.Paper);
        options.DialogParent = parent;
        token.ThrowIfCancellationRequested();
        if (!confirm(info)) throw new IOException(Ui.T("已取消扫描","Scan cancelled"));
        token.ThrowIfCancellationRequested();
        report(0);
        int count = 0;
        int lastPage = 0;
        long bytes = 0;
        await foreach (var image in controller.Scan(options, token))
        {
            using (image)
            {
                // Preserve physical sheet numbers when the SDK filters a blank side.
                var number = options.ExcludeBlankPages ? image.PostProcessingData.PageNumber : count + 1;
                if (number <= lastPage) throw new IOException(Ui.T("设备未返回原始页序，请关闭排除空白页后重试。","Missing page numbers. Disable blank removal."));
                lastPage = number;
                var name = path(number);
                SavePage(image,name,profile,options.BitDepth);
                count++;
                bytes += new FileInfo(name).Length;
                if (count > 500 || bytes > 500L * 1024 * 1024)
                    throw new IOException(Ui.T("超过 500 页或 500 MB，扫描中止，请检查已扫图片并分批上传","500 pages or 500 MB exceeded. Check pages and split the batch."));
                report(count);
            }
        }
    }
}
