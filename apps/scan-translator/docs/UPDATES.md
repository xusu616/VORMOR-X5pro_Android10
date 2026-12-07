# 译笔手动更新

从独立“更新”入口打开页面后，点击“检查更新”。页面不会在启动、进入后台或定时器中自动检查。检查、下载和安装是三个分别由用户触发的操作。

页面针对词典笔横屏布局：左栏选择来源、预发布选项和查看日志，右栏显示当前版本、有效发布以及下载、安装按钮。更新选项使用独立的 `release_update_settings` SharedPreferences；翻译、OCR、TTS 和词库设置不受影响。

## 来源和版本选择

- AtomGit：默认仓库 `gcw_C2VvVNw1/VORMOR-X5pro_Android10`。使用公开 Release API 和匿名附件下载接口，App 不保存或发送账户令牌。
- 固定更新清单：在“配置国内更新源”填写公开 HTTPS 清单地址；直接读取 JSON，清单中的 `apkUrl` 指定 APK 下载地址。
- GitHub：`xusu616/VORMOR-X5pro_Android10`。
- GitLab：`xusu616/VORMOR-X5pro`。
- 新安装默认“国内优先，按序备用”，按已配置的固定清单、AtomGit、GitHub、GitLab 顺序检查，取得有效发布后停止。尚未配置任何国内源时明确报错；已有安装保存的来源选项继续保留。
- “仅 AtomGit”和“仅固定清单”可单独验证国内来源。“配置国内更新源 → 保存并使用”会保存公开地址并切换为国内优先。
- “同时核对 GitHub / GitLab”仍只用两个独立线程检查原来两个来源，再选有效清单中最高的 `versionCode`。
- 可选单一来源，也可选“GitHub 优先，GitLab 备用”或反向备用。备用模式只有首选来源没有取得有效清单时才请求第二源；它不比较两个可用来源的版本。
- 默认排除预发布；启用后接受 GitHub 的 `prerelease` 标记和译笔版本标签的 `-rc1`、`-beta` 等后缀。GitLab 尚未到发布时间的 `upcoming_release` 不参与更新。
- GitHub/GitLab 只接受 `scan-translator-v<versionName>`，例如 `scan-translator-v0.3.0`。AtomGit 自 0.3.5 起也接受与清单版本完全一致的 `0.3.5`、`v0.3.5`。ROM 和镜像标签不参与选择；仍须校验译笔包名及签名。
- 版本比较使用整数 `versionCode`，不使用 Release 日期或字符串版本名。两源同一最高 `versionCode` 的清单内容不同会停止选择，并提示改选单源核对。
- 一个来源失败时，仍可使用另一来源的有效结果；页面和“查看本次日志”会明确显示失败来源，不将失败当成“已经最新”。

每次请求按 100 条分页，最多完整读取 1000 条 Release。若仍有下一页，该来源会报告“检查未完成”，不会用截断列表判断最高版本。列表响应限制为 2 MiB，单份更新清单限制为 16 KiB。

AtomGit 按公开列表中的标签和附件名称构造官方匿名下载地址，不使用易过期的临时附件链接。`release_status` 是平台的最新/预发布标记，不要求它等于 `published`；同时保留 `prerelease=true`、`release_status=pre` 和标签后缀三个预发布信号。每个 Release 必须同时上传 APK 和 `update-manifest.json`；单独上传 APK 不能成为有效更新。

0.3.4 客户端只识别专用前缀标签。在 AtomGit 使用纯版本号标签时，需要先手动覆盖安装 0.3.5，或把该发布清单的 HTTPS 地址填入“仅固定清单”。国内发布缺少清单或标签未识别时，国内优先模式会继续检查备用源；如果备用源只发布了更旧版本，界面会显示该来源版本较低，不代表 AtomGit 上的 APK 自身版本较低。

固定清单沿用下文所有 APK 身份字段，另要求 `apkUrl` 为无内嵌用户名/密码、无片段的 HTTPS 地址。可选 `releaseUrl` 指向说明页面；缺省时“查看发布页面”打开清单地址。可选布尔字段 `prerelease` 标记预发布，版本名的预发布后缀仍会生效。下载主机可以与清单主机不同，所有跳转仍要求 HTTPS；安装前继续核对实际 APK 的字节数、哈希、包名、版本和当前签名。

更换来源配置会清除当前页面的旧候选和它拥有的下载缓存，必须重新检查更新；不会清理用户文件或正在交给系统安装器使用的 APK。

## 下载和安装

1. 检查通过后，点击“下载并校验 APK”。同版本显示“下载同版本 APK”，允许明确选择覆盖安装；低于当前 `versionCode` 的 APK 禁止下载和安装。
2. APK 下载到本次操作独有的应用缓存目录，边下载边校验字节数和 SHA-256。SHA 必须来自 Release 的 `update-manifest.json`，不会从下载文件自行生成一个“预期值”，也不从 Release 描述中猜测。
3. 下载后读取 APK，验证包名、`versionCode`、`versionName`、当前签名证书集合均与清单和已安装译笔一致。APK 要求的最低 Android 版本不得高于设备版本。
4. 点击“安装已校验 APK”后，再次核对完整文件和 APK 身份，然后通过受限 FileProvider URI 交给系统安装器。
5. 如果系统尚未允许译笔发起安装，用户可点击“打开系统设置”自行允许来源，返回后再次点击安装。应用不会通过 root、权限授予命令或静默安装绕过系统确认。

这是同包名、同签名的覆盖安装流程，不卸载应用、不清数据、不清理已有权限或用户文件。系统安装器会再次执行安装验证。安装器仍在使用 APK 时，Activity 销毁不会删除它；安装器返回后删除该缓存。其他取消或退出路径仅删除本次操作创建的 APK、临时文件和交接记录。

安装前持久记录当前包的 `lastUpdateTime` 和目标 APK 身份。后续打开更新页时，只做本地交接回收：安装时间必须变新，且当前安装 APK 的包名、版本、证书、完整字节数和 SHA-256 必须与该次交接记录完全一致，才删除该目录的固定缓存文件。同版本覆盖安装也能按安装时间确认。无法确证、记录损坏、安装 APK 不同或者未收到安装结果的遗留不会自动删除；页面日志会说明保留原因。没有交接记录的进程崩溃残余也不主动清理，由系统缓存管理处理。不扫描或清理用户存储。

Android 10 的 AOSP `getPackageArchiveInfo()` 只有包含 `GET_SIGNATURES` 才调用 `collectCertificates(..., false /* skipVerify */)`。实现同时请求 `GET_SIGNATURES` 和 `GET_SIGNING_CERTIFICATES`，既进行证书验证，又读取现代 `SigningInfo.apkContentsSigners`。暂不接受签名轮换；更换签名会明确失败，需要单独设计迁移方案。

## Release 清单协议

每个译笔 Release 必须包含且只包含一份名为 `update-manifest.json` 的附件。字段如下，全部必填：

| 字段 | 类型 | 约束 |
| --- | --- | --- |
| `schemaVersion` | integer | 固定 `1` |
| `packageName` | string | `xusu616.vormor.scantranslate`，必须与当前应用一致 |
| `versionCode` | integer | 正整数；不能是字符串或小数 |
| `versionName` | string | 与 APK 及标签后缀完全一致 |
| `apkName` | string | Release 中 APK 附件的精确文件名，只允许单个 `.apk` 文件名 |
| `sha256` | string | APK 的 64 位十六进制 SHA-256 |
| `bytes` | integer | APK 的准确字节数，范围 `1..268435456`（256 MiB） |
| `signingCertificateSha256` | array<string> | 当前 APK 签名证书的 SHA-256；非空、无重复，每项 64 位十六进制 |

首发为 `scan-translator-v0.3.0`，`versionCode=3`，附件 `VORMOR-ScanTranslator-0.3.0.apk`。哈希和证书必须从最终实际 APK 提取。两处仓库上传同一份 APK 和清单，以免同版本镜像不一致。

`tools/package-release.py` 使用 `aapt dump badging` 和 `apksigner verify --print-certs` 从最终 APK 生成清单，并接受预期证书用于发布前校验：

```powershell
python tools/package-release.py --apk <最终APK> --build-tools <Android构建工具目录> --model-dir <已验证的本地模型目录> --output <发布目录> --expected-certificate <当前签名证书SHA-256>
```

GitHub 读取 Release `assets[].browser_download_url`。GitLab 读取 `assets.links[]`，优先 `direct_asset_url`，否则使用 `url`；清单与 APK 的初始链接必须指向固定来源。HTTPS 下载允许最多五次 HTTPS 重定向，以支持官方附件存储跳转；不会给附件请求附加账号令牌。发布时应分别给清单和 APK 设置准确的附件名称。

## 集成与验证

菜单入口为 `UpdateActivity`。Manifest 需要 `REQUEST_INSTALL_PACKAGES` 和独立 provider `${applicationId}.updatefiles`，路径资源为 `@xml/update_download_paths`；provider 只暴露 `cacheDir/update-downloads/`。不修改图片输入 provider。

纯单元测试 `ReleaseUpdateManifestTest`、`ReleaseUpdatePolicyTest` 和 `UpdateHandoffRecordTest` 覆盖必填字段、严格整数、字节预算、文件名、摘要、签名、专用标签、版本排序、两源同版本不一致、同版重装、禁止降级，以及只有安装时间改变且实际安装 APK 完全匹配时才允许回收。测试不使用实际偏好设置、设备存储、网络或系统安装器。Android JSON 解析、并行来源取消、FileProvider 和系统安装结果由统一构建与设备验收补充；不能仅凭纯单元测试声称安装流程已实测。

官方依据：

- [GitHub Release REST API](https://docs.github.com/en/rest/releases/releases?apiVersion=2022-11-28)
- [GitLab Releases API](https://docs.gitlab.com/api/releases/)
- [GitLab Release Links API](https://docs.gitlab.com/api/releases/links/)
- [Android SigningInfo](https://developer.android.com/reference/android/content/pm/SigningInfo)
- [Android FileProvider](https://developer.android.com/reference/androidx/core/content/FileProvider)
- [Android Intent 安装协议](https://developer.android.com/reference/android/content/Intent#ACTION_INSTALL_PACKAGE)
- [Android 10 PackageManager 源码](https://android.googlesource.com/platform/frameworks/base/+/refs/heads/android10-release/core/java/android/content/pm/PackageManager.java)
