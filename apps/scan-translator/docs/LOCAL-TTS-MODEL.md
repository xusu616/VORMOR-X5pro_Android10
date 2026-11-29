# 默认中英离线语音模型

本页固定 `app-model://default-vits` 使用的 MeloTTS 中英量化模型，适用于当前固定的 sherpa-onnx 2.0.3。核对日期：2026-11-29。模型目录包含 9 个文件，共 60,591,306 字节（57.78 MiB），其中实际量化 ONNX 为 53,517,430 字节。每文件大小与 SHA-256 记录在 [default-vits.manifest.json](models/default-vits.manifest.json)。这个文件是项目固定清单，下载和部署不会重写它。

## 已下载模型的无损部署

当前这台词典笔的应用私有目录经 Apps2SD 映射到 SD p3。脚本用 `/data/user/0/xusu616.vormor.scantranslate/files` 的真实映射定位目录，而不是另外向内部存储放一份模型。当前实际映射为 `/data/sdext2/data/xusu616.vormor.scantranslate/files`；其他安装的映射由脚本重新查询，UID 同时与 PackageManager 核对，不写死 10117。

先在 PowerShell 校验本地文件，此命令完全不会调用 ADB：

```powershell
$project = 'F:\ROMbackUp\VORMOR-X5pro\apps\scan-translator'
$python = 'D:\py3.14amd64\python.exe'
$bundle = 'D:\ROM-work\VORMOR-X5pro\tts-models\vits-melo-tts-zh_en-int8'
& $python "$project\tools\deploy-default-vits.py" --bundle $bundle --verify-only
```

保持设备在 Android 系统、打开 USB 调试并已允许此电脑后，使用实际 ADB 序列号部署。脚本仅支持 Android user 0，必须有 Root；允许的超级用户请求来自 ADB shell，不是译笔应用：

```powershell
$adb = 'C:\Users\xvsu\AppData\Local\Android\Sdk\platform-tools\adb.exe'
& $adb devices -l
& $python "$project\tools\deploy-default-vits.py" --bundle $bundle --adb $adb --serial BBH80JSJJ21106490
```

成功后按 **背单词 → 发音设置 → 使用已安装的本地模型** 选择模型，模型栏可留空或填 `model.int8.onnx`，音色填 `0`，然后保存。无需 API 地址或密钥，网络语音仍可选。脚本不会改语音设置、密钥、原文、图库、应用权限或已安装软件。

部署边界：

- 本地和设备端都逐文件校验大小、SHA-256、普通文件类型和精确的 9 文件集合。默认模型目录本身、其直接 `tts-models` 父目录以及子文件不能是链接；Apps2SD 管理的更上层应用目录映射可以是链接。
- 已有 `default-vits` 完全相同则验证后结束；任何不同内容、额外文件、链接或不匹配的所有者都停止，不修补、不替换、不删除。
- 上传至新的 `/data/local/tmp/vormor-default-vits-upload-随机标识`，再复制到目标 SD 文件系统的 `.default-vits-stage-随机标识`，完整复核后设置新文件的 UID/GID、0600 权限及应用目录的 SELinux 标签。
- 发布用独占 `mkdir` 创建新的、Root 所有且 000 权限的目标目录。随后用同文件系统硬链接发布已验证文件，再验完整集合；最后设置应用 UID/GID 和 0700 目录权限，应用此时才可以读取。这个发布门限避免 Android 10 的 `mv -n` 检查与 rename 之间的覆盖竞态，也不会把 staging 意外嵌入已有目录。文件系统必须支持普通硬链接。
- SELinux Enforcing 下设置标签失败会停止；Permissive 下若文件系统不支持标签，输出警告后继续，不能据此宣称转为 Enforcing 后仍可用。只对此次新目录、新文件设置权限和标签。
- 失败时保留本次 upload、staging、未开放的新目标及部署锁，输出路径供检查；再次执行发现这些路径或已有不完整目标会停止。不要用脚本绕过检查，也不要删除任意应用目录。成功后只删除此次创建的明确暂存文件与空目录，使用非递归命令。模型最终文件、用户文件及旧目录不删除。

## 普通无 Root 设备：SAF 选择目录

无 Root 设备无法通过 ADB 写应用私有的 `app-model://default-vits`。请使用同一个已验证的 9 文件模型目录，经 MTP 复制到公共内存卡目录（例如 `语音模型/vits-melo-tts-zh_en-int8`），然后在译笔的语音设置使用目录选择器授权这个目录。不要选上层 `tts-models`，不要选未经处理的原始 float 解压目录。

SAF 导入由应用执行，优先复制到可移除 SD 的应用私有外部目录，名称为 `tts-models/current-vits`；没有可用可移除私有外部存储时使用应用私有外部存储。该路径与 Root 部署的默认模型目录不同，选择 SAF 后应用使用所选目录。需要约 58 MiB 的模型存储空间，首次导入还需保留源目录和导入副本空间。

## 固定下载来源与复现

- 官方模型说明：[sherpa-onnx VITS Melo 中英模型](https://k2-fsa.github.io/sherpa/onnx/tts/pretrained_models/vits.html#vits-melo-tts-zh-en-chinese-english)。
- 官方原始包：[vits-melo-tts-zh_en.tar.bz2](https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/vits-melo-tts-zh_en.tar.bz2)，167,006,755 字节，项目固定 SHA-256 `e58351ed7149f290a54534538badd4077cdbe6fddc964b24d0bee870415d1514`。旧 GitHub 资产没有发布方 digest，因此此值是本次核对后固定的内容哈希，不是官方签名。
- 官方包内 `model.int8.onnx` 是 133 字节 Git LFS 指针，声明对象 SHA-256 `f085f5079e05f039b800aeb542f5253c26a303211b0c6465d0d9387977855a63`、大小 53,517,430 字节。
- 真实对象：[维护者仓库固定 commit 429313da50f2c58c4dcfb6e55715d46c9752c847](https://huggingface.co/csukuangfj/vits-melo-tts-zh_en/resolve/429313da50f2c58c4dcfb6e55715d46c9752c847/model.int8.onnx)。下载大小和 SHA 与上述官方包的 LFS 指针一致。
- 上游：[MeloTTS](https://github.com/myshell-ai/MeloTTS)，MIT 许可证。模型包内 LICENSE 与 README 随 9 文件目录保留。

用 Python 3.12+ 复现到自行选择的新目录，下载不操作设备：

```powershell
& $python "$project\tools\fetch-default-vits-model.py" --output 'D:\ROM-work\VORMOR-X5pro\tts-models-reproduced'
```

下载约 210 MiB，产出包含已校验原始压缩包、真实量化对象和约 58 MiB 小部署目录。脚本读取包内的 8 个支持文件及 LFS 指针，不解压无关 float 模型和旧 jieba 字典。每次临时下载使用新文件；已有同名但不同内容时停止，不覆盖，不删除。最终目录在新 staging 完整验证后用独占创建和硬链接发布，出现失败会保留本次 staging，供核对。

## 格式、兼容与实际限制

实际 ONNX 已直接解析：IR 7、opset 13、`model_type=melo-vits`、`version=2`、`language=Chinese + English`、`jieba=1`、`n_speakers=1`、44100 Hz，图中确有 UINT8 量化权重。UI 音色为 `0`；模型元数据中 `speaker_id=1` 由运行库内部使用。

可再次用标准库解析器只读检查身份；它不会加载全部权重或下载运行库：

```powershell
& $python "$project\tools\inspect_onnx.py" "$bundle\model.int8.onnx"
& $python "$project\tools\test_model_scripts.py" -v
```

脚本测试使用独立临时目录和模拟传输，不连接设备。已覆盖错误大小/哈希、缺失/额外文件、链接、路径穿越、已有不同文件不覆盖、相同缓存幂等、硬链接发布冲突、UID 核对和 Windows 的 LF 二进制 shell 输入。真实官方缓存包的单次流式解包、最终 9 文件校验及再次运行幂等也已在主机验证。

固定源码依据：[2.0.3 模型加载](https://github.com/k2-fsa/sherpa-onnx/blob/v2.0.3/sherpa-onnx/csrc/offline-tts-vits-model.cc)、[2.0.3 VITS 配置](https://github.com/k2-fsa/sherpa-onnx/blob/v2.0.3/sherpa-onnx/csrc/offline-tts-vits-model-config.cc)。该版本要求 Melo 模型版本至少 2，并已不需要旧 `dict_dir`，因此小目录省略原始約 13.74 MB jieba 字典。Android AAR 固定 2.0.3，含 ARMv7；依赖复现见 `tools/fetch-sherpa-tts.ps1`。

官方 Windows x64 2.0.3 运行库已成功合成“你好，欢迎使用译笔。Hello, welcome.”，退出码 0，输出单声道 PCM16、44100 Hz、2.88095 秒。2 线程生成耗时 12.118 秒（RTF 4.206），含加载 18.128 秒，峰值工作集约 228 MiB。机器可读证据见 [default-vits-host-result.json](models/default-vits-host-result.json)。这只证明相同版本主机运行库能读取并合成，不保证 ARMv7 设备速度、峰值内存或试听质量。

### ARMv7 词典笔实测

2026-11-29，默认模型已部署到本机 SD p3 映射的应用私有目录，独立 `LocalTtsProbeActivity` 成功合成固定短句“你好，世界。Hello world.”。probe 耗时 **136894 ms**，采样峰值内存 **261.7 MiB**，输出 **1987 ms 的 PCM16 / 44100 Hz WAV**。本次未试听，probe 不自动播放。

这段短音频约需 2 分 17 秒完成，明显较慢。结果确认 ARMv7 运行库可以读取该模型并生成有效 WAV；发音质量、实际扬声器播放及更长文本的性能仍需单独验证。模型并非实时流式，API 语音仍是可选方案。使用入口见 [发音说明](SPEECH.md)。日期、电话号码、多音字需分别测试：官方常规 FST 顺序为 phone/date/number，当前应用按文件名排序并包含 new_heteronym，短句验证不能视为这些边界已验证。
