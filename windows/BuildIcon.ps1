# Render the shared Android vector asset at native Windows icon sizes.
$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName WindowsBase,PresentationCore
$vector = [xml](Get-Content -LiteralPath "$PSScriptRoot\..\res\drawable\logo.xml" -Raw)
$ns = 'http://schemas.android.com/apk/res/android'
$brushes = New-Object System.Windows.Media.BrushConverter
$sizes = 16,20,24,32,40,48,64,96,128,256
$chunks = @{}
foreach ($size in $sizes) {
    $visual = New-Object System.Windows.Media.DrawingVisual
    $draw = $visual.RenderOpen()
    $draw.PushTransform([Windows.Media.ScaleTransform]::new($size/48.0,$size/48.0))
    foreach ($path in $vector.vector.path) {
        $fill = $path.GetAttribute('fillColor',$ns)
        $stroke = $path.GetAttribute('strokeColor',$ns)
        $brush = $null
        $pen = $null
        if ($fill) { $brush = $brushes.ConvertFromString($fill) }
        if ($stroke) {
            $pen = [Windows.Media.Pen]::new($brushes.ConvertFromString($stroke),[double]$path.GetAttribute('strokeWidth',$ns))
            $pen.StartLineCap = $pen.EndLineCap = [Windows.Media.PenLineCap]::Round
        }
        $draw.DrawGeometry($brush,$pen,[Windows.Media.Geometry]::Parse($path.GetAttribute('pathData',$ns)))
    }
    $draw.Pop()
    $draw.Close()
    $bitmap = [Windows.Media.Imaging.RenderTargetBitmap]::new($size,$size,96,96,[Windows.Media.PixelFormats]::Pbgra32)
    $bitmap.Render($visual)
    $png = New-Object Windows.Media.Imaging.PngBitmapEncoder
    $png.Frames.Add([Windows.Media.Imaging.BitmapFrame]::Create($bitmap))
    $stream = New-Object IO.MemoryStream
    $png.Save($stream)
    $chunks[$size] = $stream.ToArray()
    $stream.Dispose()
}
$writer = [IO.BinaryWriter]::new([IO.File]::Create("$PSScriptRoot\ScanFerry.ico"))
try {
    $writer.Write([uint16]0)
    $writer.Write([uint16]1)
    $writer.Write([uint16]$sizes.Count)
    $offset = 6 + 16*$sizes.Count
    foreach ($size in $sizes) {
        $writer.Write([byte]($size % 256))
        $writer.Write([byte]($size % 256))
        $writer.Write([uint16]0)
        $writer.Write([uint16]1)
        $writer.Write([uint16]32)
        $writer.Write([int]$chunks[$size].Length)
        $writer.Write([int]$offset)
        $offset += $chunks[$size].Length
    }
    foreach ($size in $sizes) { $writer.Write([byte[]]$chunks[$size]) }
} finally { $writer.Dispose() }
