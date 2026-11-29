# OCR 与 AI 后端

这些 Kotlin 客户端为本项目独立实现，没有复制 TranslateYou 的 GPL 源码。

## 本地 OCR

- 依赖：`cz.adaptech.tesseract4android:tesseract4android:4.9.0`，标准单线程版。
- 官方仓库与用法：[Tesseract4Android 4.9.0](https://github.com/adaptech-cz/Tesseract4Android/tree/4.9.0)。
- 仓库配置：`https://jitpack.io`。此版本 AAR 实读包含 `armeabi-v7a`，下载文件 SHA-256 为 `bce5d6413a1a5ae3d7240033fbbc851ba3217d0a08d9769400e17a077f42cb2a`。
- 若 Java/Gradle 无法访问 JitPack，可用 `scripts/fetch_ocr_dependency.py --maven-repo 本地目录` 将固定 SHA 的官方 POM/AAR 下载到项目外，再通过 `-PocrMavenRepo=本地目录` 构建。POM 的唯一路径依赖为 `androidx.annotation:annotation:1.3.0`。上游 `.module` 的 component.group 与文档 GAV 不同，消费该镜像应使用 `mavenPom()`、`artifact()` 和 `ignoreGradleMetadataRedirection()`；官方 POM 和 AAR 的字节未修改。
- 模型来自 [tessdata_fast](https://github.com/tesseract-ocr/tessdata_fast/tree/87416418657359cb625c412a48b6e1d6d41c29bd)，固定提交 `87416418657359cb625c412a48b6e1d6d41c29bd`。
- APK 捆绑 `chi_sim` 和 `eng` 两份模型；来源、大小和 SHA 在 `assets/tessdata/models-manifest.json`，许可证在 `LICENSE.txt`。
- 首次识别时复制到应用自己的 no-backup 模型目录。缓存错误或模型版本变化时只重建应用自己的模型副本；源资产和目标文件必须校验通过。
- `OEM_LSTM_ONLY` 配合 fast 模型，使用 `PSM_AUTO`。不依赖未捆绑的 OSD 方向模型，图片方向应在采集层校正。
- 每次识别在 worker 线程完成，finally 释放 TessBaseAPI。取消仅针对当前任务，不影响随后识别。

本地 OCR 不需要 AI 密钥、Google Play Services 或联网下载模型。设备 OCR 性能由最终 APK 的实测报告说明，不能用主机编译代替硬件验证。

## AI 接口

默认预设依据 [DeepSeek 官方快速开始](https://api-docs.deepseek.com/) 与 [模型列表](https://api-docs.deepseek.com/quick_start/pricing/)（2026-11-29 核对）：基础地址 `https://api.deepseek.com`，翻译与可选视觉模型为 `deepseek-flash`，API 密钥留空由用户填写。默认 OCR 仍为本地离线模式。只初始化全空且没有已存密钥的旧配置；不覆盖用户已有接口、模型或密钥，初始化后的手动清空也会保留。官方 DeepSeek 请求显式使用 `thinking: {"type":"disabled"}`，避免默认推理增加扫描翻译延迟；其他兼容服务不发送此扩展字段。密钥未填写时本地提示，不发出未认证的 DeepSeek 请求。

[OpenAI Chat Completions 官方接口](https://platform.openai.com/docs/api-reference/chat)作为兼容协议依据：

- POST `/chat/completions`，接受用户配置的 base URL（如以 `/v1` 结尾）或完整 Chat Completions URL。
- JSON 使用 `model` 和 `messages`；译文读取 `choices[0].message.content`。
- 翻译返回纯文字。视觉 OCR 使用 `image_url` 的 JPEG data URL；需要支持图片的模型。视觉模型栏为空时明确沿用主模型。
- 本地自建服务可不填密钥；非空密钥仅写入 `Authorization: Bearer ...` 请求头。URL 不接受账号、查询参数或片段。
- 连接超时 15 秒、读取超时 90 秒，成功响应最多 2 MiB，不自动重试、不跟随重定向。
- 客户端不记录请求、图片、密钥或服务错误正文；错误仅显示状态码和配置提示。

## 自建 OCR 接口

依据 [RapidOCRAPI 主程序](https://github.com/RapidAI/RapidOCRAPI/blob/main/rapidocr_api/main.py)：

- POST 配置的完整 OCR URL（常见 `http://服务器:9005/ocr`）。
- multipart 字段为 `image_file`，文件名 `scan.jpg`、类型 `image/jpeg`。
- RapidOCRAPI 的数字 key 下 `rec_txt` 按数字顺序拼接为原文。
- 也支持自建适配层的明确响应 `{"text":"识别原文"}`。
- 其他响应结构或空结果会明确报错，不将错误对象当成识别原文。
- OCR 服务可配置独立 Bearer 密钥；使用本地 OCR 时不会调用该服务。

