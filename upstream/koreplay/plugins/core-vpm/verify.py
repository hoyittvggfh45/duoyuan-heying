#!/usr/bin/env python3
"""四包校验：清单验签、files 哈希、dex 含入口类、清单字段齐全。"""
import base64
import hashlib
import json
import os
import subprocess
import zipfile

ROOT = os.path.dirname(os.path.abspath(__file__))
results = json.load(open(os.path.join(ROOT, "build-result.json")))
ok = True
for pkg in results:
    path = os.path.join(ROOT, pkg["package"])
    data = open(path, "rb").read()
    assert hashlib.sha256(data).hexdigest() == pkg["sha256"]
    assert len(data) == pkg["size"]
    with zipfile.ZipFile(path) as z:
        names = z.namelist()
        manifest_bytes = z.read("manifest.json")
        manifest = json.loads(manifest_bytes)
        signer_pub = base64.b64decode(z.read("signer.pub"))
        signature = base64.b64decode(z.read("signature.sig"))
        for name, sha in manifest["files"].items():
            actual = hashlib.sha256(z.read(name)).hexdigest()
            assert actual == sha, (pkg["package"], name)
        dex = z.read("classes.dex")
        entry_simple = manifest["entry"].split(".")[-1]
        assert entry_simple.encode() in dex, entry_simple
        assert b"InlinePlayer" in dex
    # openssl 验签
    pub_path = "/tmp/core-vpm-pub.der"
    sig_path = "/tmp/core-vpm-sig.bin"
    open(pub_path, "wb").write(signer_pub)
    open(sig_path, "wb").write(signature)
    pem = subprocess.run(
        ["openssl", "pkey", "-pubin", "-inform", "DER",
         "-in", pub_path, "-outform", "PEM"],
        check=True, stdout=subprocess.PIPE).stdout
    open("/tmp/core-vpm-pub.pem", "wb").write(pem)
    verify = subprocess.run(
        ["openssl", "dgst", "-sha256", "-verify",
         "/tmp/core-vpm-pub.pem", "-signature", sig_path],
        input=manifest_bytes, stdout=subprocess.PIPE,
        stderr=subprocess.STDOUT)
    verified = b"Verified OK" in verify.stdout
    print(pkg["package"], manifest["id"], manifest["name"],
          "entry", manifest["entry"], "bottomTab",
          manifest["bottomTab"], "adult", manifest["adult"],
          "files", names, "sig", verified)
    ok = ok and verified
print("VERIFY_OK" if ok else "VERIFY_FAIL")
