# ScanFerry

[简体中文](README.md) · [Releases](https://github.com/yuxioyr/ScanFerry/releases) · [Report a device issue](https://github.com/yuxioyr/ScanFerry/issues)

Scan from a flatbed or a duplex feeder, inspect both sides, replace a crooked page and save the batch as one PDF. ScanFerry runs on Windows and Android. You can also import documents, rearrange them and print without connecting a scanner. No account is required.

| Platform | Download | Scanner connections |
| --- | --- | --- |
| Windows 10 version 1809 or later, x64 | [Installer](https://github.com/yuxioyr/ScanFerry/releases/download/windows-v1.3.0/ScanFerry-1.3.0-win-x64-setup.exe) · [Portable ZIP](https://github.com/yuxioyr/ScanFerry/releases/download/windows-v1.3.0/ScanFerry-1.3.0-win-x64-portable.zip) | Network eSCL / AirScan, WIA and TWAIN |
| Android 8.0 or later | [APK](https://github.com/yuxioyr/ScanFerry/releases/download/v1.3.0/ScanFerry-1.3.0.apk) | Network eSCL / AirScan |

![ScanFerry for Windows in Edit mode with sample documents](windows/screenshots/en.png)

## Windows

1. Run the installer and choose a destination, or extract the entire portable ZIP and open `ScanFerry.exe`. Both packages include the .NET runtime and NAPS2 SDK. The installer is unsigned. Compare the output of `Get-FileHash` with the SHA-256 file on the [Windows release page](https://github.com/yuxioyr/ScanFerry/releases/tag/windows-v1.3.0).
2. Select **Network** to discover an eSCL scanner on your local network. For USB or manufacturer drivers, install the appropriate WIA or TWAIN driver and select **USB & local**. Select **Set default** to remember a preferred device.
3. Open **Settings** to choose the paper source, size, resolution and image processing options. ScanFerry remembers settings for each device after a successful scan.
4. Select **Images** to export JPEG, PNG or TIFF, **Save PDF** to combine the batch or **Print** to choose a Windows printer and page range.

The portable and installed builds both use `%LOCALAPPDATA%\ScanFerry` for preferences and the batch index. The default scan folder is `%LOCALAPPDATA%\ScanFerry\scans`. Clearing a batch keeps the original files. To remove the program, close it, remove its version folder and delete the shortcuts. Back up scans before removing any local app data.

## Android

1. Install the APK on your phone or tablet. For upgrades, use an APK signed with the same key and install it over the existing app. Uninstalling removes private app data.
2. Connect to the scanner's network. Select a discovered device or enter its local IPv4 address, optionally followed by the port. Discovery uses mDNS. The Android app expects HTTP eSCL at `/eSCL` with JPEG output. USB, HTTPS-only and login-protected devices are unsupported on Android.
3. Keep the app in the foreground during scanning. Tap a thumbnail to zoom, then pinch or pan to inspect the image. Save a JPEG, export several JPEGs to a new folder or save a PDF. Print through Android's system print service. The printer and scanner can be different devices.
4. Export important documents before clearing the batch or uninstalling the app. On Android, clearing the batch removes the app's copies.

## Scan and organize a batch

- **Choose a source.** Place one original face down on the glass or load the feeder. Test one marked sheet before scanning a stack. Duplex A4 backs rotate 180° by default. A3 backs keep their orientation. Adjust the back rotation to suit your device.
- **Adjust the image.** Choose color, grayscale or black and white. Try deskew for tilted text and automatic cropping to trim blank margins. Leave cropping off when corner marks matter. Grayscale preserves faint writing better than black and white.
- **Edit.** Enter Edit mode to rotate or delete one side or the whole sheet. Drag to reorder sheets with their backs attached. On Android, press and hold before dragging. Use Go to or Move to work by sheet number.
- **Rescan.** Select the affected sheet, load just that sheet and choose Rescan. Review the result before replacing the original. To fill a gap, insert a sheet before or after the selection. A flatbed replacement changes only the selected side.
- **Import.** Images and multipage PDFs are appended to the batch. PDF pages become images and lose searchable text. Keep each batch within 500 pages and 500 MB.
- **Check the printer.** Enter the local IP address in Printer status, or use the scanner address for a multifunction device. The default IPP endpoint is port 631 at `/ipp/print`. The app shows job counts, warnings and ink or toner levels when reported. A missing level means unknown.

Use the language control to switch between English, Simplified Chinese and the system default. System dialogs and device messages may use a different language.

## Privacy and compatibility

Use a trusted local network. Network scanning and printer status queries may travel over unencrypted HTTP. ScanFerry keeps documents locally until you choose an export destination or print service. Do not include scans, device serial numbers or private addresses in public issue reports. Please include your device model, OS version, connection type, settings and any error message.

The Windows screenshots show synthetic pages. Automated checks cover page ordering, image conversion, PDF import and export, and both interface languages. Physical feeding, driver compatibility and print quality depend on the device.

## Build and test

### Windows x64

Install the .NET 10 SDK and use Windows PowerShell 5.1. Run from the repository root. The build restores locked NuGet dependencies, verifies the matching NAPS2 source archive and writes the installer, portable ZIP and checksums to `output`.

```powershell
powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\windows\Build.ps1
dotnet run --project windows/tests/ScannerChecks.csproj -c Release
New-Item -ItemType Directory -Force windows/build/check | Out-Null
dotnet run --project windows/tests/ScannerChecks.csproj -c Release -- --preview "$PWD\windows\build\check\desktop-ui.png"
```

The optional preview test renders hidden desktop windows from synthetic pages. To regenerate the Windows icon after changing the Android vector artwork, run `windows/BuildIcon.ps1` in Windows PowerShell.

### Android

Use JDK 17 or newer, Android SDK Platform 36 and Build Tools 36.0.0. Put the JDK tools on PATH and set ANDROID_HOME. Gradle is not required.

```powershell
powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\Build.ps1 -Sdk $env:ANDROID_HOME
```

The build creates a signed APK in `output`. Keep the local signing files under `.local` private. For your own signing key, pass `-KeyStore` and `-Alias` and set the `SCANFERRY_SIGN_PASS` environment variable. See the [Android test commands](README.md#android-测试) for the local mock scanner, image processing, page ordering and export tests.

## License

ScanFerry is available under the [MIT license](LICENSE). Copyright © 2026 yuxioyr.

Windows builds include [NAPS2 SDK 1.6.1](https://github.com/cyanfish/naps2/tree/c6c762214293097c522fc1b7656f106fbb66a7f2), licensed under LGPL 2.1 or later. The SDK is a separate component. Both Windows packages include its corresponding source archive, build files and third-party notices under `licenses`. Choose **Licenses** in the app to view the notices or save a copy of the SDK source. Third-party components retain their respective licenses.
