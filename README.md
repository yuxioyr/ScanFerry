# 纸渡扫描 · ScanFerry

[English guide](README.en.md) · [发布记录](https://github.com/yuxioyr/ScanFerry/releases) · [反馈设备兼容性](https://github.com/yuxioyr/ScanFerry/issues)

用安卓手机、平板或 Windows 电脑连接扫描仪，预览正反面、整理页序、保存图片和多页 PDF，也可以直接打印。扫描件保存在本机，无需注册账号。

ScanFerry brings flatbed and duplex scanning, page editing, PDF export and printing to Windows and Android. [Read the full English guide](README.en.md).

| 版本 | 适用设备 | 下载 |
| --- | --- | --- |
| Windows 1.3.0 | Windows 10 1809 及以上 x64，eSCL、WIA、TWAIN | [安装程序](https://github.com/yuxioyr/ScanFerry/releases/download/windows-v1.3.0/ScanFerry-1.3.0-win-x64-setup.exe) · [免安装 ZIP](https://github.com/yuxioyr/ScanFerry/releases/download/windows-v1.3.0/ScanFerry-1.3.0-win-x64-portable.zip) |
| Android 1.3.0 | 安卓 8.0 及以上手机、平板，局域网 eSCL | [APK 安装包](https://github.com/yuxioyr/ScanFerry/releases/download/v1.3.0/ScanFerry-1.3.0.apk) |

## Windows 快速上手

1. 运行安装程序，可选安装位置、桌面快捷方式。免安装版需完整解压后打开 `ScanFerry.exe`。两种版本都包含 .NET 运行时及 NAPS2 扫描 SDK。Windows 安装包未使用 Authenticode 签名，可在[发布页](https://github.com/yuxioyr/ScanFerry/releases/tag/windows-v1.3.0)下载 SHA-256 文件核对。
2. 在「查找网络」中选择局域网 eSCL 扫描仪。使用 USB 或本机驱动时，安装厂商驱动后点「查找 USB 等」。在「高级设置」中选择平板、单面或双面进纸。也可直接导入图片或多页 PDF。
3. 点击缩略图放大。点「整理」后单击选中、双击放大，拖动按整张排序。核对后打印或导出 JPG、PNG、TIFF 或多页 PDF。

![Windows 版使用模拟文档预览双面页面](windows/screenshots/zh.png)

默认扫描目录为 `%LOCALAPPDATA%\ScanFerry\scans`。免安装版也会在本机用户目录中保留记录。清空预览不删除原始文件。使用可信局域网，网络扫描与 IPP 查询可能使用明文 HTTP。详见[Windows 离线说明](windows/README.txt)。

### 从源码构建 Windows 版

准备 Windows x64、.NET 10 SDK 和 Windows PowerShell 5.1，在仓库根目录运行以下命令。安装版、免安装版和校验文件生成在 `output`。首次构建会下载 NuGet 依赖和对应的 NAPS2 SDK 源码。

```powershell
powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\windows\Build.ps1
dotnet run --project windows/tests/ScannerChecks.csproj -c Release
```

## Android 使用指南

### 三步开始

1. **连接设备**。手机和扫描仪接入同一可信局域网，在「选择设备」里点选扫描仪并检测连接。列表为空时，试试手动输入扫描仪 IPv4 地址或 `IP:端口`。应用按地址保存每台扫描仪的设置。「已保存」表示历史记录，切换前仍会检测连接。
2. **放纸扫描**。先用一张标明正反面的纸试扫，按宽度居中放入进纸器。默认 A4 双面、300 dpi、彩色。支持 A3、A4、单面、双面、200 和 300 dpi。A4 默认旋转背面 180°，A3 默认不旋转。可在「扫描设置」修改。
3. **检查与保存**。点缩略图放大，双指缩放，拖动检查细节。扫描或导入会追加到现有列表。点「清空」前请先导出需要保留的页面。

| 操作 | 结果 |
| --- | --- |
| 保存图片 | 单页直接选文件名。多页选择目标目录，应用在其中新建时间命名的文件夹，按顺序写入 `scan-0001.jpg` 等文件 |
| 保存 PDF | 选择文件名和位置，所有页面按当前顺序合并。纸张大小采用设置中的 A4 或 A3，横图自动使用横向纸张。直接嵌入已有 JPEG，导出时不重复压缩 |
| 打印 | 调用安卓系统打印服务，选择目标打印机、份数和页码。打印机与扫描仪可以不同 |
| 导入文件 | 选择图片或多页 PDF。导入的 PDF 会转成图片，导出后不保留可搜索文字 |

## 玻璃平台、图像处理与打印机（1.3.0）

- **玻璃平台**。点「扫描设置」选择「玻璃平台」，把原稿朝下对齐玻璃板定位角，选择 A4 或 A3。每次扫描一页，换页后再点扫描即可追加。玻璃平台补扫只替换选中的一面，同一张纸的另一面会保留。插入时新增一页。
- **颜色模式**。可选彩色、灰度和黑白。优先请求设备支持的模式。灰度或黑白不可用时，应用可从灰度或彩色 JPEG 在手机端转换。黑白用亮度阈值分离纸面与笔迹，文件仍保存为 JPEG。如需保留浅色笔迹，建议用灰度或彩色。
- **自动纠偏和裁切**。两个开关可独立使用，默认关闭。纠偏根据文字行估计约 ±6° 内的倾斜，线索不足时不旋转。裁切会去掉内容周边的空白并留边，空白页仍保留。处理仅用于新扫描及补扫，不会更改已导入的文件。需保持原卷比例的答题卡建议关闭裁切。处理后的页面会重新编码。
- **语言**。点顶部「EN」或「中文」，可切换简体中文、英语或跟随系统。系统打印界面、文件选择器和设备返回的自定义消息可能使用其他语言。
- **打印机**。点顶部「打印机」，输入局域网 IPv4 地址，或点「使用扫描仪 IP」，再点「查询」。默认使用 `631/ipp/print`，支持 `IP:端口/路径`。上次成功查询的地址会保存在本机。查询仅发送 IPP Get-Printer-Attributes，显示设备状态、队列、告警及设备提供的墨水和碳粉等余量。点「刷新」重新读取。未上报的余量显示为未知。打印仍由安卓系统打印服务完成。

## 整理和补扫（1.2.0）

点「整理」，选中一页，再点一次可放大。双面扫描的正反两页算一张，单面扫描和导入文件的每一页各算一张。点「定位」输入张号可以直接跳转。

- **旋转**。选向左、向右或 180°。默认调整当前面，可勾选同时旋转正反面。旋转会重新编码该页 JPEG。
- **移动**。长按缩略图拖到目标位置，或点「移动」输入移动后的张号。双面件整张移动。
- **补扫**。例如第 23 张双面试卷歪了，点「定位」输入 23，进纸器只放这张试卷。点「补扫」选择「原位替换」，按原张的单双面和当前纸张、分辨率、背面方向扫描。核对新图后点「确认替换」。如果整张漏扫，可改选插入到当前张之前或之后，使用当前扫描设置。少扫、多扫、取消或保存失败时保留原件。
- **删除**。可选择仅删当前面或删除整张。单独保留的一面按单张处理。确认删除和替换均无法撤销。

点「完成」回到导出栏。JPG、PDF 和打印使用整理后的页序。升级保留旧版应用内页面，建议先导出重要文件，再使用同签名 APK 覆盖安装。

## Android 兼容性和隐私

- Android 8.0+，使用 HTTP eSCL 路径 `/eSCL`、JPEG 和自动进纸器或玻璃平台。通过 `_uscan._tcp` 自动发现。扫描与状态查询限可信局域网，不支持仅 HTTPS、需认证的设备、USB、WIA 或 TWAIN。
- 采用未加密的局域网 HTTP 扫描，限可信网络。请勿把设备端口暴露到互联网。没有后台上传、统计或登录服务。导出位置由系统文件选择器决定，如果选择网盘，文件将交给对应服务。
- 扫描过程中请保持前台运行。单批上限 500 页或 500 MB，内存较小的手机建议分批打印。页面存放于应用私有目录，清空或卸载会移除应用内副本。
- 1.1.0 已收到 Android 真机扫描及打印成功的反馈。理光 MP C3504ex 已通过电脑端 Java 客户端完成只读能力、IPP 状态与四色碳粉查询。1.2.0 和 1.3.0 的扫描流程、补扫和图像处理使用模拟设备及样张测试，仍需安卓真机复核。反馈时请附机型、Android 版本、扫描设置和报错，勿提交原稿、序列号或内网信息。

## 从源码构建 Android 版

Windows x64 上准备 JDK 17 或更高版本，Android SDK Platform 36 与 Build Tools 36.0.0。将 JDK 的 bin 目录加入 PATH，设置 ANDROID_HOME 后执行下列命令。无需 Gradle 或第三方运行库。

```powershell
powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\Build.ps1 -Sdk $env:ANDROID_HOME
```

构建脚本在 `output` 生成签名 APK，并检查签名与对齐。首次构建会在 `.local/android-sdk` 生成本机测试密钥及密码文件。请勿分享或提交该目录。使用自己的密钥时通过 `-KeyStore`、`-Alias` 和环境变量 `SCANFERRY_SIGN_PASS` 提供签名配置。覆盖升级要求签名相同。

## Android 测试

以下测试使用 JDK，不需要物理扫描仪。模拟设备仅监听本机临时端口。

```powershell
$src = 'src/io/github/yuxioyr/scanferry'
javac -encoding UTF-8 -d build/tests "$src/Escl.java" "$src/ScanExport.java" "$src/Batch.java" "$src/Rescan.java" "$src/Lang.java" "$src/PageFilter.java" "$src/PrinterStatus.java" "$src/ScanOptions.java" tests/EsclChecks.java tests/ExportChecks.java tests/BatchChecks.java tests/FeatureChecks.java tests/PrinterCheck.java
java "-Djava.io.tmpdir=$PWD\build" "-Djdk.net.unixdomain.tmpdir=$PWD\build" "-Djava.net.preferIPv4Stack=true" -cp build/tests io.github.yuxioyr.scanferry.FeatureChecks
java "-Djava.io.tmpdir=$PWD\build" "-Djdk.net.unixdomain.tmpdir=$PWD\build" "-Djava.net.preferIPv4Stack=true" -cp build/tests io.github.yuxioyr.scanferry.BatchChecks
java "-Djdk.net.unixdomain.tmpdir=$PWD\build" "-Djava.net.preferIPv4Stack=true" -cp build/tests io.github.yuxioyr.scanferry.EsclChecks
java -cp build/tests io.github.yuxioyr.scanferry.ExportChecks build/export-test
```

## 许可

[MIT](LICENSE) · Copyright (c) 2026 yuxioyr

Windows 版使用 [NAPS2 SDK 1.6.1](https://github.com/cyanfish/naps2/tree/c6c762214293097c522fc1b7656f106fbb66a7f2)（LGPL 2.1 或后续版本）。第三方组件保留各自许可证。安装包和免安装包均包含许可文件和对应 SDK 源码，点击「开源许可」可查看或另存。
