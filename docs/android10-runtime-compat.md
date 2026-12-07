# Android 10 启动兼容修复（2026-12-07）

本项目沿用原厂 API 27 init，并运行 Android 10 用户空间。以下修复已基于正在使用的 boot 和 system 在 M19_X6 真机正常重启验证。r3 的公开 builder 镜像已直接写入本机，并核对整个 boot 分区 SHA，验证了动态设备身份和独立 Apps2SD 存储门控。早期 r1/r2 公共重建镜像仅完成主机比较，对应修复另在设备原 boot 上验证。版本与校验值见 [boot 发布说明](release-boot-fixes-20261207.md)。

## USB 调试授权

原 `/init.usb.rc` 声明 `socket adbd stream 660 system system`，Android 10 的 `AdbDebuggingManager` 连接该 socket 时使用 `SOCKET_SEQPACKET`。两端类型不一致导致 `Protocol wrong type for socket`，授权窗口无法出现。

修复仅将 `stream` 改为 `seqpacket`。已用独立新公钥验证实际授权窗口和授权后的 shell 连接，再移除测试公钥，保留原电脑公钥。无需清空授权记录。旧 Release 的 boot 仍包含原配置，重建时需使用本次配置。

## gpu 与 llkd 服务账号

`SurfaceFlinger` 在修复前后均报告 `GLES: ARM, Mali-400 MP`，使用硬件渲染。独立的 `gpu` 系统服务启动失败，不能据此判断系统采用软件渲染。

原厂 init 的静态账号表缺少 Android 10 新增的 `gpu_service` 和 `llkd`，解析后得到无效 ID。服务因此在进入 main 之前反复出现 `setuid/setgid ... Invalid argument` 并退出。现代 shell 能解析账号名，也不能证明旧 PID 1 支持这些名字。

system builder 对三个原始 RC 执行严格锚点替换：

| 文件 | 账号修复 |
| --- | --- |
| `/system/etc/init/gpuservice.rc` | `user 1072`，保留 `group graphics` |
| `/system/etc/init/llkd.rc` | `user 1070`、`group 1070 readproc` |
| `/system/etc/init/llkd-debuggable.rc` | 同上 |

服务的 capabilities、触发条件和其他选项保持原有配置。真机重启后两个进程均由 PID 1 管理，gpu UID 为 1072、llkd UID/GID 为 1070，Binder `gpu` 可用，原账号错误消失。`dumpsys gpu` 的可更新 Game Driver 不支持提示符合旧 Mali 驱动能力。

设备当前 `llk.enable=false`、`khungtask.enable=false`。llkd 进程启动成功不等于已启用锁死检测，本次未开启 watchdog/panic，也未进行破坏性的锁死测试。

## Cgroup 注册表

旧 init 已挂载 `cpu`、`cpuacct`、`memory`，但没有 Android 10 的 `CgroupSetup()`，未生成 `/dev/cgroup_info/cgroup.rc`。Android 10 `libprocessgroup` 的读取结果按进程缓存，因此晚于 APEX/zygote 再创建文件不能修正既有进程的缓存。

ramdisk 新增静态 ARMv7 程序 `android10-cgroup-compat`，在第一个 APEX 进程之前执行。它读取固定的 Android 10 描述模板，检查实际 `/proc/mounts`，按 AOSP ABI 生成注册表，再由 init 设置 SELinux 标签。模板包含 7 个描述项，只有实际挂载的 controller 设置 mounted 位。已有不同内容的注册表会明确报错，避免替换其他初始化者已发布、被进程映射的文件。

该程序不重新挂载 controller，不移动任务，不修改调度策略。它在 APEX、ART/JVM 可用之前执行，因此使用 NDK 静态 C 程序。新增 Android 应用代码仍默认使用 Kotlin。

本机内核没有 `cpuset`、`blkio`、`schedtune`、cgroup v2，注册表如实标记为未挂载。相关功能不能通过补目录或伪造成功恢复，需要匹配的内核支持。旧内核另有 memory hierarchy 警告，本次未改变其资源统计策略。

### 重建 helper

使用 Android NDK `28.2.13676358`，Windows x86_64 host，目标 ARMv7 API 29：

```powershell
python .\scripts\build_cgroup_compat.py --ndk "$env:LOCALAPPDATA/Android/Sdk/ndk/28.2.13676358" --output-dir D:\a10-cgroup-build
```

输出包括 helper、描述模板、SHA-256 manifest。将两个输出与 `configs/ramdisk/` 中固定文件核对。更换工具链或源码后需相应更新 `configs/overlay.json` 的哈希，boot builder 会拒绝不匹配的输入。

| 文件 | SHA-256 |
| --- | --- |
| `android10-cgroup-compat` | `1f79778c6b9b3ee2c3dc98baec78c26ff6a3e53fa2b14ff16108daa8948a3909` |
| `android10-cgroups.bin` | `00746de138092688e3baca26059a369cb4c2fe28d7d5a2b05093a8dc843345da` |
| `configs/compat/cgroups.json` | `933c1723dac793a201e17e17c068f4d264dcd300e69cc42e4a856571ff5b1ad5` |

模板来自本项目固定 PHH Android 10 system 的 `/etc/cgroups.json`。格式依据 AOSP Android 10 的 [CgroupController](https://github.com/aosp-mirror/platform_system_core/blob/android10-release/libprocessgroup/cgrouprc_format/include/processgroup/format/cgroup_controller.h)、[CgroupFile](https://github.com/aosp-mirror/platform_system_core/blob/android10-release/libprocessgroup/cgrouprc_format/include/processgroup/format/cgroup_file.h) 和 [注册表生成逻辑](https://github.com/aosp-mirror/platform_system_core/blob/android10-release/libprocessgroup/setup/cgroup_map_write.cpp)。描述头为两个 uint32，单项为 56 字节；整个模板 400 字节。

### 验证范围

电脑端 Python 测试覆盖原始账号锚点、配置哈希、调用顺序、二进制模板 ABI 和公开源码打包。真机验证 helper 在 APEX 前以状态 0 退出，系统库可读取全部 7 项，cpu/cpuacct/memory 为 mounted，原 `CgroupMap::LoadRcFile` 错误消失。保留了原 ADB 授权和 Magisk-only 模块禁用状态，并检查 Apps2SD p3、扫描翻译应用版本和数据库。

## 可选 Wi-Fi 提示模块

`modules/m19x6-wifi-validation-off` 提供关闭 Android 联网验证提示的可选模块，包含原值备份和停用/移除恢复流程，详见其 README。它尚未在本次真机安装，不能将主机测试等同于提示消失的实机验证。

原 boot、设备专有存储身份、授权文件和应用数据均只保存在私有审计目录，不进入公开源码或构建附件。
