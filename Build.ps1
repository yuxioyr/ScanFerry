param(
    [string]$Sdk = $env:ANDROID_HOME,
    [string]$KeyStore,
    [string]$Alias = "scanferry"
)
$ErrorActionPreference = 'Stop'
$root = $PSScriptRoot
if (!$Sdk) { $Sdk = Join-Path $root ".local\android-sdk" }
if (!$KeyStore) { $KeyStore = Join-Path $root ".local\android-sdk\scanferry-local.p12" }
$tools = Join-Path $Sdk "build-tools\36.0.0"
if (!(Test-Path $tools)) { $tools = Join-Path $Sdk "android-16" }
$platform = Join-Path $Sdk "platforms\android-36\android.jar"
if (!(Test-Path $platform)) { $platform = Join-Path $Sdk "android-36\android.jar" }
if (!(Test-Path $platform) -or !(Test-Path "$tools\aapt2.exe")) { throw "Set -Sdk to SDK with platform 36 and build-tools 36.0.0" }
function Invoke-BuildTool([string]$program, [string[]]$options) {
    & $program @options
    if ($LASTEXITCODE) { throw "$program failed ($LASTEXITCODE)" }
}
$out = Join-Path $root "output\ScanFerry-1.3.0.apk"
$build = Join-Path $PSScriptRoot "build\$([guid]::NewGuid().ToString('N'))"
New-Item -ItemType Directory -Force -Path "$build\classes","$build\gen","$build\dex",(Split-Path $out) | Out-Null
$aapt = Join-Path $tools "aapt2.exe"
Invoke-BuildTool $aapt @("compile","--dir","$PSScriptRoot\res","-o","$build\res.zip")
Invoke-BuildTool $aapt @("link","-o","$build\raw.apk","-I",$platform,"--manifest","$PSScriptRoot\AndroidManifest.xml","--java","$build\gen","$build\res.zip")
$sources = Get-ChildItem "$PSScriptRoot\src","$build\gen" -Recurse -Filter "*.java"
Invoke-BuildTool javac (@("-J-Dfile.encoding=UTF-8","-Xlint:-options","--release","8","-encoding","UTF-8","-classpath",$platform,"-d","$build\classes") + $sources.FullName)
Invoke-BuildTool jar @("cf","$build\classes.jar","-C","$build\classes",".")
Invoke-BuildTool java @("-cp","$tools\lib\d8.jar","com.android.tools.r8.D8","--min-api","26","--release","--lib",$platform,"--output","$build\dex","$build\classes.jar")
Invoke-BuildTool jar @("u0f","$build\raw.apk","-C","$build\dex","classes.dex")
Invoke-BuildTool "$tools\zipalign.exe" @("-f","4","$build\raw.apk","$build\aligned.apk")
# Never store signing material in the APK or repository. Local builds reuse a private test key.
$localKey = $KeyStore -eq (Join-Path $root ".local\android-sdk\scanferry-local.p12")
$passfile = "$KeyStore.password"
if ($localKey -and !$env:SCANFERRY_SIGN_PASS) {
    New-Item -ItemType Directory -Force (Split-Path $KeyStore) | Out-Null
    if (!(Test-Path $KeyStore) -and !(Test-Path $passfile)) {
        $random = New-Object byte[] 32
        $rng = [Security.Cryptography.RandomNumberGenerator]::Create()
        $rng.GetBytes($random)
        $rng.Dispose()
        [IO.File]::WriteAllText($passfile,[Convert]::ToBase64String($random))
    }
    $env:SCANFERRY_SIGN_PASS = [IO.File]::ReadAllText($passfile)
}
try {
    if (!$env:SCANFERRY_SIGN_PASS) { throw 'Supply SCANFERRY_SIGN_PASS for signing' }
    if ($localKey -and !(Test-Path $KeyStore)) {
        Invoke-BuildTool keytool @("-genkeypair","-keystore",$KeyStore,"-storetype","PKCS12","-alias",$Alias,"-keyalg","RSA","-keysize","3072","-validity","10000","-storepass:env","SCANFERRY_SIGN_PASS","-dname","CN=ScanFerry ScanPrint Local")
    }
    Invoke-BuildTool java @("-jar","$tools\lib\apksigner.jar","sign","--ks",$KeyStore,"--ks-key-alias",$Alias,"--ks-pass","env:SCANFERRY_SIGN_PASS","--v4-signing-enabled","false","--out","$build\signed.apk","$build\aligned.apk")
} finally { if ($localKey) { Remove-Item Env:SCANFERRY_SIGN_PASS -ErrorAction SilentlyContinue } }
Invoke-BuildTool java @("-jar","$tools\lib\apksigner.jar","verify","--verbose","$build\signed.apk")
Invoke-BuildTool "$tools\zipalign.exe" @("-c","4","$build\signed.apk")
Copy-Item -LiteralPath "$build\signed.apk" -Destination $out -Force
Get-FileHash $out -Algorithm SHA256 | Format-List
