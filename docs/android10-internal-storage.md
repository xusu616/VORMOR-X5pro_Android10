# M19_X6 Android 10 内置存储

旧版将 Android 10 的 `/data` 和 `/cache` 做成 SD 卡 p1 上的镜像，以保留当时的原厂用户数据。r3 还在启动时为已配置的设备检查并挂载 Apps2SD 的 p3，失败会进入 Recovery。

内置存储版把 `/data` 和 `/cache` 放在 eMMC 上，保留 Magisk 和 r3 已有的 ADB、Cgroup 修正，启动流程不再调用 p3 校验。Apps2SD v1.1 由 Magisk 挂载经身份校验的 p3 到 `/data/sdext2`，没有 SD 卡时跳过。链接到 p3 的应用和数据仍需要原卡，开机所需应用应放在内置存储。

## 刷入前核对

| 用途 | 分区 | 文件系统标签 | 起始扇区 | 扇区数 |
| --- | --- | --- | ---: | ---: |
| `/data` | `/dev/block/mmcblk0p23` | `a10-emmc-data` | 12140544 | 3046400 |
| `/cache` | `/dev/block/mmcblk0p22` | `a10-emmc-cache` | 11911168 | 229376 |

这个 boot 适用于本项目的 M19_X6／MT6580 Android 10 system/vendor，要求上述两个 eMMC 分区已按 Android 10 内置布局准备为 ext4。boot 检查分区位置、大小和文件系统标签；刷入 boot 不会迁移数据。仍使用 SD p1 镜像的设备需要先在 Recovery 备份原 boot、内置 userdata/cache 和 SD 存储，再单独迁移 `/data`。迁移时保留文件所有者、权限、扩展属性和 SELinux 标签。

回退时配套恢复迁移前的 boot 和对应存储布局。旧版从 SD p1 读 `/data` 和 `/cache`，需保留原卡和原镜像。涉及降级或恢复内置旧数据时，先另存迁移后新增的数据。

## 配置可选的 Apps2SD 模块

生成器 ZIP 在电脑上解压运行。查询本机 SD 卡的 CID、整卡扇区数、p3 起点和扇区数，以及该 ext4 分区当前的 UUID，再用这些值生成私有的安装 ZIP。

```powershell
python .\scripts\build_apps2sd_mount_module.py `
  --sd-cid "本机 SD 的 32 位十六进制 CID" `
  --p3-start-sector 起始扇区 --p3-sectors 分区扇区数 `
  --sd-sectors 整卡扇区数 --filesystem-uuid "本机 p3 的 ext4 UUID" `
  --output-dir .\apps2sd-private-module
```

已配置的设备可从 `/data/adb/modules/m19x6_apps2sd_mount/identity.conf` 读取这些值，卡或文件系统更换后应重新查询。先停用 Apps2SD 自己的开机挂载脚本，再通过 Magisk 从本地安装生成的 `M19X6-Apps2SD-identity-mount-v1.1.zip`。生成器需要的值和 ZIP 都留在本机。

## 重建 boot

用 [beta1 Release](https://github.com/xusu616/VORMOR-X5pro_Android10/releases/tag/android10-beta1-20261128) 的 Magisk 基底和 `magiskboot`，运行本仓库的构建器。

```powershell
python .\scripts\build_port.py boot --internal-storage `
  --base-boot .\M19X6-Android81-Magisk30.6-base-boot.img `
  --magiskboot .\magiskboot-windows.exe --output-dir .\build-output\boot-emmc
```
