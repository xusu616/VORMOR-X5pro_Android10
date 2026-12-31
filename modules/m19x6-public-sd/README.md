# M19_X6 Android 10 公开 SD 卡

内置存储版 boot 的 `fstab` 缺少外置 SD 控制器。这个 Magisk 模块让 Android 的 `vold` 管理 p1，系统「文件」可以正常浏览和读写。p3 由原 Apps2SD 模块继续管理。

从 Magisk 本地安装 ZIP，然后重启。模块先确认 p1 是 GPT 卡上的 FAT 分区，并使用只读文件系统检查。卡缺失或检查失败会跳过。检查通过后，模块在 Android 启动完成时临时叠加 `fstab` 并让 `vold` 重读。状态在 `/data/adb/modules/m19x6_public_sd/status.log`。首次或日后插卡均可在关机后插入，再开机完成识别。

卸载或禁用模块后重启即可回退。

在仓库根目录运行 `python scripts/build_public_sd_module.py --output M19X6-Public-SD-1.0.zip` 可以生成安装包。
