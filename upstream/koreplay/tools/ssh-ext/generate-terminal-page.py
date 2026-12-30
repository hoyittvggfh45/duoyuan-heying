#!/usr/bin/env python3
"""Regenerate ext/ssh/TerminalPageData.kt from the vendored xterm terminal page.

Mirrors the upstream koreplay-plugin-sdk terminal.gradle: inline xterm.js,
addon-fit and console.js into terminal/index.html (with MIT notices and a
CSP script hash), gzip + base64 the page, and emit it as Kotlin string
constants small enough for the JVM constant pool. Run after editing anything
under tools/ssh-ext/terminal/.
"""

import base64
import gzip
import hashlib
import io
import pathlib
import re

ROOT = pathlib.Path(__file__).resolve().parents[2]
ASSETS = ROOT / "tools/ssh-ext"
OUTPUT = (ROOT / "app-mobile/src/main/java/com/github/tvbox/osc/mobile"
          "/ext/ssh/TerminalPageData.kt")


def read(path):
    return path.read_text(encoding="utf-8").replace("\r\n", "\n")


def main():
    scripts = "\n;\n".join(
        re.sub(r"(?m)^//# sourceMappingURL=.*$", "", read(path))
        for path in [
            ASSETS / "terminal/vendor/xterm-6.0.0/xterm.js",
            ASSETS / "terminal/vendor/addon-fit-0.11.0/addon-fit.js",
            ASSETS / "terminal/console.js",
        ])
    if "</script" in scripts.lower():
        raise SystemExit("Unsafe inline script terminator")
    digest = base64.b64encode(hashlib.sha256(scripts.encode()).digest()).decode()
    notices = "\n".join(read(ASSETS / f"licenses/{name}") for name in
                        ["xterm-6.0.0.txt", "xterm-addon-fit-0.11.0.txt"])
    page = (read(ASSETS / "terminal/index.html")
            .replace("@@NOTICES@@", notices)
            .replace("@@STYLE@@", read(ASSETS / "terminal/vendor/xterm-6.0.0/xterm.css"))
            .replace("@@SCRIPT_HASH@@", digest)
            .replace("@@SCRIPT@@", scripts))
    buffer = io.BytesIO()
    with gzip.GzipFile(filename="", mode="wb", fileobj=buffer, mtime=0) as gz:
        gz.write(page.encode())
    encoded = base64.b64encode(buffer.getvalue()).decode()
    lines = [
        "package com.github.tvbox.osc.mobile.ext.ssh",
        "",
        "// Generated from tools/ssh-ext/terminal (xterm.js 6.0.0 + addon-fit 0.11.0, MIT;",
        "// notices embedded in the page). Regenerate with tools/ssh-ext/generate-terminal-page.py.",
        "internal object TerminalPageData {",
        "    fun encoded(): String {",
        f"        val data = StringBuilder({len(encoded)})",
    ]
    for index in range(0, len(encoded), 16000):
        lines.append(f'        data.append("{encoded[index:index + 16000]}")')
    lines += ["        return data.toString()", "    }", "}", ""]
    OUTPUT.write_text("\n".join(lines), encoding="utf-8")
    print(f"wrote {OUTPUT} ({OUTPUT.stat().st_size} bytes)")


if __name__ == "__main__":
    main()
