# 纸渡扫描 · ScanFerry

**让安卓手机和平板直接连接局域网扫描仪。** 把一叠纸放进自动进纸器，扫描后逐页预览，再保存为一份 PDF 或一组 JPG。无需电脑中转、厂商桌面驱动或云端账号。

[下载 Android APK](https://github.com/yuxioyr/ScanFerry/releases/download/v1.1.0/ScanFerry-1.1.0.apk) · [发布记录](https://github.com/yuxioyr/ScanFerry/releases) · [反馈设备兼容性](https://github.com/yuxioyr/ScanFerry/issues)

ScanFerry is a small Android 8+ client for network scanners with eSCL / AirScan document feeders. Discover a scanner over mDNS or enter its local IPv4 address. Preview duplex scans, export JPEG or PDF locally and print through Android. The interface is currently in Simplified Chinese.

## 三步开始

1. **连接设备**。手机和扫描仪接入同一可信局域网，在「选择设备」里点选扫描仪并检测连接。列表为空时，试试手动输入扫描仪 IPv4 地址或 `IP:端口`。应用会记住上次连接成功的设备。
2. **放纸扫描**。先用一张标明正反面的纸试扫，按宽度居中放入进纸器。默认 A4 双面、300 dpi、彩色。支持 A3、A4、单面、双面、200 和 300 dpi。A4 默认旋转背面 180°，A3 默认不旋转。可在「扫描设置」修改。
3. **检查与保存**。点缩略图放大，双指缩放，拖动检查细节。扫描或导入会追加到现有列表。点「清空」前请先导出需要保留的页面。

| 操作 | 结果 |
| --- | --- |
| 保存图片 | 单页直接选文件名。多页选择目标目录，应用在其中新建时间命名的文件夹，按顺序写入 `scan-0001.jpg` 等文件 |
| 保存 PDF | 选择文件名和位置，所有页面按当前顺序合并。纸张大小采用设置中的 A4 或 A3，横图自动使用横向纸张。直接嵌入已有 JPEG，导出时不重复压缩 |
| 打印 | 调用安卓系统打印服务，选择目标打印机、份数和页码。打印机与扫描仪可以不同 |
| 导入文件 | 选择图片或多页 PDF。导入的 PDF 会转成图片，导出后不保留可搜索文字 |

## 兼容性和隐私

- Android 8.0+，使用标准 HTTP eSCL 路径 `/eSCL`、彩色 JPEG 和自动进纸器。通过 `_uscan._tcp` 自动发现。当前不支持仅有平板玻璃、仅 HTTPS、需认证的扫描仪，或 USB、WIA、TWAIN 设备。
- 采用未加密的局域网 HTTP 扫描，限可信网络。请勿把设备端口暴露到互联网。没有后台上传、统计或登录服务。导出位置由系统文件选择器决定，如果选择网盘，文件将交给对应服务。
- 扫描过程中请保持前台运行。单批上限 500 页或 500 MB，内存较小的手机建议分批打印。页面存放于应用私有目录，清空或卸载会移除应用内副本。
- 在理光 MP C3504ex 上完成了只读能力查询。扫描会话、双面顺序、取消和导出使用模拟数据验证。实体进纸、打印及各手机厂商的文件选择器仍需实机验证。反馈时请附机型、Android 版本、扫描设置和报错，勿提交原稿、序列号或内网信息。

## 从源码构建

Windows x64 上准备 JDK 17 或更高版本，Android SDK Platform 36 与 Build Tools 36.0.0。将 JDK 的 bin 目录加入 PATH，设置 ANDROID_HOME 后执行下列命令。无需 Gradle 或第三方运行库。

```powershell
powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\Build.ps1 -Sdk $env:ANDROID_HOME
```

构建脚本在 `output` 生成签名 APK，并检查签名与对齐。首次构建会在 `.local/android-sdk` 生成本机测试密钥及密码文件。请勿分享或提交该目录。使用自己的密钥时通过 `-KeyStore`、`-Alias` 和环境变量 `SCANFERRY_SIGN_PASS` 提供签名配置。覆盖升级要求签名相同。

## 运行测试

以下测试使用 JDK，不需要物理扫描仪。模拟设备仅监听本机临时端口。

```powershell
$src = 'src/io/github/yuxioyr/scanferry'
javac -encoding UTF-8 -d build/tests "$src/Escl.java" "$src/ScanExport.java" tests/EsclChecks.java tests/ExportChecks.java
java "-Djdk.net.unixdomain.tmpdir=$PWD\build" "-Djava.net.preferIPv4Stack=true" -cp build/tests io.github.yuxioyr.scanferry.EsclChecks
java -cp build/tests io.github.yuxioyr.scanferry.ExportChecks build/export-test
```

## 许可

[MIT](LICENSE) · Copyright (c) 2026 yuxioyr
