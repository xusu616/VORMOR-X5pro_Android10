# 本机 Recovery 按键与模块禁用（2026-12-07）

当前 recovery 分区 SHA-256 为 `98ac5051b00c5f8194973dad4f23ae11119899a7c99a2cfc037718030331a4ee`，仍与原先核对过的 TWRP 3.2.1-0 一致。lk/lk2 都是 `202e84b307faf6712b70e7d5bb3c4fee7bd1410439f4cd7b324a94dcf3b59f71`，本次 ROM 修复没有改写它们。

对这份 LK 的 Thumb 代码检查发现，`boot_mode_select`（镜像去除 0x200 字节头后偏移 `0x1c5c`）保留了 RTC/启动命令的 Recovery 判断，也打印 factory/menu/recovery key 配置，但正常路径没有执行对应的按键检测循环，随后进入充电判断和正常启动。镜像里存在菜单文字，不能证明菜单入口被实际调用。因此不能按其他 MTK 手机的通用组合，保证音量上/下加电源能进入本机 TWRP。

这次设备报告 `ro.boot.bootreason=wdt_by_pass_pwk`。结合长按时黑屏后回第一屏的现象，证据符合电源组合触发硬复位，不能据此认定 TWRP 损坏。Android 当前确实能看到音量上、音量下和电源键的输入能力；Android 输入驱动与 LK 的按键入口是不同阶段。

系统和 ADB 可用时，使用明确的重启目标：

```powershell
adb reboot recovery
```

设备本机 Root 终端也可执行 `su -c 'reboot recovery'`。本次没有为了验证按键反复强制断电，也没有修改高风险的 LK/preloader。

## LK 进一步复核：音量键入口缺失的位置

2026-12-07 再次只读提取当前 `lk` 和 `lk2`，二者均为 393216 字节，SHA-256 与 2026-11-28 的原备份相同。此次 Android 10、boot 和 Magisk 修复没有造成 LK 内容变化。

IDA 使用从同一镜像构造的分析 ELF，链接基址为 `0x81e00000`。ELF 仅方便分析，不能用于刷机。以下偏移均相对于去掉 512 字节 MTK 头后的 LK payload；函数名根据机器码行为与参考源码标注，不是镜像自带的调试符号。

| 位置 | 机器码证据 |
| --- | --- |
| `boot_mode_select`，`0x1c5c` | 正常分支处理 preloader、RTC、BCB 后打印三条按键配置，直接进入充电/正常启动判断，没有音量键检测循环，也没有调用 `mtk_detect_key`。 |
| `mtk_detect_key`，`0x3788` | 真实按键读取函数仍在，键 0/1 使用 `0x10002004` 的低有效位；键 8 另走 PMIC 电源键读取。 |
| `0x1cc4` 至 `0x1ce2`（不含后者） | 30 字节只负责打印 factory、boot-menu、recovery 的键号，分别为 0、1、1。 |
| `0x1ce2` | 随即调用充电检测，未执行 Recovery 按键判定。 |
| `0x15598` | 接受 preloader 提供的特殊启动模式，其中包括 Recovery（2）；因此本检查不能排除 preloader 本身另有特定按键入口。 |
| `0xa838` / `0x155f4` | RTC Recovery、BCB `boot-recovery` 路径仍能选择模式 2，解释了系统重启或 para 请求仍能进入 TWRP。 |

对全部 `mtk_detect_key` 直接调用交叉引用继续追踪，只找到 `0x1c58c`、`0x1c6e4` 两个 Fastboot 解锁/上锁确认函数中的四个调用。不能把它们误认为正常开机的按键检测，分析过程中没有执行这些命令。`0x1c290` 虽然会绘制启动菜单文字，但函数本身不轮询键、不选择 Recovery。

设备运行时 DT 的 `keypad@10002000` 也完成核对：

| 硬件键 | DT 中 Linux 键码 | 系统键布局 | 启动用途配置 |
| --- | --- | --- | --- |
| 0 | 114 | `VOLUME_DOWN` | factory key = 0 |
| 1 | 115 | `VOLUME_UP` | recovery key = 1 |
| 8 | PMIC 电源键路径 | 电源键 | power key = 8 |

因此音量上与 Recovery 的键号相符；当前证据指向 LK 启动检测逻辑缺失，不能归因于 TWRP 镜像丢失、键号对调或刚改过的 Magisk 模块。参考 [MT6580 boot_mode.c](https://github.com/Ultimate-1/lk_mt6580/blob/master/platform/mt6580/boot_mode.c) 和 [mtk_key.c](https://github.com/Ultimate-1/lk_mt6580/blob/master/platform/mt6580/mtk_key.c) 用于对照函数行为，不代表已获得本机精确版本的厂商源码。

### 仅在内存中验证的候选修复

候选方案在镜像文件偏移 `0x1ec4` 的 30 字节日志区域中，调用原有 `mtk_detect_key(1)`：音量上按住时，经位置无关的 GOT 寻址将 `g_boot_mode` 设为 Recovery（2）并返回；未按住时进入原充电判断。更早的 RTC、BCB、preloader 显式启动请求优先级保留。没有增加刷写、解锁、擦除或改变分区表的逻辑。

[`scripts/check_lk_recovery_keys.py`](../scripts/check_lk_recovery_keys.py) 只读输入固定哈希的原 LK，在 Unicorn 中执行原函数及内存候选，输出 JSON，不生成修改后的镜像，不访问 ADB 或 USB。17 个情形 × 原版/候选 × 3 个加载地址，共 102 次仿真通过，包括：

- 原版在无按键、音量上、音量下、双音量键情况下均不调用键检测，保持正常模式。
- 候选在普通启动时按音量上选择 Recovery；未按键保持正常启动，单按音量下不进入 Recovery。
- 无按键的充电启动保持充电模式；RTC/BCB Recovery、RTC Fastboot 和 preloader 指定的模式均保留。
- 原版与候选均保持栈及调用约定要求的寄存器；候选在三个地址下均正确寻址。

仿真将 PMIC、RTC、BCB、preloader 结果作为外部输入；真正执行了原按键函数对虚拟低有效键盘寄存器的读取。它不验证物理按键时序、preloader 的处理、早期键盘硬件初始化或实机启动验签。**本次没有刷写 LK，也没有重启或进行冷启动验收；不能据此声称按键入口已在真机修复。**

如需复核，在独立 Python 环境准备 `unicorn==2.1.4`、`keystone-engine==0.9.2`、`capstone==5.0.7`，然后执行：

```powershell
python scripts/check_lk_recovery_keys.py --lk 本人只读提取的原lk.img --output 新建的仿真报告.json
```

## 为什么所有模块会被关掉

Magisk 30.6 的[官方 FAQ](https://github.com/topjohnwu/Magisk/blob/v30.6/docs/faq.md)明确记录：在启动动画之前按住音量下，可能进入 Magisk 安全模式，给模块创建 disable 标记。继续按到系统启动还可能同时触发 Android 安全模式。

本机另装了第三方 `Automatic_brick_rescue`。它按短时间启动次数和三分钟启动超时禁用模块；快速尝试按键重启也会增加计数。这次救砖总计数由 1 增到 3，全局 `service.d` 的 Wi-Fi 恢复辅助脚本权限变成 000，与该救砖脚本中的命令一致。当前启动的 Magisk 日志显示模块正常加载，无法仅凭这份当前日志断定此前每次禁用都由哪一种机制触发。

必要存储不能依赖可选模块是否启用。[Apps2SD ROM 门控](apps2sd-external-mount.md)已将 p3 的校验挂载移到应用扫描之前，保留 Magisk 对其他模块的安全模式处理。
