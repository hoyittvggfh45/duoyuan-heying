#!/usr/bin/env python3
"""核心四件 VPM 构建：javac -> d8 -> 签名清单 -> 四个 zip。

分包四件（短剧/小说/漫画/听书）共享同一源码树与同一 dex，
清单 id/name/entry/bottomTab 各自独立，装卸互不影响、数据
各自保留。签名与演员库同一发布者钥匙（仓外，不进仓）。
宿主口径照 Koreplay ModulePackage/ModuleManifest 与演员库
build.py：zip 根 manifest.json + signer.pub + signature.sig
（SHA256withRSA 签 manifest 原文，Base64），files 逐文件
sha256 覆盖全部载荷。页内播放契约 InlinePlayer.java 取宿主
源码树同一份纳入 javac（运行时父优先，包内副本不被加载）。
"""
import base64
import hashlib
import json
import os
import shutil
import subprocess
import zipfile

ROOT = os.path.dirname(os.path.abspath(__file__))
KOREPLAY = os.path.expanduser(
    "~/workspace/koreplay_inline_20270101/repo/upstream/koreplay")
SDK_JAR = os.path.join(KOREPLAY, "app-mobile/libs/module-sdk.jar")
INLINE_PLAYER_SRC = os.path.join(
    KOREPLAY, "app-mobile/src/main/java/com/fongmi/vodplus/module/"
    "player/InlinePlayer.java")
JAVA_HOME = os.path.expanduser("~/workspace/tools/jdk-21.0.13+9")
ANDROID_JAR = os.path.expanduser(
    "~/workspace/tools/android-sdk/platforms/android-35/android.jar")
D8 = os.path.expanduser(
    "~/workspace/tools/android-sdk/build-tools/37.0.0/d8")
VERSION = "1.0.0"
VERSION_CODE = 1
KEY_PATH = os.environ.get(
    "ACTRESS_VPM_SIGNING_KEY",
    os.path.expanduser(
        "~/workspace/koreplay_actress_20261231/signing/"
        "actress-vpm-signing-key.pem"))

PACKAGES = [
    {
        "file": "core-drama-v%s.vpm" % VERSION,
        "id": "com.fanren.core.drama",
        "name": "🔞短剧",
        "description": "Koreplay 短剧模块：分类/推荐/搜索/详情页内播"
                       "（宿主页内播放器出画出声、主备线路自动换线、"
                       "播完自动下一集）/刷剧/书架历史/记忆进度。"
                       "数据源蓝果短剧，装上底栏出页签、卸载摘页签"
                       "数据保留。须宿主 2027.01.04 页内播放契约。",
        "entry": "com.fanren.core.DramaModule",
        "icon": "assets/drama-icon.png",
        "adult": True,
    },
    {
        "file": "core-novel-v%s.vpm" % VERSION,
        "id": "com.fanren.core.novel",
        "name": "小说",
        "description": "Koreplay 小说模块：分类/搜索/详情目录/"
                       "阅读器正文（字号可调、记忆进度）/听小说"
                       "（听书界面、男女声、角色性别定死、后台"
                       "连播下一章）/书架历史。数据源 aabook，"
                       "装上底栏出页签、卸载摘页签数据保留。",
        "entry": "com.fanren.core.NovelModule",
        "icon": "assets/novel-icon.png",
        "adult": False,
    },
    {
        "file": "core-comic-v%s.vpm" % VERSION,
        "id": "com.fanren.core.comic",
        "name": "漫画",
        "description": "Koreplay 漫画模块：分类/搜索/详情目录/"
                       "漫画阅读器正文图（竖滑看图、上一话下一话、"
                       "记忆进度）/书架历史。数据源拷贝漫画，"
                       "装上底栏出页签、卸载摘页签数据保留。",
        "entry": "com.fanren.core.ComicModule",
        "icon": "assets/comic-icon.png",
        "adult": False,
    },
    {
        "file": "core-audio-v%s.vpm" % VERSION,
        "id": "com.fanren.core.audio",
        "name": "听书",
        "description": "Koreplay 听书模块：榜单分类/搜索/章节/"
                       "听书播放器真出声（倍速、跳片头片尾、"
                       "记忆进度、播完自动下一集、锁屏控件与"
                       "常驻通知）/书架历史。数据源喜马拉雅，"
                       "装上底栏出页签、卸载摘页签数据保留。",
        "entry": "com.fanren.core.AudioModule",
        "icon": "assets/audio-icon.png",
        "adult": False,
    },
]

env = dict(os.environ, JAVA_HOME=JAVA_HOME,
           PATH=JAVA_HOME + "/bin:" + os.environ["PATH"])


def run(cmd, **kw):
    print("+", " ".join(cmd))
    return subprocess.run(cmd, check=True, env=env, **kw)


def sign_manifest(manifest_bytes):
    assert os.path.isfile(KEY_PATH), \
        "签名钥匙不存在：" + KEY_PATH
    pub_der = subprocess.run(
        ["openssl", "pkey", "-in", KEY_PATH, "-pubout",
         "-outform", "DER"], check=True, env=env,
        stdout=subprocess.PIPE).stdout
    signer = subprocess.run(
        ["openssl", "dgst", "-sha256", "-sign", KEY_PATH],
        input=manifest_bytes, check=True, env=env,
        stdout=subprocess.PIPE).stdout
    return (base64.b64encode(pub_der).decode(),
            base64.b64encode(signer).decode(),
            hashlib.sha256(pub_der).hexdigest())


def main():
    build = os.path.join(ROOT, "build")
    plugin_classes = os.path.join(build, "plugin-classes")
    dex_out = os.path.join(build, "dex")
    for d in (plugin_classes, dex_out):
        shutil.rmtree(d, ignore_errors=True)
        os.makedirs(d)
    plugin_srcs = []
    for base, _, files in os.walk(os.path.join(ROOT, "src")):
        for name in files:
            if name.endswith(".java"):
                plugin_srcs.append(os.path.join(base, name))
    run(["javac", "-encoding", "UTF-8", "-source", "8",
         "-target", "8",
         "-cp", ANDROID_JAR + ":" + SDK_JAR,
         "-d", plugin_classes]
        + sorted(plugin_srcs) + [INLINE_PLAYER_SRC])
    class_files = []
    for base, _, files in os.walk(plugin_classes):
        for name in files:
            if name.endswith(".class"):
                class_files.append(os.path.join(base, name))
    run([D8, "--lib", ANDROID_JAR, "--min-api", "26",
         "--output", dex_out] + sorted(class_files))
    dex = open(os.path.join(dex_out, "classes.dex"), "rb").read()
    results = []
    for pkg in PACKAGES:
        icon = open(os.path.join(ROOT, pkg["icon"]), "rb").read()
        files = {
            "classes.dex": hashlib.sha256(dex).hexdigest(),
            "assets/module-icon.png":
                hashlib.sha256(icon).hexdigest(),
        }
        manifest = {
            "id": pkg["id"],
            "name": pkg["name"],
            "description": pkg["description"],
            "developer": "local",
            "version": VERSION,
            "versionCode": VERSION_CODE,
            "sdk": 12,
            "minSdk": 26,
            "kind": "ui",
            "adult": pkg["adult"],
            "bottomTab": True,
            "desktopRoute": "home",
            "homeRoute": "home",
            "entry": pkg["entry"],
            "icon": "assets/module-icon.png",
            "abi": "any",
            "categories": ["tool"],
            "files": files,
        }
        manifest_bytes = json.dumps(
            manifest, ensure_ascii=False, indent=2).encode("utf-8")
        signer_pub, signature, signer = sign_manifest(
            manifest_bytes)
        out = os.path.join(ROOT, pkg["file"])
        with zipfile.ZipFile(out, "w",
                             zipfile.ZIP_DEFLATED) as z:
            z.writestr("manifest.json", manifest_bytes)
            z.writestr("signer.pub", signer_pub)
            z.writestr("signature.sig", signature)
            z.writestr("classes.dex", dex)
            z.writestr("assets/module-icon.png", icon)
        data = open(out, "rb").read()
        results.append({
            "package": pkg["file"],
            "id": pkg["id"],
            "name": pkg["name"],
            "entry": pkg["entry"],
            "size": len(data),
            "sha256": hashlib.sha256(data).hexdigest(),
            "dexSize": len(dex),
            "dexSha256": files["classes.dex"],
            "signer": signer,
            "version": VERSION,
            "versionCode": VERSION_CODE,
        })
    print(json.dumps(results, ensure_ascii=False, indent=2))
    with open(os.path.join(ROOT, "build-result.json"), "w") as f:
        json.dump(results, f, ensure_ascii=False, indent=2)


if __name__ == "__main__":
    main()
