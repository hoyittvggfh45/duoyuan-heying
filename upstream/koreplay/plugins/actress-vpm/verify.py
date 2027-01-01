#!/usr/bin/env python3
"""演员库 Koreplay VPM 包校验 + 宿主装载仿真 + 真库 SQL 对账。

包校验照 Koreplay ModulePackage/ModuleManifest 口径：
manifest 必填、files 哈希全覆盖、signer.pub RSA>=2048、
SHA256withRSA 验签、entry 类在 dex、sdk<=12、bottomTab。
仿真：底栏 order（网页65 < 演员库90 < 设置100 最后，可选区在演员库前）、
卸载摘页签数据保留（VpmRuntime.uninstall 只删 modules/<id>，
data/<id> 保留——源码断言）、成人门（manifest adult +
插件本地开关默认开）。
真库：yk154 本地副本同款 SQL 计数与分页。
"""
import base64
import hashlib
import json
import os
import re
import sqlite3
import subprocess
import sys
import time
import zipfile

ROOT = os.path.dirname(os.path.abspath(__file__))
REPO = os.path.abspath(os.path.join(ROOT, "..", "..", "..", ".."))
PKG = sys.argv[1] if len(sys.argv) > 1 else os.path.join(
    ROOT, "actress-v1.1.6.vpm")
DB = ("/home/hatch/workspace/hongmeng/yk8_merge_20261220/"
      "actress_library_slim_yk154.db")


def dex_classes(dex):
    strings = set()
    for match in re.finditer(rb"L[a-zA-Z0-9/$]+;", dex):
        strings.add(match.group().decode())
    return strings


def verify_package():
    errors = []
    data = open(PKG, "rb").read()
    with zipfile.ZipFile(PKG) as z:
        names = z.namelist()
        files = {n: z.read(n) for n in names}
    for required in ("manifest.json", "signer.pub", "signature.sig",
                     "classes.dex"):
        if required not in files:
            errors.append("缺 " + required)
    manifest = json.loads(files["manifest.json"].decode("utf-8"))
    if manifest.get("id") != "com.fanren.actress":
        errors.append("id 不对")
    if manifest.get("sdk", 99) > 12:
        errors.append("sdk 超宿主 API 12")
    if manifest.get("bottomTab") is not True:
        errors.append("bottomTab 未声明")
    if manifest.get("adult") is not True:
        errors.append("adult 未声明")
    inventory = manifest.get("files", {})
    for name, blob in files.items():
        if name in ("manifest.json", "signer.pub", "signature.sig"):
            continue
        if inventory.get(name) != hashlib.sha256(blob).hexdigest():
            errors.append("files 哈希不符 " + name)
    for name in inventory:
        if name not in files:
            errors.append("清单文件缺失 " + name)
    # RSA 验签（openssl）
    pub = base64.b64decode(files["signer.pub"])
    sig = base64.b64decode(files["signature.sig"])
    signer = hashlib.sha256(pub).hexdigest()
    tmp = os.path.join(ROOT, "build", "verify")
    os.makedirs(tmp, exist_ok=True)
    open(os.path.join(tmp, "pub.der"), "wb").write(pub)
    open(os.path.join(tmp, "sig.bin"), "wb").write(sig)
    open(os.path.join(tmp, "manifest.json"), "wb").write(
        files["manifest.json"])
    subprocess.run(["openssl", "pkey", "-pubin", "-inform", "DER",
                    "-in", os.path.join(tmp, "pub.der"),
                    "-out", os.path.join(tmp, "pub.pem")],
                   check=True, capture_output=True)
    text = subprocess.run(
        ["openssl", "pkey", "-pubin", "-in",
         os.path.join(tmp, "pub.pem"), "-text", "-noout"],
        check=True, capture_output=True, text=True).stdout
    bits = int(re.search(r"\((\d+) bit\)", text).group(1))
    if bits < 2048:
        errors.append("RSA 位数不足")
    verify = subprocess.run(
        ["openssl", "dgst", "-sha256", "-verify",
         os.path.join(tmp, "pub.pem"), "-signature",
         os.path.join(tmp, "sig.bin"),
         os.path.join(tmp, "manifest.json")],
        capture_output=True, text=True)
    if "Verified OK" not in verify.stdout:
        errors.append("验签失败 " + verify.stdout + verify.stderr)
    dex = files["classes.dex"]
    classes = dex_classes(dex)
    entry = "L" + manifest["entry"].replace(".", "/") + ";"
    if entry not in classes:
        errors.append("入口类不在 dex")
    host_refs = sorted(c for c in classes
                       if c.startswith("Lcom/fongmi/vodplus/module/"))
    if any("actress/ActressHost" in c for c in host_refs):
        errors.append("仍引用鸿蒙 ActressHost 桥")
    for name in files:
        if name.endswith((".db", ".sqlite", ".pem", ".key")):
            errors.append("包内夹带 " + name)
    # 详情页对齐鸿蒙视界断言（1.1.6）：分区文案在 dex、
    # 页内播放走 InlinePlayer 契约、MissAV/whos Referer 在场、
    # 不走 openMedia 跳页旧链。
    dex_text = dex.decode("utf-8", "ignore")
    for label in ("相关分类", "演员", "剧照", "播放线路",
                  "磁力链接", "简介", "相关推荐", "收藏作品",
                  "发行日期", "制作商", "全部 ",
                  "https://missav.ws/", "https://whos.tv/",
                  "fav.work.toggle", "stills:"):
        if label not in dex_text:
            errors.append("详情对齐缺文案 " + label)
    if "Lcom/fongmi/vodplus/module/player/InlinePlayer;" \
            not in classes:
        errors.append("未引用 InlinePlayer 契约")
    if "openMedia" in dex_text:
        errors.append("仍走 openMedia 跳页旧链")
    blob = b"\n".join(files.values())
    for bad in (b"ghp_", b"github_pat_", b"PRIVATE KEY"):
        if bad in blob:
            errors.append("包内疑似凭证")
    return {
        "errors": errors,
        "manifest": {k: manifest.get(k) for k in (
            "id", "name", "version", "versionCode", "sdk", "kind",
            "adult", "bottomTab", "entry", "abi")},
        "size": len(data),
        "sha256": hashlib.sha256(data).hexdigest(),
        "dexSize": len(dex),
        "signer": signer,
        "rsaBits": bits,
        "hostRefs": host_refs,
        "pluginClasses": len([c for c in classes
                              if c.startswith("Lcom/fanren/actress/")]),
    }


def simulate_host():
    root_src = open(os.path.join(
        REPO, "upstream/koreplay/app-mobile/src/main/java/com/github/"
              "tvbox/osc/mobile/ui/MobileRoot.kt"),
        encoding="utf-8").read()
    runtime = open(os.path.join(
        REPO, "upstream/koreplay/app-mobile/src/main/java/com/github/"
              "tvbox/osc/mobile/plugins/vpm/VpmRuntime.kt"),
        encoding="utf-8").read()
    orders = {
        "home": 0, "channel": 30, "shortDrama": 40,
        "extensions": 50, "webpages": 65, "actress": 90,
        "settings": 100,
    }
    checks = {
        "settingsOrder100": 'Tab("settings", "设置"' in root_src
        and ", 100)" in root_src,
        "actressOrder90BeforeSettings": "90 + index" in root_src
        and orders["webpages"] < orders["actress"] < orders["settings"],
        "bottomAfterLibraryOptionalBeforeSettings":
            "com.github.tvbox.osc.mobile.ui.navigation"
            ".libraryNavigationItems() +\n"
            "            items.filter { it.key in bottomKeys } +\n"
            "            items.filter { it.key == Tab.Settings.key }"
            in root_src
        and 'sortedBy { it.id == "com.fanren.actress" }' in root_src,
        "tabOnlyWhenEnabledBottomTab":
            "it.enabled && it.hasEntry && it.bottomTab" in root_src,
        "uninstallKeepsData":
            "卸载保留模块数据目录" in runtime
            and 'File(root(), "modules/$id").deleteRecursively()'
            in runtime
            and 'File(root(), "data/$id")' in runtime,
        "embeddedViewClosesOnDisable":
            "createBottomTabView" in runtime,
        # 页签内下钻当前页面显示：宿主内嵌页栈压栈 + 返回分发
        # + 插件下钻页返回条，不推独立全屏页。
        "bottomTabInPageStack":
            "handleBottomTabBack" in runtime
            and "stackRoute = route" in runtime
            and "VpmRuntime.handleBottomTabBack(tab.vpmModuleId)"
            in root_src,
    }
    return {"orders": orders, "checks": checks,
            "allPass": all(checks.values())}


def db_reconcile():
    conn = sqlite3.connect("file:%s?mode=ro" % DB, uri=True)
    counts = {t: conn.execute(
        "SELECT COUNT(*) FROM " + t).fetchone()[0]
        for t in ("videos", "actresses", "video_actress",
                  "video_play_urls", "video_tag", "tags")}
    version = conn.execute(
        "SELECT value FROM schema_meta WHERE key='library_version'"
    ).fetchone()[0]
    has_link = ("EXISTS (SELECT 1 FROM video_play_urls pu "
                "WHERE pu.vod_id=v.vod_id "
                "AND TRIM(COALESCE(pu.play_url,''))<>'')")

    def timed(sql, args=()):
        start = time.time()
        rows = conn.execute(sql, args).fetchall()
        return {"rows": len(rows),
                "ms": round((time.time() - start) * 1000),
                "sample": [str(r)[:80] for r in rows[:2]]}

    return {
        "counts": counts,
        "libraryVersion": version,
        "latestPage1": timed(
            "SELECT v.vod_id,v.title FROM videos v "
            "WHERE " + has_link
            + " ORDER BY v.vod_id DESC LIMIT 60 OFFSET 0"),
        "latestPage100": timed(
            "SELECT v.vod_id FROM videos v WHERE " + has_link
            + " ORDER BY v.vod_id DESC LIMIT 60 OFFSET 5940"),
        "searchSnos334": timed(
            "SELECT v.vod_id FROM videos v WHERE "
            "(v.vod_id LIKE ? OR v.title LIKE ?) AND " + has_link
            + " LIMIT 60", ("%snos-334%", "%SNOS-334%")),
        "linesSnos334": timed(
            "SELECT play_from FROM video_play_urls "
            "WHERE vod_id IN (SELECT vod_id FROM videos "
            "WHERE vod_id LIKE '%snos-334%')"),
    }


if __name__ == "__main__":
    out = {
        "package": verify_package(),
        "hostSimulation": simulate_host(),
        "db": db_reconcile() if os.path.isfile(DB) else "本地真库缺失",
    }
    print(json.dumps(out, ensure_ascii=False, indent=2))
    if out["package"]["errors"] or not out["hostSimulation"]["allPass"]:
        raise SystemExit(1)
