# M19_X6 Android 10 boot 修复版本（2026-12-07）

Release 标签为 `android10-boot-fixes-20261207`，同时发布到 GitHub 和 GitLab。三个镜像均为 16 MiB，适用于本项目已验证的 MT6580/M19_X6 vendor、内核、DTB 和 SD loop7 隔离 data 布局。使用前保留本人当前 boot、存储身份和应用数据备份。

| 附件 | 内容 | 验证范围 |
| --- | --- | --- |
| `boot-r1-adb-seqpacket.img` | 修正 USB 调试授权 socket | 公共变体主机构建/完整 CPIO 比较；同一 socket 修复已在设备原 boot 验证真实授权弹窗 |
| `boot-r2-adb-cgroup.img` | r1 + Android 10 Cgroup 注册表 | 公共变体主机构建/完整 CPIO 比较；对应补丁已在设备原 boot 正常重启验证 |
| `boot-r3-adb-cgroup-apps2sd-gate.img` | r2 + ROM 必需存储门控，保留当前 Magisk `PREINITDEVICE=loop7` | 本附件已直接刷入真机，整个 boot 分区 SHA 一致；旧挂载模块禁用时正常启动并挂载 p3 |

当前推荐 r3。r1/r2 保留用于对照排查，不能在旧挂载模块仍禁用时直接回退到它们。它们也不包含本次 r3 对当前 Magisk preinit 配置的保留。

## SHA-256

```text
3e486f7badfaf316a4e4ef27230ea2318dc0af7fd24e4d2fa32f43feb598cc79  boot-r1-adb-seqpacket.img
4da54dcc1beb493a8ea3c37a37d5255f2268c81ca7e1b4a475ceb34159ce715f  boot-r2-adb-cgroup.img
bd7fed3dd1d7f5ac040439d49967b0a652667d90d6c3f256890652af740cf4a8  boot-r3-adb-cgroup-apps2sd-gate.img
```

## r3 的私有存储配置

SD 的 CID、容量、p3 起点/长度、UUID 保存在本人设备 `/data/adb/vormor-storage/identity.conf`，不嵌入公共镜像。目录 root:root 0700，配置文件 root:root 0600。必须先按 [Apps2SD 说明](apps2sd-external-mount.md)完成迁移，再重启验证。没有此目录时，boot 不会自动采用任意一张卡的 p3。

门控在 PackageManager 扫描前完成。身份不匹配或挂载失败进入 Recovery，避免带着缺失的应用存储继续启动。原 userdata、NVRAM 和其他受保护分区保持原只读处理。r3 不绕过 Magisk 对可选模块的安全模式处理。

## system 仍需的独立改动

gpu/llkd 的旧 init 账号问题位于 system 的三个 RC 文件，不会因只刷 boot 自动修复。当前 `scripts/build_port.py system` 会替换这些固定账号名为 Android 10 的数字 ID；本机已应用并验证。详细根因、构建命令和内核 Cgroup 能力限制见 [运行时兼容说明](android10-runtime-compat.md)。Mali-400 硬件渲染在修复前后均正常。

本次未更换 LK、preloader 或 TWRP，音量键入口限制见 [Recovery 按键说明](recovery-buttons.md)。没有把设备授权记录、SD 身份、用户数据或设备专属 boot 备份上传。

## 构建与验收

r3 按 README 的公开 boot builder 从固定基底重建，完整 CPIO、kernel、DTB 比较通过。r2 的配置对应 `a657ea0`；r1 在该版本保留 ADB socket 修复，去掉两个 Cgroup payload，并恢复 `c47ca9d` 的 `init.android10-trial.rc`。两个历史版本的配置摘要均随 `boot-variants-manifest.json` 发布。

77 项电脑端 Python 测试通过。本机 r3 启动后 `mount_owner=rom`、`mount_state=ready`，旧挂载模块禁用，gpu/llkd 正常运行，原电脑 ADB 授权继续有效。经过救砖计数清理窗口后，救砖总计数仍为 3；13 个译笔数据库/偏好文件逐字节一致。
