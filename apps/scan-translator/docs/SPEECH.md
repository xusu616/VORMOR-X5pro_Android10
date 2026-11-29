# 发音后端

发音功能和设置集中在“背单词”页面，主扫描页仅保留单词菜单中的朗读动作。语音配置单独保存，独立语音密钥使用独立的 Android Keystore alias。设置页面保存配置，不会自动调用云端试听。`SpeechPlayer` 的状态和错误回调在主线程执行，支持 `speak(text)`、`stop()` 和 `close()`。

0.3.2 新增“复用翻译 API 密钥”。翻译和语音都使用 DeepSeek 官方服务时，新配置默认勾选；已有独立语音配置保留原选择，可手动开启。OpenAI 兼容语音也可以与同一服务的翻译共用密钥，协议、主机和端口必须相同；Seed 使用独立账户配置。复用期间独立语音密钥输入框停用，旧密文仍保留，取消勾选后可以继续使用。朗读时从当前翻译配置读取密钥，不另存副本；翻译密钥或地址变化会参与重复请求和音频缓存判断。翻译密钥为空、解密失败或地址不匹配会明确报错。

密钥解密在语音工作线程进行；界面只读取公开配置。解密失败会显示错误，不自动更换密钥。解密等待期间若取消或开始新的朗读，旧 generation 的结果不会发送网络请求或播放。

## 系统语音

使用 Android `TextToSpeech`，可选择已安装的引擎。未安装引擎、缺少中英语言数据或引擎初始化失败时会明确报错。安装独立 TTS 引擎后即可使用；其语言模型和联网策略由对应引擎管理。

## 网络语音

| 模式 | 地址示例 | 模型栏 | 音色栏 | 实际协议 |
|---|---|---|---|---|
| OpenAI 兼容 | `https://api.openai.com/v1` | 支持 Speech API 的模型，如 `gpt-4o-mini-tts` | `alloy` 或服务提供的音色 | `POST /audio/speech`，`model,input,voice,response_format=mp3` |
| DeepSeek 原生 | `https://api.deepseek.com/v1/tools/tts` | 不使用 | `stella` 或 `tide` | `text,voice_id,format=wav` |
| Seed TTS 2.0 | `https://openspeech.bytedance.com/api/v3/tts/unidirectional` | 资源 ID：`seed-tts-2.0` 或 `seed-icl-2.0` | 控制台音色 ID | 三个 `X-Api-*` 请求头，`req_params{text,speaker,audio_params}`；解码 NDJSON 音频 |

自建服务使用 OpenAI 兼容模式，可填写局域网 HTTP 地址；不要求鉴权的服务可留空密钥。HTTP 重定向不会携带语音密钥跳转到其他地址。响应正文和输入文字不进入错误日志。

截至 2026-11-29，OpenAI 官方已说明旧 Speech 模型计划在 **2027-01-06** 停用。该模式保留标准 Speech 兼容协议；Realtime 模型使用不同接口，不能直接填入此处。

重复点击同一段正在准备或播放的文字不会重复发请求；完成后再次朗读可复用该播放器的一份音频缓存。每个播放器使用独立缓存目录，关闭只删除自己的文件。更换文字或语音配置时替换缓存。停止会断开当前 HTTP 连接并取消旧结果；离开朗读页面时关闭播放器，在工作线程退出原生调用后释放模型。音频先完整接收和校验，再使用 `MediaPlayer` 播放；不实现边下载边播放。

DeepSeek 流式 WAV 可以把 RIFF 和 data 长度标记为 `0xFFFFFFFF`。当前 Android 10 移植系统的文件播放器无法解析这类响应。0.3.2 在完整下载到 EOF 后，校验 PCM16 格式与完整采样帧，只把明确的流式长度占位改为实际长度，再交给播放器。普通 WAV 保持原字节；已知长度不匹配、空音频或半帧截断仍报错。这个处理不转码、不改变采样率，也不增加请求。

## SD 上的离线 VITS

当前设备已安装中英量化模型。直接在 **背单词 → 发音设置 → 使用已安装的本地模型** 选择它，模型栏留空或填 `model.int8.onnx`、音色填 `0`，然后保存。本地模式不需要 API 地址或密钥；网络语音仍可选，不会因本地合成失败而自动切到云端。

其他设备需要先部署模型，或手选完整模型目录：

1. 下载与 sherpa-onnx 兼容的 **VITS** 模型并解压，保留完整目录。中英模型可选官方 `vits-melo-tts-zh_en`。
2. 在发音设置选择“本地模型”，通过目录选择器授权整个模型目录。
3. 目录顶层须有 ONNX 模型、`tokens.txt`、`lexicon.txt`。存在多个 ONNX 文件时在模型栏填写文件名；音色栏填写数字 speaker ID，默认 `0`。
4. 首次朗读会把模型复制到应用私有外部存储，再运行 CPU 推理。优先选择已挂载的可移除外部存储，其次使用主外部存储；不需要 Root。此 ROM 的实际底层位置应结合挂载情况确认。

手选目录的缓存位于 `getExternalFilesDirs("tts-models")` 下，由每个播放器实例单独管理；源目录只读，导入失败不会替换其他实例的模型。关闭播放器只删除自己创建的副本，不跟随符号链接。导入以源目录文件列表、大小和修改时间识别版本；替换源模型后应重新选择目录并确认文件修改时间已更新。进程级许可覆盖模型加载、推理和驻留，旧模型释放前新模型不会同时加载；取消等待可以退出。

此实现支持使用 lexicon 的 VITS，不能直接导入任意 ONNX、Kokoro、Matcha 或仅带 espeak 数据的 Piper 包。Melo 中英模型的英文发音受 `lexicon.txt` 词条覆盖限制；官方说明词典之外的英文词需要扩充词典。模型目录不得超过 512 MiB。默认中英量化模型为 57.78 MiB，完整来源、逐文件校验和部署命令见 [本地模型说明](LOCAL-TTS-MODEL.md)。

此设备使用 Apps2SD，应用的 `filesDir` 实际位于 SD 第三分区。预部署模型可放在 `filesDir/tts-models/default-vits`，设置使用固定标识 `app-model://default-vits` 后直接只读加载，不再复制到主外部存储的数据镜像。只支持这一固定标识；模型缺失、包含链接或不完整时明确报错，不自动换用其他目录。手选 SAF 目录仍使用上面的导入路线。模型更新以文件列表、大小和修改时间识别版本。

长文本按最多 120 个 Unicode 字符分块，优先在空白、标点或汉字边界划分，保留原文字和完整英文单词。每块单独合成后追加到同一个 PCM16 WAV 文件，避免整篇音频形成一个 Java 数组；单次原生调用的音频数组预算为 8 MiB，最终文件最多 64 MiB。分块之间可能有短暂停顿。超过 120 字符的单个连续英文词段会明确报错，不会截断发音或丢掉尾部。模型本身的原生加载与内部中间张量内存仍取决于模型；下方实机结果仅覆盖固定短句。

## 本地模型诊断

Debug APK 有 `LocalTtsProbeActivity`，运行在独立的 `:ttsprobe` 进程，只合成固定短句“你好，世界。Hello world.”，不发送网络请求、不自动播放。它使用独立的 `tts_probe_settings` 和 `tts-probe-secrets.v1` alias，不读取或改写真实发音配置，也不访问 OCR 缓存。必须显式提供模型标识或已授权的 SAF 目录 URI：

```powershell
adb shell am start -n xusu616.vormor.scantranslate/.debug.LocalTtsProbeActivity --es model_tree_uri app-model://default-vits
```

可通过 `--es model_file 文件名.onnx` 指定模型、`--es speaker 0` 指定音色。固定模型只读使用 `filesDir/tts-models/default-vits`；诊断手选 SAF 的导入缓存单独位于 `tts-probe-models`，不会替换实际发音模型。结果保存在应用 `cacheDir/tts-probe/result.json` 和 `probe.wav`，每次只替换诊断自己创建的文件。诊断任务和资源释放共用进程级串行队列，销毁重建不会竞争输出文件。报告包含会话 ID、耗时、WAV 采样率/时长/散列及合成前、合成后和释放后的 Java/native/PSS 快照；这些快照不能代表推理峰值，峰值应在该进程运行时另外采样。取消或销毁后，native 由工作线程等待当前调用退出再释放。Release APK 不包含此入口。

### ARMv7 实机结果

2026-11-29，本机使用已部署在 SD p3 的默认中英量化模型，成功完成上述固定短句 probe，生成并校验 WAV：

| 项目 | 本次观察 |
| --- | --- |
| probe 耗时 | 136894 ms，约 2 分 17 秒 |
| 采样峰值内存 | 261.7 MiB |
| 输出音频 | 1987 ms，PCM16 / 44100 Hz WAV |
| 试听 | 未试听；probe 不自动播放 |

这次 ARMv7 合成明显较慢，尚不能作为即时发音的性能保证。WAV 格式与合成完成已验证，声音是否清楚、发音是否正确及实际扬声器播放仍需用户试听。较长文本的延迟和内存仍需分别核实；API 语音可由用户明确选择。

## 构建依赖

固定官方 `sherpa-onnx-2.0.3.aar`，已检查包含 `armeabi-v7a`、`arm64-v8a`。AAR 不提交到 Git，构建前运行：

```powershell
pwsh -NoProfile -File .\tools\fetch-sherpa-tts.ps1
```

SHA-256：`4C766E2E74C9D33D595338C21FE3B305C73BA45D47E96A235675C33142A2EC50`。仅增加本地 AAR 依赖，没有升级 AGP、Kotlin 或修改仓库源。音频缓存单文件，模型自行下载，不把大模型打进 APK。

## 官方资料

- Android TextToSpeech：<https://developer.android.com/reference/android/speech/tts/TextToSpeech>
- OpenAI Speech：<https://developers.openai.com/api/reference/typescript/resources/audio/subresources/speech/index.md>
- DeepSeek 原生 TTS：<https://api-docs.deepseek.com/guides/tts/>
- 火山单向 HTTP TTS：<https://docs.volcengine.com/docs/6561/2528925?lang=zh>
- sherpa-onnx 固定 release：<https://github.com/k2-fsa/sherpa-onnx/releases/tag/v2.0.3>
- 官方 AAR 构建与 ABI：<https://github.com/k2-fsa/sherpa-onnx/blob/v2.0.3/android/SherpaOnnxAar/README.md>
- VITS 模型及 Melo 词典限制：<https://k2-fsa.github.io/sherpa/onnx/tts/pretrained_models/vits.html>

构建检查与设备验证结果见应用 README。本地内存不足会明确结束准备状态，不自动切换云端或重试。
