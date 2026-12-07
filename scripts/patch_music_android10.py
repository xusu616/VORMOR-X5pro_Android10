#!/usr/bin/env python3
"""Patch the stock M19_X6 MusicBspPlus APK decoded with apktool -r."""

import argparse
import hashlib
from pathlib import Path
import re
import xml.etree.ElementTree as ET


SOURCE_SHA = "bd3e657c65ce79517a22b26f17076c8b000e3ca60fac5e5abbab4d188a62547b"
SERVICE = "Lcom/android/music/MediaPlaybackService;"
BUILDER = "Landroid/app/Notification$Builder;"
NOTIFICATION = "Landroid/app/Notification;"
BUILD_NOTIFICATION = f"{SERVICE}->buildPlaybackNotification(Landroid/content/Context;){NOTIFICATION}"
STANDALONE_PACKAGE = "xusu616.vormor.musicq"
STANDALONE_VERSION_CODE = 28
STANDALONE_VERSION_NAME = "8.1.0-a10.1"
ANDROID_NS = "http://schemas.android.com/apk/res/android"
ANDROID = f"{{{ANDROID_NS}}}"

NOTIFICATION_METHOD = """.method static buildPlaybackNotification(Landroid/content/Context;)Landroid/app/Notification;
    .locals 5

    const-string v0, "music_notification_channel"
    const-string v1, "notification"
    invoke-virtual {p0, v1}, Landroid/content/Context;->getSystemService(Ljava/lang/String;)Ljava/lang/Object;
    move-result-object v1
    check-cast v1, Landroid/app/NotificationManager;

    new-instance v2, Landroid/app/NotificationChannel;
    const-string v3, "MUSIC"
    const/4 v4, 0x2  # IMPORTANCE_LOW
    invoke-direct {v2, v0, v3, v4}, Landroid/app/NotificationChannel;-><init>(Ljava/lang/String;Ljava/lang/CharSequence;I)V
    invoke-virtual {v1, v2}, Landroid/app/NotificationManager;->createNotificationChannel(Landroid/app/NotificationChannel;)V

    new-instance v2, Landroid/app/Notification$Builder;
    invoke-direct {v2, p0, v0}, Landroid/app/Notification$Builder;-><init>(Landroid/content/Context;Ljava/lang/String;)V
    const v3, 0x7f02007c  # stat_notify_musicplayer
    invoke-virtual {v2, v3}, Landroid/app/Notification$Builder;->setSmallIcon(I)Landroid/app/Notification$Builder;
    const v3, 0x7f08006b  # application label
    invoke-virtual {p0, v3}, Landroid/content/Context;->getText(I)Ljava/lang/CharSequence;
    move-result-object v3
    invoke-virtual {v2, v3}, Landroid/app/Notification$Builder;->setContentTitle(Ljava/lang/CharSequence;)Landroid/app/Notification$Builder;
    invoke-virtual {v2}, Landroid/app/Notification$Builder;->build()Landroid/app/Notification;
    move-result-object v2
    return-object v2
.end method

"""


def replace(source, old, new, count=1):
    if source.count(old) != count:
        raise ValueError(f"Unexpected occurrence count for {old.splitlines()[0]}")
    return source.replace(old, new)


def remove_block(source, pattern):
    result, count = re.subn(pattern, "", source, flags=re.MULTILINE | re.DOTALL)
    if count != 1:
        raise ValueError(f"Expected one smali block matching {pattern}")
    return result


def fix_media_scan_status(source):
    """Android 10 returns one media_scanner row with a null volume while idle."""
    start = source.index(".method public static isMediaScannerScanning(Landroid/content/Context;)Z\n")
    end = source.index(".end method", start)
    method = source[start:end]
    fixed = replace(method, "    const/4 v7, 0x1", """    invoke-interface {v6}, Landroid/database/Cursor;->moveToFirst()Z

    const/4 v0, 0x0

    invoke-interface {v6, v0}, Landroid/database/Cursor;->isNull(I)Z

    move-result v0

    xor-int/lit8 v7, v0, 0x1""")
    return source[:start] + fixed + source[end:]


def patch_music(decoded_dir):
    music = decoded_dir / "smali/com/android/music"
    multi_player = music / "MediaPlaybackService$MultiPlayer.smali"
    duration_callback = music / "MediaPlaybackService$MultiPlayer$4.smali"
    preview = music / "AudioPreview.smali"
    preview_player = music / "AudioPreview$PreviewPlayer.smali"
    service = music / "MediaPlaybackService.smali"
    focus_handler = music / "MediaPlaybackService$1.smali"
    changes = {}
    music_utils = music / "MusicUtils.smali"
    changes[music_utils] = fix_media_scan_status(music_utils.read_text(encoding="utf-8"))

    code = multi_player.read_text(encoding="utf-8")
    code = replace(code, "        Lcom/android/music/MediaPlaybackService$MultiPlayer$4;,\n", "")
    code = replace(code, ".field durationListener:Landroid/media/MediaPlayer$OnDurationUpdateListener;\n\n", "")
    code = remove_block(code, r"^    \.line 3681\n    new-instance .*?\n(?=    \.line 3763\n)")
    changes[multi_player] = remove_block(
        code, r"^    \.line 3217\n    iget-object .*?\n(?=    \.line 3218\n)"
    )
    if ".implements Landroid/media/MediaPlayer$OnDurationUpdateListener;" not in duration_callback.read_text(encoding="utf-8"):
        raise ValueError("Unexpected stock duration listener class")

    code = preview.read_text(encoding="utf-8")
    code = replace(code, ".implements Landroid/media/MediaPlayer$OnDurationUpdateListener;\n", "")
    changes[preview] = remove_block(
        code, r"^\.method public onDurationUpdate\(Landroid/media/MediaPlayer;I\)V\n.*?^\.end method\n\n"
    )
    changes[preview_player] = remove_block(
        preview_player.read_text(encoding="utf-8"),
        r"^    \.line 617\n    iget-object .*?\n(?=    \.line 618\n)",
    )

    code = service.read_text(encoding="utf-8")
    signature = ".method private updateNotification(Landroid/content/Context;Landroid/graphics/Bitmap;)V\n"
    code = replace(code, signature, NOTIFICATION_METHOD + signature)
    code = replace(
        code,
        f"    new-instance v9, {NOTIFICATION}\n\n    invoke-direct {{v9}}, {NOTIFICATION}-><init>()V",
        f"    invoke-static {{p0}}, {BUILD_NOTIFICATION}\n\n    move-result-object v9",
        count=2,
    )
    code = replace(
        code,
        f'    new-instance v6, {BUILDER}\n\n    .line 2195\n'
        '    const-string/jumbo v7, "music_notification_channel"\n\n    .line 2194\n'
        f"    invoke-direct {{v6, p1, v7}}, {BUILDER}-><init>(Landroid/content/Context;Ljava/lang/String;)V\n\n"
        f"    invoke-virtual {{v6}}, {BUILDER}->build(){NOTIFICATION}",
        f"    invoke-static {{p1}}, {BUILD_NOTIFICATION}",
    )
    changes[service] = replace(code, f"    .line 2198\n    const v6, 0x7f02007c\n\n    iput v6, v3, {NOTIFICATION}->icon:I\n\n", "")

    code = focus_handler.read_text(encoding="utf-8")
    code = replace(code, f"    new-instance v3, {BUILDER}\n\n", "")
    code = replace(
        code,
        '    .line 457\n    const-string/jumbo v5, "music_notification_channel"\n\n    .line 455\n'
        f"    invoke-direct {{v3, v4, v5}}, {BUILDER}-><init>(Landroid/content/Context;Ljava/lang/String;)V\n\n"
        f"    invoke-virtual {{v3}}, {BUILDER}->build(){NOTIFICATION}",
        f"    invoke-static {{v4}}, {BUILD_NOTIFICATION}",
    )
    changes[focus_handler] = replace(code, f"    iput v8, v2, {NOTIFICATION}->icon:I\n\n", "")

    for path in music.glob("*.smali"):
        if path == duration_callback:
            continue
        code = changes[path] if path in changes else path.read_text(encoding="utf-8")
        if "OnDurationUpdateListener" in code or "MediaPlaybackService$MultiPlayer$4;" in code:
            raise ValueError(f"Unexpected remaining duration listener reference in {path.name}")

    for path, code in changes.items():
        path.write_text(code, encoding="utf-8", newline="\n")
    duration_callback.unlink()


def scope_browser_tabs(source):
    """Keep the four LocalActivityManager tabs inside this APK when stock Music is installed."""
    signature = ".method private getView(I)Landroid/view/View;\n"
    start = source.index(signature)
    end = source.index(".end method", start)
    method = source[start:end]
    constructor = "    invoke-direct {v0, v2}, Landroid/content/Intent;-><init>(Ljava/lang/String;)V"
    scoped = replace(method, constructor, constructor + "\n\n"
        "    invoke-virtual {p0}, Landroid/app/Activity;->getPackageName()Ljava/lang/String;\n\n"
        "    move-result-object v2\n\n"
        "    invoke-virtual {v0, v2}, Landroid/content/Intent;->setPackage(Ljava/lang/String;)Landroid/content/Intent;")
    return source[:start] + scoped + source[end:]


def isolate_package(decoded_dir):
    manifest_path = decoded_dir / "AndroidManifest.xml"
    ET.register_namespace("android", ANDROID_NS)
    manifest = ET.parse(manifest_path)
    root = manifest.getroot()
    root.set("package", STANDALONE_PACKAGE)
    del root.attrib[ANDROID + "sharedUserId"]
    root.remove(root.find("original-package"))

    application = root.find("application")
    application.set(ANDROID + "label", "音乐（Android 10）")
    application.set(ANDROID + "allowBackup", "false")
    application.set(ANDROID + "taskAffinity", STANDALONE_PACKAGE)
    for activity in application.findall("activity"):
        name = activity.get(ANDROID + "name")
        if name in {"AudioPreview", "AudioPreviewStarter"}:
            activity.set(ANDROID + "name", "com.android.music." + name)
        if name == "AudioPreview":
            activity.set(ANDROID + "exported", "false")
        if activity.get(ANDROID + "taskAffinity") in {"android.task.music", "android.task.video"}:
            activity.set(ANDROID + "taskAffinity", STANDALONE_PACKAGE)

    service = application.find("service")
    service.set(ANDROID + "exported", "false")
    service.remove(service.find("intent-filter"))
    for action in application.iter("action"):
        if action.get(ANDROID + "name") == "com.android.music.PLAYBACK_VIEWER":
            action.set(ANDROID + "name", STANDALONE_PACKAGE + ".PLAYBACK_VIEWER")
    manifest.write(manifest_path, encoding="utf-8", xml_declaration=True)

    # apktool writes versionInfo back into the rebuilt manifest.
    metadata = decoded_dir / "apktool.yml"
    code = metadata.read_text(encoding="utf-8")
    code = replace(code, "  versionCode: 27\n", f"  versionCode: {STANDALONE_VERSION_CODE}\n")
    code = replace(code, "  versionName: 8.1.0\n", f"  versionName: {STANDALONE_VERSION_NAME}\n")
    metadata.write_text(code, encoding="utf-8", newline="\n")

    browser = decoded_dir / "smali/com/android/music/MusicBrowserActivity.smali"
    browser.write_text(scope_browser_tabs(browser.read_text(encoding="utf-8")), encoding="utf-8", newline="\n")

    # Keep the original class names and Binder descriptor. Namespace app actions shared by broadcasts.
    action_prefix = re.compile(r'"com\.android\.music\.(?=[a-z]|PLAYBACK_VIEWER")')
    for path in (decoded_dir / "smali/com/android/music").glob("*.smali"):
        source = path.read_text(encoding="utf-8")
        changed = action_prefix.sub(f'"{STANDALONE_PACKAGE}.', source)
        if changed != source:
            path.write_text(changed, encoding="utf-8", newline="\n")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--source-apk", type=Path, required=True)
    parser.add_argument("--decoded-dir", type=Path, required=True)
    parser.add_argument("--standalone", action="store_true", help="Use a separate application ID. Decode resources without -r.")
    args = parser.parse_args()

    if hashlib.sha256(args.source_apk.read_bytes()).hexdigest() != SOURCE_SHA:
        parser.error("The input is not the stock MusicBspPlus APK this patch was built for.")
    if args.standalone:
        isolate_package(args.decoded_dir)
    patch_music(args.decoded_dir)


if __name__ == "__main__":
    main()
