# M19_X6：音量上进入 Recovery 的 LK 修复 r1

仅适用于本仓库核对过的 M19_X6 / MT6580。输入必须是 393216 字节的完整原 LK 分区，SHA-256 为 `202e84b307faf6712b70e7d5bb3c4fee7bd1410439f4cd7b324a94dcf3b59f71`。不能用于其他设备或不同 LK。

## 行为与改动

开机进入 LK 正常启动路径时，检测硬件键 1（本机音量上）。按住则选择 Recovery，启动现有 recovery 分区中的 TWRP；电源键用于开机。操作时从关机状态按住音量上，再按电源，出现首屏后松开电源，进入 TWRP 后松开音量上，避免持续长按电源触发硬复位。

仅替换镜像文件偏移 `0x1ec4` 起的 30 字节，即三条按键配置日志。MTK 头、payload 大小、分区长度、其余代码及尾部填充全部不变。原有 RTC、BCB、preloader 显式请求优先级保留；无按键普通启动和无按键充电启动保持原流程。补丁经相对 GOT 位置定位 `g_boot_mode`，不固定其运行时绝对地址。

这不是重新编译其他型号的 LK，也不包含 Recovery 镜像、preloader、GPT、para、userdata 或设备授权记录。构建工具不连接设备、不自动刷写或重启。

## 文件

- `LK-M19X6-volup-recovery-r1.img`：候选 LK，SHA-256 `fcfae5cce7654f062d54ae99395a6fe4d348742754e256d2b2f68dd21edcb9d1`。
- `LK-M19X6-stock-rollback.img`：原 LK，完整哈希为上述 `202e84…`，只用于回退。
- `manifest.json`：镜像大小、哈希、原/新机器码、差异边界。
- `OFFLINE-VALIDATION.json`：独立汇编比较及实际候选文件的离线仿真记录。
- `SHA256SUMS.txt`：附件校验。

源码构建：

```powershell
python scripts/build_lk_recovery_keys.py --source-lk 本人原lk.img --output-dir 新输出目录
# 在安装了 Unicorn、Keystone、Capstone 的独立分析环境中：
python scripts/check_lk_recovery_keys.py --lk 本人原lk.img --candidate 新输出目录/LK-M19X6-volup-recovery-r1.img --output 新输出目录/OFFLINE-VALIDATION.json
```

4 项主机构建边界测试通过；候选机器码与 Keystone 独立汇编完全一致，实际候选文件逐字节核对后，102 次离线 ARM 仿真通过。2026-12-07 主 LK 写入并完整读回校验后，设备正常进入 Android，ADB 恢复，Apps2SD 挂载状态为 ready，15 个译笔数据库与偏好文件逐字节未变。2026-12-08 用户反馈“lk完全可以用”；本次发布时设备未连接，无法独立核对用户操作的按键过程。验证记录区分用户反馈与直接观测。

## 验证顺序和回退

首次仅修改主 `lk`（本机 `/dev/block/mmcblk0p6`），保留 `lk2`（p7）原样。两个分区都存在不等于自动回退已验证；不能把它作为无需 BROM 备份的理由。

写入前重新核对 GPT、p6/p7 的大小和原哈希，以及当次备份。写后读回并核对候选哈希、LK2 原哈希。先不按任何音量键普通重启，验证 Android、ADB 和 ROM 所有的 Apps2SD 挂载；再做关机按键测试。自动救砖模块有三分钟启动计数清理窗口，普通启动后应等其清理完，再开始下一轮测试，不反复强制复位。

ADB 仍可用时，可在明确核对的目标上恢复原 LK 并读回校验。若必须使用 BROM，本机主 LK 在 eMMC user 区偏移 `0x1cc0000`、长度 `0x60000`；原镜像必须先与 `202e84…` 完整哈希匹配。只恢复此分区，不写 boot0/boot1、不 Format、不修改 GPT，不通过关闭验签来掩盖启动失败。

## 校验链复核

在当前 LK 的启动代码中，`0x13bb8` 对应 logo 检查门控（策略字段 `+0x14`），`0x283a8` 的镜像验签路径按配置检查 cust1/cust2、boot 或 recovery；未发现这些启动路径重新读取 LK 分区来校验自身。`boot_chk_2nd_loader` 的打印不代表 LK 正在执行自校验。

上一级 preloader 是否接受修改后的 LK 是另一层问题。同设备既有 BROM 记录为 `SBC=false`；`SLA/DAA=false` 是下载认证状态，不能代替启动验签结论。原 LK 使用 512 字节 MTK 头，payload 后全为零，没有在此次补丁中删除或重算签名尾部。补丁不改变安全策略；主 LK 写入后普通启动已成功，未独立确定 preloader 是否可能选择了原样保留的 LK2。
