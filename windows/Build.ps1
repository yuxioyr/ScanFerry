# Run on Windows x64 with .NET 10 SDK. Requires no installed scanner or NAPS2 desktop app.
$ErrorActionPreference = 'Stop'
Set-Location $PSScriptRoot
$buildRoot = Join-Path $PSScriptRoot 'build'
$build = Join-Path $buildRoot ([guid]::NewGuid().ToString('N'))
$payload = Join-Path $build 'payload'
$archive = Join-Path $build 'engine.zip'
$dist = Join-Path $PSScriptRoot '..\output'
New-Item -ItemType Directory -Path $dist -Force | Out-Null
$version = ([xml](Get-Content -Raw -Encoding UTF8 ScanFerry.csproj)).Project.PropertyGroup.Version
$out = Join-Path $dist "ScanFerry-$version-win-x64-setup.exe"
if ($env:SCANNER_NO_RESTORE -ne '1') {
    dotnet restore ScanFerry.csproj --locked-mode
    if ($LASTEXITCODE) { throw 'Restore failed' }
}
New-Item -Path $build -ItemType Directory -ErrorAction Stop | Out-Null
try {
dotnet publish ScanFerry.csproj --no-restore -c Release --output $payload -p:DebugType=None
if ($LASTEXITCODE) { throw 'Publish failed' }
foreach ($f in 'ScanFerry.exe','NAPS2.Worker.exe','NAPS2.Sdk.dll','coreclr.dll','Microsoft.Windows.SDK.NET.dll','WinRT.Runtime.dll') {
    if (!(Test-Path -LiteralPath (Join-Path $payload $f))) { throw "Missing $f" }
}
Copy-Item -LiteralPath 'README.txt','HelpEnglish.txt' -Destination $payload
$assets = Get-Content 'obj\project.assets.json' -Raw | ConvertFrom-Json
$packages = $assets.packageFolders.PSObject.Properties.Name | Select-Object -First 1
$licenses = New-Item -Path (Join-Path $payload 'licenses') -ItemType Directory
Copy-Item -LiteralPath '..\LICENSE' -Destination (Join-Path $licenses 'ScanFerry-MIT-LICENSE')
$deps = @($assets.libraries.PSObject.Properties)
foreach ($runtime in ($assets.project.frameworks.PSObject.Properties | Select-Object -First 1).Value.downloadDependencies) {
    $path = $runtime.name + '/' + ($runtime.version.TrimStart('[').Split(',')[0])
    $deps += @{ Name = $path; Value = @{ path = $path } }
}
foreach ($dep in $deps) {
    if (!$dep.Value.path) { continue }
    $folder = Join-Path $packages $dep.Value.path
    Get-ChildItem -LiteralPath $folder -File | Where-Object { $_.Name -match '^(LICEN[CS]E|COPYING|THIRD.PARTY|NOTICE)' } | ForEach-Object {
        Copy-Item -LiteralPath $_.FullName -Destination (Join-Path $licenses (($dep.Name -replace '/', '-') + '-' + $_.Name))
    }
}
Copy-Item -LiteralPath 'packages.lock.json' -Destination $licenses
Add-Type -AssemblyName System.IO.Compression.FileSystem, System.IO.Compression
# Bundle matching source and build scripts, excluding the SDK test image corpus.
$revision = 'c6c762214293097c522fc1b7656f106fbb66a7f2'
$source = Join-Path $packages "naps2-$revision.zip"
if (!(Test-Path -LiteralPath $source)) {
    Invoke-WebRequest -UseBasicParsing -Uri "https://codeload.github.com/cyanfish/naps2/zip/$revision" -OutFile $source
}
if ((Get-FileHash -LiteralPath $source).Hash -ne '08ABB06B53D0C3A3A8A3E7EFF339BEB0535BA2D3982FF11009AE4432C1245AB9') {
    throw 'Unexpected SDK source archive. Check the revision and checksum.'
}
$bundle = Join-Path $licenses 'NAPS2-SDK-1.6.1-source.zip'
Copy-Item -LiteralPath $source -Destination $bundle
$zip = [IO.Compression.ZipFile]::Open($bundle, [IO.Compression.ZipArchiveMode]::Update)
try {
    @($zip.Entries | Where-Object { $_.FullName -like "*/NAPS2.Sdk.Tests/Resources/*" }) | ForEach-Object { $_.Delete() }
} finally { $zip.Dispose() }
[IO.Compression.ZipFile]::CreateFromDirectory($payload, $archive, [IO.Compression.CompressionLevel]::Optimal, $false)
$csc = Join-Path $env:WINDIR 'Microsoft.NET\Framework64\v4.0.30319\csc.exe'
& $csc /nologo /codepage:65001 /target:winexe /platform:x64 /optimize+ /win32icon:ScanFerry.ico /r:Microsoft.CSharp.dll /r:System.Drawing.dll /r:System.IO.Compression.dll /r:System.IO.Compression.FileSystem.dll /r:System.Windows.Forms.dll "/resource:$archive,engine.zip" "/out:$out" Setup.cs
if ($LASTEXITCODE) { throw 'Installer build failed' }
$portable = Join-Path $dist "ScanFerry-$version-win-x64-portable.zip"
Copy-Item -LiteralPath $archive -Destination $portable -Force
Get-FileHash -LiteralPath $out,$portable | ForEach-Object {
    ($_.Hash.ToLowerInvariant() + '  ' + [IO.Path]::GetFileName($_.Path)) | Set-Content -LiteralPath ($_.Path + '.sha256') -Encoding Ascii
    Get-Item -LiteralPath $_.Path | Select-Object FullName,Length
}
} finally {
    # Remove only the staging directory created by this invocation.
    $stage = Get-Item -LiteralPath $build -ErrorAction SilentlyContinue
    if ($stage -and $stage.Parent.FullName -eq $buildRoot -and $stage.Name -match '^[a-f0-9]{32}$' -and
        !($stage.Attributes -band [IO.FileAttributes]::ReparsePoint) -and
        !($stage.Parent.Attributes -band [IO.FileAttributes]::ReparsePoint)) {
        Remove-Item -LiteralPath $stage.FullName -Recurse -Force
    }
}
