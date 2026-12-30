# 本机 Recovery 按键与模块禁用（2026-12-07）

当前 recovery 分区 SHA-256 为 `98ac5051b00c5f8194973dad4f23ae11119899a7c99a2cfc037718030331a4ee`，仍与原先核对过的 TWRP 3.2.1-0 一致。lk/lk2 都是 `202e84b307faf6712b70e7d5bb3c4fee7bd1410439f4cd7b324a94dcf3b59f71`，本次 ROM 修复没有改写它们。

对这份 LK 的 Thumb 代码检查发现，`boot_mode_select`（镜像去除 0x200 字节头后偏移 `0x1c5c`）保留了 RTC/启动命令的 Recovery 判断，也打印 factory/menu/recovery key 配置，但正常路径没有执行对应的按键检测循环，随后进入充电判断和正常启动。镜像里存在菜单文字，不能证明菜单入口被实际调用。因此不能按其他 MTK 手机的通用组合，保证音量上/下加电源能进入本机 TWRP。

这次设备报告 `ro.boot.bootreason=wdt_by_pass_pwk`。结合长按时黑屏后回第一屏的现象，证据符合电源组合触发硬复位，不能据此认定 TWRP 损坏。Android 当前确实能看到音量上、音量下和电源键的输入能力；Android 输入驱动与 LK 的按键入口是不同阶段。

系统和 ADB 可用时，使用明确的重启目标：

```powershell
adb reboot recovery
```

设备本机 Root 终端也可执行 `su -c 'reboot recovery'`。本次没有为了验证按键反复强制断电，也没有修改高风险的 LK/preloader。

## 为什么所有模块会被关掉

Magisk 30.6 的[官方 FAQ](https://github.com/topjohnwu/Magisk/blob/v30.6/docs/faq.md)明确记录：在启动动画之前按住音量下，可能进入 Magisk 安全模式，给模块创建 disable 标记。继续按到系统启动还可能同时触发 Android 安全模式。

本机另装了第三方 `Automatic_brick_rescue`。它按短时间启动次数和三分钟启动超时禁用模块；快速尝试按键重启也会增加计数。这次救砖总计数由 1 增到 3，全局 `service.d` 的 Wi-Fi 恢复辅助脚本权限变成 000，与该救砖脚本中的命令一致。当前启动的 Magisk 日志显示模块正常加载，无法仅凭这份当前日志断定此前每次禁用都由哪一种机制触发。

必要存储不能依赖可选模块是否启用。[Apps2SD ROM 门控](apps2sd-external-mount.md)已将 p3 的校验挂载移到应用扫描之前，保留 Magisk 对其他模块的安全模式处理。
