using System;
using System.IO;
using System.Linq;
using NAPS2.Images;
using NAPS2.Images.Transforms;
using NAPS2.Scan;

internal sealed record ScanProfile
{
    public PaperSource Source { get; init; } = PaperSource.Duplex;
    public int Dpi { get; init; }
    public BitDepth? Color { get; init; }
    public int Scale { get; init; } = 1;
    public HorizontalAlign Align { get; init; } = HorizontalAlign.Right;
    public int Brightness { get; init; }
    public int Contrast { get; init; }
    public bool AfterScan { get; init; }
    public int Quality { get; init; } = 75;
    public bool MaxQuality { get; init; }
    public string Format { get; init; } = "jpg";
    public bool SkipBlank { get; init; }
    public int White { get; init; } = 70;
    public int Coverage { get; init; } = 15;
    public bool Deskew { get; init; } = true;
    public bool AutoCrop { get; init; }
    public CorrectionMode Correction { get; init; }
    public int Rotation { get; init; }
    public bool? Flip { get; init; }
    public bool Stretch { get; init; }
    public bool Crop { get; init; }
    public bool Offset { get; init; }
    public WiaApiVersion Wia { get; init; }
    public TwainTransferMode Transfer { get; init; }
    public bool TwainProgress { get; init; }
    public bool Native { get; init; }
    public int WidthMm { get; init; } = 210;
    public int HeightMm { get; init; } = 297;
    public string Output { get; init; } = "";
    public string Paper { get; init; } = "A4";
    public static readonly string[] Papers = ["A4", "A3", "A5", "B4", "B5", "Letter", "Legal", "自定义"];
    public bool Duplex => !Native && Source == PaperSource.Duplex;
    public bool FlipBack(string paper) => Duplex && (Flip ?? paper == "A4");
    public string Feed => Native ? Ui.T("厂商界面","Driver UI") : Duplex ? Ui.T("双面进纸","Duplex") : Source == PaperSource.Feeder ? Ui.T("单面进纸","Simplex") : Ui.T("平板扫描","flatbed scan");
    public string Extension => MaxQuality && Format == "jpg" ? "png" : Format;

    internal void Validate()
    {
        if (Source is not (PaperSource.Duplex or PaperSource.Feeder or PaperSource.Flatbed) ||
            Dpi is not (0 or 75 or 100 or 150 or 200 or 240 or 250 or 300 or 400 or 600 or 1200) ||
            Color.HasValue && !Enum.IsDefined(Color.Value) || !Enum.IsDefined(Align) ||
            !Enum.IsDefined(Wia) || !Enum.IsDefined(Transfer) || !Enum.IsDefined(Correction) ||
            WidthMm is < 10 or > 1000 || HeightMm is < 10 or > 2000 || !Papers.Contains(Paper) ||
            Output == null || (Output.Length > 0 && !Path.IsPathFullyQualified(Output)) ||
            Scale is < 1 or > 8 || Quality is < 1 or > 100 || Format is not ("jpg" or "png" or "tif") ||
            Brightness is < -1000 or > 1000 || Contrast is < -1000 or > 1000 ||
            White is < 0 or > 100 || Coverage is < 0 or > 100 || Rotation is not (0 or 90 or 180 or 270))
            throw new IOException(Ui.T("扫描参数无效，请恢复默认设置。","Invalid parameters. Restore defaults."));
    }

    public ScanOptions Options(ScanDevice? device, DeviceChoice choice, string paper)
    {
        Validate();
        if (Native && choice.Driver is not ("WIA" or "TWAIN")) throw new IOException(Ui.T("当前驱动不提供厂商界面。","No driver dialog available."));
        var caps = choice.Caps;
        if (caps == null && choice.Issue != null) throw new IOException(choice.Issue);
        var feeder = caps?.PaperSourceCaps;
        var supported = Source switch {
            PaperSource.Duplex => feeder?.SupportsDuplex, PaperSource.Feeder => feeder?.SupportsFeeder,
            _ => feeder?.SupportsFlatbed
        };
        if (!Native && supported == false) throw new IOException(Ui.T("此驱动不支持","Unsupported source: ") + Feed + Ui.T("，请调整进纸方式。",". Change the source."));
        var src = Source switch {
            PaperSource.Duplex => caps?.DuplexCaps, PaperSource.Feeder => caps?.FeederCaps,
            _ => caps?.FlatbedCaps
        };
        if (Native) src = null;
        var page = paper == "自定义" ? new PageSize(WidthMm,HeightMm,PageSizeUnit.Millimetre)
            : PageSize.Parse(paper) ?? throw new IOException(Ui.T("纸张尺寸无效。","Invalid paper size."));
        if (src?.PageSizeCaps?.Fits(page) == false) throw new IOException(Ui.T("不支持 ","Unsupported size: ") + paper + Ui.T("，请换用较小纸张。",". Select smaller paper."));
        var values = src?.DpiCaps?.Values;
        int dpi = Dpi;
        if (dpi == 0) dpi = values is { Count: > 0 } ? values.MinBy(v => Math.Abs(v - 300)) : 300;
        if (values is { Count: > 0 } && !values.Contains(dpi)) throw new IOException(Ui.T("不支持所选分辨率，请使用自动模式。","Unsupported DPI. Try Auto."));
        var bits = src?.BitDepthCaps;
        var color = Color ?? (bits?.SupportsColor != false ? BitDepth.Color :
            bits.SupportsGrayscale ? BitDepth.Grayscale : BitDepth.BlackAndWhite);
        // Prefer native output. Only convert from a richer mode, never silently lose colour.
        if (bits != null && color == BitDepth.BlackAndWhite && !bits.SupportsBlackAndWhite && bits.SupportsGrayscale)
            color = BitDepth.Grayscale;
        if (bits is {SupportsColor:true} &&
            (color == BitDepth.Grayscale && !bits.SupportsGrayscale ||
             color == BitDepth.BlackAndWhite && !bits.SupportsBlackAndWhite))
            color = BitDepth.Color;
        if (bits != null && !(color switch {
            BitDepth.Color => bits.SupportsColor, BitDepth.Grayscale => bits.SupportsGrayscale, _ => bits.SupportsBlackAndWhite
        })) throw new IOException(Ui.T("不支持所选色彩模式，请使用自动模式。","Unsupported color mode. Try Auto."));
        return new ScanOptions {
            Device = device, Driver = device?.Driver ?? Driver.Default, PageSize = page,
            PaperSource = Native ? PaperSource.Auto : Source, UseNativeUI = Native,
            Dpi = dpi, ScaleRatio = Scale, PageAlign = Align, BitDepth = color,
            Brightness = Brightness, Contrast = Contrast, BrightnessContrastAfterScan = AfterScan,
            MaxQuality = MaxQuality, Quality = Quality, ExcludeBlankPages = SkipBlank,
            BlankPageWhiteThreshold = White, BlankPageCoverageThreshold = Coverage,
            AutoDeskew = Deskew, AutoCrop = AutoCrop, CorrectionMode = Correction, RotateDegrees = Rotation,
            FlipDuplexedPages = FlipBack(paper), CropToPageSize = Crop, StretchToPageSize = Stretch,
            WiaOptions = new WiaOptions { WiaApiVersion = Wia, OffsetWidth = Offset },
            TwainOptions = new TwainOptions { TransferMode = Transfer, ShowProgress = TwainProgress }
        };
    }

    public string PageName(int n) => Duplex
        ? $"scan{(n+1)/2:D4}{(n%2 == 1 ? 'A' : 'B')}.{Extension}"
        : $"page{n:D4}.{Extension}";
}
