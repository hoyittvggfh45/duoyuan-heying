#!/usr/bin/env python3
"""演员库 Koreplay VPM 插件构建：javac -> d8 -> 签名清单 -> zip。

宿主口径照 Koreplay ModulePackage/ModuleManifest：
zip 根 manifest.json + signer.pub + signature.sig
（SHA256withRSA 签 manifest 原文，Base64），files 逐文件
sha256 覆盖全部载荷。签名私钥不进仓：环境变量
ACTRESS_VPM_SIGNING_KEY 指向 PKCS8 PEM，缺失时在仓外
~/workspace/koreplay_actress_20261231/signing/ 生成并复用
（同一发布者后续版本必须同钥，否则宿主拒更新）。
"""
import base64
import hashlib
import json
import os
import shutil
import subprocess
import sys
import zipfile

ROOT = os.path.dirname(os.path.abspath(__file__))
KOREPLAY = os.path.abspath(os.path.join(ROOT, "..", ".."))
SDK_JAR = os.path.join(KOREPLAY, "app-mobile/libs/module-sdk.jar")
# 页内播放契约接口单一事实源：module-sdk 只有 jar 没有源码，接口源码
# 放在宿主 app-mobile（SDK 命名空间），插件把同一源文件纳入 javac
# 编译期对齐；运行时宿主类加载器父优先，包内副本永不被加载。
INLINE_PLAYER_SRC = os.path.join(
    KOREPLAY, "app-mobile/src/main/java/com/fongmi/vodplus/module/"
    "player/InlinePlayer.java")
JAVA_HOME = os.path.expanduser("~/workspace/tools/jdk-21.0.13+9")
ANDROID_JAR = os.path.expanduser(
    "~/workspace/tools/android-sdk/platforms/android-35/android.jar")
D8 = os.path.expanduser(
    "~/workspace/tools/android-sdk/build-tools/37.0.0/d8")
VERSION = "1.1.6"
VERSION_CODE = 8
KEY_PATH = os.environ.get(
    "ACTRESS_VPM_SIGNING_KEY",
    os.path.expanduser(
        "~/workspace/koreplay_actress_20261231/signing/"
        "actress-vpm-signing-key.pem"))

env = dict(os.environ, JAVA_HOME=JAVA_HOME,
           PATH=JAVA_HOME + "/bin:" + os.environ["PATH"])


def run(cmd, **kw):
    print("+", " ".join(cmd))
    return subprocess.run(cmd, check=True, env=env, **kw)


def ensure_key():
    if os.path.isfile(KEY_PATH):
        return
    os.makedirs(os.path.dirname(KEY_PATH), exist_ok=True)
    run(["openssl", "genpkey", "-algorithm", "RSA",
         "-pkeyopt", "rsa_keygen_bits:3072", "-out", KEY_PATH])
    os.chmod(KEY_PATH, 0o600)
    print("generated signing key outside repo:", KEY_PATH)


def sign_manifest(manifest_bytes):
    ensure_key()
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
    plugin_srcs = [INLINE_PLAYER_SRC]
    for base, _, files in os.walk(os.path.join(ROOT, "src")):
        for name in files:
            if name.endswith(".java"):
                plugin_srcs.append(os.path.join(base, name))
    run(["javac", "-encoding", "UTF-8", "-source", "8", "-target", "8",
         "-cp", ANDROID_JAR + ":" + SDK_JAR,
         "-d", plugin_classes] + sorted(plugin_srcs))
    class_files = []
    for base, _, files in os.walk(plugin_classes):
        for name in files:
            if name.endswith(".class"):
                class_files.append(os.path.join(base, name))
    run([D8, "--lib", ANDROID_JAR, "--min-api", "26",
         "--output", dex_out] + sorted(class_files))
    dex = open(os.path.join(dex_out, "classes.dex"), "rb").read()
    icon = open(os.path.join(ROOT, "assets/module-icon.png"), "rb").read()
    files = {
        "classes.dex": hashlib.sha256(dex).hexdigest(),
        "assets/module-icon.png": hashlib.sha256(icon).hexdigest(),
    }
    manifest = {
        "id": "com.fanren.actress",
        "name": "🔞演员库",
        "description": "Koreplay 演员库原生插件：装上底栏设置正前方出演员库"
                       "页签（设置保持最后），卸载连页签一起没、数据保留。作品流/"
                       "女优名单/详情/标签分类/搜索/榜单+2026榜/导入"
                       "数据库（在线通用链+手动）/挂载库/收藏历史/"
                       "补全补链爬虫。数据库约148MB不打进插件包，在线"
                       "导入与鸿蒙视界通用同一条链，只升不降、自导入"
                       "不覆盖。",
        "developer": "local",
        "version": VERSION,
        "versionCode": VERSION_CODE,
        "sdk": 12,
        "minSdk": 26,
        "kind": "ui",
        "adult": True,
        "bottomTab": True,
        "desktopRoute": "home",
        "homeRoute": "home",
        "entry": "com.fanren.actress.ActressModule",
        "icon": "assets/module-icon.png",
        "abi": "any",
        "categories": ["tool"],
        "files": files,
    }
    manifest_bytes = json.dumps(
        manifest, ensure_ascii=False, indent=2).encode("utf-8")
    signer_pub, signature, signer = sign_manifest(manifest_bytes)
    out = os.path.join(ROOT, "actress-v%s.vpm" % VERSION)
    with zipfile.ZipFile(out, "w", zipfile.ZIP_DEFLATED) as z:
        z.writestr("manifest.json", manifest_bytes)
        z.writestr("signer.pub", signer_pub)
        z.writestr("signature.sig", signature)
        z.writestr("classes.dex", dex)
        z.writestr("assets/module-icon.png", icon)
    data = open(out, "rb").read()
    print(json.dumps({
        "package": out, "size": len(data),
        "sha256": hashlib.sha256(data).hexdigest(),
        "dexSize": len(dex),
        "dexSha256": files["classes.dex"],
        "signer": signer,
        "version": VERSION, "versionCode": VERSION_CODE,
    }, ensure_ascii=False, indent=2))


if __name__ == "__main__":
    main()
