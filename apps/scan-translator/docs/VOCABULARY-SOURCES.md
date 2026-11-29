# 分级词库来源与复现

## 当前核验状态

2026-11-29 已通过公开 GitHub API/raw 下载并转换五份词库，固定来源 commit 为 [`3992bcb94c800a2fd38a9fd6ff95b2353e755363`](https://github.com/kajweb/dict/commit/3992bcb94c800a2fd38a9fd6ff95b2353e755363)。所有原 ZIP 的 Git blob SHA-1 与该 commit 的完整 tree 匹配；原 ZIP、其唯一 JSON 成员、转换产物均记录 SHA-256。26 项离线回归测试通过，随后完整产物的 hash 核验通过。五份产物也通过实际 Release 编译的 Kotlin 解析器及批次校验。

五份文件随后部署至本机真实 SD p3 的 `/data/sdext2/data/xusu616.vormor.scantranslate/files/vocabulary-packs/20261129`，完整读回与主机文件一致。按用户要求通过正式应用导入初中、高中：初中新增 1418 词和 52 题，高中新增 2262 词、保留 1403 个重复词，最终 3680 词和 52 题。初中所有原词字段及题目在高中导入后完全保留；两包联合词集合、题干、选项、答案、解析和题目 hash 与实际数据库一致，SQLite 完整性与外键检查通过。其它三包只部署文件，未导入真实词库。

下载目的目录为 `D:\ROM-work\VORMOR-X5pro\vocabulary-packs-20261129`，可导入文件位于其 `packs\` 子目录。五个包合计 11,719 个包内去重词条、488 道明确源题、1,669,042 字节；不同包之间仍可能存在同一个单词，由应用导入时去重并保留已有复习进度。

## Primary 来源与选择范围

选定公开仓库：[kajweb/dict](https://github.com/kajweb/dict)。该 commit 没有明确数据分发许可，因此这里不把“公开仓库”写成“数据获准开源分发”。脚本默认使用上面已核验的完整 commit，通过 API 获取该 commit 的完整 Git tree，按书目标识查找唯一 `book/*_<bookId>.zip`；仅下载选中的 12 个 ZIP、顶层 README、bookLists 和存在的许可文件，不抓取整个仓库。每个 ZIP 必须只有一个与所选书目标识同名的 JSON 成员，仅读取该成员，拒绝额外成员、链接、加密和超限数据。

| 输出文件 | 所选源 JSON 成员 | 范围说明 | 去重后词数 | 明确源题数 | UTF-8 字节数 |
| --- | --- | --- | --- | --- | --- |
| `packs/elementary-pep.json` | `PEPXiaoXue3_1.json` 至 `PEPXiaoXue6_2.json`，共 8 个 | 人教版三至六年级上下册汇总 | 819 | 0 | 72,245 |
| `packs/junior-high.json` | `ChuZhong_2.json` | 初中英语词汇（正序版） | 1418 | 52 | 243,101 |
| `packs/senior-high.json` | `GaoZhong_2.json` | 高中英语词汇（正序版） | 3665 | 0 | 513,933 |
| `packs/cet4.json` | `CET4_2.json` | 四级英语词汇（正序版） | 3739 | 215 | 507,445 |
| `packs/cet6.json` | `CET6_2.json` | 六级英语词汇 | 2078 | 221 | 332,318 |

小学八册原始词条合计 849 条，包内去重后 819 条；初中由 1420 词／55 题去重为 1418 词／52 题，高中由 3668 词去重为 3665 词。小学与高中源文件没有 `exam` 题目，输出空题目列表；没有补造题目。版本与教材范围来自当时的源目录，不宣称涵盖所有教材版本或等同当前考试大纲。

| 转换产物 | SHA-256 |
| --- | --- |
| `elementary-pep.json` | `8664ba7b338e03202106fdee26d921ca6e37eab30e7c192080f92947858c7a07` |
| `junior-high.json` | `2ae28ae416f8ca331f17664ce9a9118e6a1cc4b11c89309cc948be2d76b1a20c` |
| `senior-high.json` | `4912bfdef17e159a7a546d3a34c6a9a51b35a8a3a209cca6a790745b3c207843` |
| `cet4.json` | `b2df0143969a4df693f9ec6fd515b4bfc89d449c0b7d9d7268b4ebef2031fe87` |
| `cet6.json` | `e61741b5401411de314dd5689128a14d7e81d9a2bc12e101778a2a6ad0c34fff` |

原 ZIP 在该 commit 下的精确路径和 SHA-256 如下。每个 JSON 成员的路径、原始字节数、SHA-256 与原 ZIP 的 Git blob SHA-1 全部在 `provenance.json` 的 `sources` 中，不混入导入主体：

| 原文件路径 | ZIP SHA-256 |
| --- | --- |
| `book/1521164661774_PEPXiaoXue3_1.zip` | `8987ffc4ca37ab8260737bdd7cb213fe1227528f28103d4b58cb6466d14ee30a` |
| `book/1521164656604_PEPXiaoXue3_2.zip` | `3d5182e02e5ea9cbe847dee0bec0e1b0a9c4d443ce1826150c326e02d1afe2a6` |
| `book/1521164677447_PEPXiaoXue4_1.zip` | `26262e5b1060a33b21ddd3d22eb1561bade008069d1ff5939edfec66591e8a21` |
| `book/1521164663086_PEPXiaoXue4_2.zip` | `1e3e53ac3c0b259931c8e8cf775bd86bf51f5a421533bfa60db180ac24775109` |
| `book/1530101080610_PEPXiaoXue5_1.zip` | `729588a4cc1c3500e0bdca0da6bfe194a1b4434b66021a65a9900d9722786356` |
| `book/1530101073491_PEPXiaoXue5_2.zip` | `671001a23a7455145d629dbf84c2943333bd0b5f2d0497ff1f085733a5404320` |
| `book/1530101075331_PEPXiaoXue6_1.zip` | `d38ff9df8f5457d318899d91d11cc626c2cf462e27c0cba83b940ce68612e5e8` |
| `book/1521164632445_PEPXiaoXue6_2.zip` | `7655c423aaa3f98ec61a6e6570e5aca984248e38bc97fbc2a35c8c8139227ea7` |
| `book/1521164647926_ChuZhong_2.zip` | `c5592e9ba0dcdd968227b0f2e647916d5136152b3c2f54488ec3adcced6560c9` |
| `book/1521164675301_GaoZhong_2.zip` | `c0dd892757d32ec0ec78d2e094a7bf34ad3f043f7154ab8247cc865c64bd0d96` |
| `book/1521164635506_CET4_2.zip` | `ca6661bcaac6330f64054283974b199b378950b755f57c7573e4a06541b07b82` |
| `book/1524052554766_CET6_2.zip` | `fe12c5a331510e86da4a187a829d9d72e2785588e60ce45d830f349c30fc3866` |

缺文件、多个同标识文件、tree 被截断，均停止而不随意选源。来源目录 [`bookLists.txt`](https://github.com/kajweb/dict/blob/3992bcb94c800a2fd38a9fd6ff95b2353e755363/bookLists.txt) 将 PEP 八册标为“人教版教材”，初中、高中、四级和六级标为“有道词典”；[`README.md`](https://github.com/kajweb/dict/blob/3992bcb94c800a2fd38a9fd6ff95b2353e755363/README.md) 也列出对应原始下载地址。它们的 SHA-256 分别为 `c0a8c1bbf352d2381d6dac335b4cada22b3a38c573627ff4186fe3e19fee450f`、`8f120c67e13596ea4c34cb2fec15b160c43812f662999c96602959e18f712954`。

[Qwerty Learner](https://github.com/RealKai42/qwerty-learner) 是另一项候选公开项目。本次没有使用其数据或核验其许可；已经从上述固定来源完成所需范围，因此没有追加下载。

## 词条与题目的转换规则

导入 JSON 根对象仅包含 `title` 和 `words`；源地址、许可、hash 等全部存放在独立 sidecar，避免触发应用导入器对未知字段的拒绝。主体结构为：

```json
{
  "title": "词表标题",
  "words": [
    {
      "word": "单词",
      "meaning": "原来源的中文释义",
      "questions": []
    }
  ]
}
```

- `word` 取源 `headWord`；中文释义取 `content.word.content.trans[].tranCn`，保留源词性 `pos`。不调用 AI 翻译或补词。
- 只转换源 `content.word.content.exam[]` 中明确存在的题干、选项和正确答案。选项按来源顺序保留；源 `rightIndex` 必须匹配一个实际 `choiceIndex`，再转换为从 0 开始的 `answerIndex`。不直接把来源答案数字减一。
- 源题必须有明确答案，2 至 8 个非空且不重复的选项；原解析 `answer.explain` 原样保留。无 `exam` 的词条输出空 `questions`。例句、同义词或词义不会被改造成选择题。
- 来源格式错误、答案不存在、答案对应不上选项，直接中止，不猜答案、不静默丢题、不生成补充题。离线测试使用的占位数据只测试字段转换，不是学习题库，也不会进入下载产物。
- 同一个包内按单词忽略大小写去重，保留首先出现的拼写；合并不重复的源释义与源题目。不同包分别保存，导入时由应用保留已有单词及复习进度。
- 每个包最多 50,000 个词条、200,000 道题、每词最多 100 题，题干最多 4096 个 UTF-16 字符、选项最多 2048、解析最多 8192。转换器的单词限制为 128 个 UTF-16 字符，兼容现有导入限制。最终 UTF-8 JSON 必须严格小于 16 MiB。

这些选择题用于辅助复习其所属单词；它们不是与单词复习脱离的考试题库。题目及答案是否准确仍取决于原来源，应保留来源记录以便检查。

## 复现命令

在 Windows PowerShell 中执行。命令不会操作 ADB、设备、应用数据库、用户设置或云服务：

```powershell
& "D:\py3.14amd64\python.exe" `
  "F:\ROMbackUp\VORMOR-X5pro\apps\scan-translator\tools\fetch-vocabulary-packs.py" `
  --output "D:\ROM-work\VORMOR-X5pro\vocabulary-packs-20261129"
```

如果需要使用已经选定的 HTTP(S) 代理，可显式增加 `--proxy "http://127.0.0.1:端口"`。脚本不修改系统网络配置，不自动轮换代理，不关闭 TLS 证书校验，也不自动重试失败请求。

脚本默认 commit 已固定为本次核验值。也可显式指定这个值，使用新目录精确复现：

```powershell
& "D:\py3.14amd64\python.exe" `
  "F:\ROMbackUp\VORMOR-X5pro\apps\scan-translator\tools\fetch-vocabulary-packs.py" `
  --output "D:\ROM-work\VORMOR-X5pro\vocabulary-packs-reproduced" `
  --commit "3992bcb94c800a2fd38a9fd6ff95b2353e755363"
```

重复执行已完成目录时，脚本只核对每份已记录文件的字节数和 SHA-256，全部一致才报告已有产物有效；不会联网重取或覆盖。文件发生变化则停止，不修复或删除用户内容。失败阶段留在明确命名的 `.vocabulary-stage-*` 目录中；重新执行是一次显式新尝试，使用新临时目录。

成功时的目录结构：

```text
vocabulary-packs-20261129/
  packs/                    # 仅这些 .json 用于应用导入
  sources/                  # 固定 commit 的原文件和许可证据
  metadata/                 # 仓库信息、commit 和完整 tree 的 API 响应
  provenance.json           # commit、路径、hash、词数、题数、许可状态
```

本页统计来自真实 `provenance.json`，不是离线占位测试的数字。失败的早期尝试仍保留在 `.vocabulary-stage-*`，不属于最终导入产物。

## 许可与 Release 边界

该固定 commit 的完整 tree 中没有 LICENSE/COPYING 文件，GitHub 仓库 API 的 `license` 为 `null`；README 和 bookLists 提供来源说明，没有给出覆盖这批教材词表、词典释义和原题目的明确分发授权。数据许可状态为未确认。即使后续仓库添加 MIT 或其他软件许可，也需要分别判断词典数据、教材词表和原题目的权利来源；仓库软件许可不能自动证明转载数据获得相同授权。

脚本始终记录 `redistributionAllowedByThisAudit: false`。用户可将明确目的的下载文件用于自己的设备；本项目 Release 只附带工具、说明和离线测试，不附带下载的词表、原题库或 `sources/` 数据。只有另行取得明确且覆盖对应数据的分发授权，才能重新评估分发范围。

引用草稿，具体文件与 hash 从上述表格或本地 sidecar 选择：

> 词库来源：kajweb/dict，commit `3992bcb94c800a2fd38a9fd6ff95b2353e755363`，原文件 `<provenance.sources[].path>`，SHA-256 `<provenance.sources[].sha256>`。目录标注的上游来源为人教版教材／有道词典。通过本项目 fetch-vocabulary-packs.py 转换，中文释义、题干、选项、答案和解析均取自原来源；未生成题目。数据许可：未确认明确分发授权。下载用途：用户个人设备导入；未随项目 Release 分发。

## 离线检查

```powershell
& "D:\py3.14amd64\python.exe" -m unittest discover `
  -s "F:\ROMbackUp\VORMOR-X5pro\apps\scan-translator\tools" `
  -p "test_vocabulary_packs.py" -v
```

26 项测试覆盖 NDJSON／JSON 数组、UTF-8、明确答案映射、缺失或错误答案拒绝、重复字段拒绝、去重、单词及文件大小上限、Git blob 校验、ZIP 唯一成员及链接约束、来源路径约束、已有文件保护，以及完整的模拟下载／sidecar／发布流程。离线测试不联网或操作设备；实际来源另经上述公开 GET、Git blob 和产物 hash 核验。应用侧的真实导入、数据保留和独立测试包选择题复习验证见 [0.3.1 发布说明](releases/0.3.1.md)。

## 2026-11-29 考研词库增补

沿用同一已核验 commit `3992bcb94c800a2fd38a9fd6ff95b2353e755363`，新增 `packs/postgraduate.json`，书目标识 `KaoYan_2`、标题“考研英语 · KaoYan_2”。原目录标注来源为有道词典，版本 2；源档案为 `book/1521164654696_KaoYan_2.zip`，仅含 `KaoYan_2.json`。原始 **4,533** 词，转换后仍为 **4,533** 词，**0 道来源选择题**；此包提供词条卡片复习，不会为了题库补造题目，也不宣称等同当前考研考试大纲。

| 文件 | 字节数 | SHA-256 |
| --- | --- | --- |
| 原 ZIP | 2,431,155 | `8f0670da980d55aee3e63a140633d33f78df04738ad18dbc6cfd552b63da0a5d` |
| 唯一 JSON 成员 | 8,658,568 | `cb8e990d6532a5b027cf72fcdc371ba242daffad92ce85bb67022c5702854951` |
| `packs/postgraduate.json` | 623,751 | `258bad6b854bb400b8720a51872647d0f481e8afba7a508e5e5ae0883d7774e3` |

ZIP 的 Git blob SHA-1 为 `6190015ba33078e19134194325125c79fb37bbb7`，与同一 commit 的完整 tree 相符。来源、许可状态和每一层哈希仍存放在独立 `provenance.json`，不加入导入 JSON 根对象。固定 commit 没有覆盖数据的明确分发授权；本次只为用户设备准备词表，APK/Release 不包含第三方词表数据。

下载工具现默认准备六包，也可只下载考研一包：

```powershell
python .\tools\fetch-vocabulary-packs.py `
  --output "D:\scan-vocabulary-postgraduate" `
  --pack postgraduate.json
```

`--pack` 可以重复指定多包。目的目录应是新的专用目录；已有五包目录若缺少所选考研包，会明确提示选择新目录，保留已有文件并停止，不会把五包核验成功误报成六包准备完成。换到 SD 后仍使用相同标题和内容，以保持词库身份；词库管理按文件内容和标题识别来源，移动文件路径不会创建新来源。

导入时重复词保留已有释义、复习计数和遗忘计数；增加对应来源关联即可。2026-11-29 本机已实际导入考研包，关联 4,533 词，新增 2,255 个词条，联合为 5,935 词、52 道已有选择题。逐行核对原数据库五张表：原 3,680 词、52 题、已有来源关联、词库开关、释义和全部复习评分保持；配置密文哈希也保持一致。

新增脚本回归覆盖按 `KaoYan_2` 选择考研源、拒绝空/未知包名、拒绝将旧五包目录视为已含考研，以及更新的六包完整流水线；本次 29 项离线测试通过。
