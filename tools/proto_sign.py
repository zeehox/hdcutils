#!/usr/bin/env python3
"""Desktop prototype of the in-app auto-sign flow (same endpoints as the Android app).

Usage: proto_sign.py <unsigned.hap> <udid> [workdir]
Opens the DevEco login page, then: team -> debug cert -> device -> debug profile -> sign.
"""
import base64
import http.server
import json
import os
import secrets
import subprocess
import sys
import threading
import time
import urllib.parse
import urllib.request
import webbrowser
import zipfile

BASE = "https://devecostudio.huawei.com"
CLOUD = "https://connect-api.cloud.huawei.com"
APP_ID = "1007"
UA = "Chrome/49.0.2623.75"
HERE = os.path.dirname(os.path.abspath(__file__))
SIGNER = os.path.join(HERE, "..", "native", "out", "build-host", "hap-sign-tool")
PWD = "123456"
ALIAS = "debugKey"
# Restricted permissions the debug profile must list (same set as AutoSigner.ACL_PERMISSIONS).
ACL_PERMISSIONS = {"ohos.permission.ACCESS_VIRTUAL_SCREEN"}


def fetch(method, url, headers=None, body=None, ctype=None):
    req = urllib.request.Request(url, data=body.encode() if isinstance(body, str) else body, method=method)
    for k, v in (headers or {}).items():
        req.add_header(k, v)
    if ctype:
        req.add_header("Content-Type", ctype)
    with urllib.request.urlopen(req, timeout=30) as r:
        return r.read()


def login():
    csrf = secrets.token_hex(16)
    got = {}

    class H(http.server.BaseHTTPRequestHandler):
        def _vals(self):
            q = dict(urllib.parse.parse_qsl(urllib.parse.urlparse(self.path).query))
            if self.command == "POST":
                raw = self.rfile.read(int(self.headers.get("Content-Length") or 0)).decode()
                ct = self.headers.get("Content-Type", "")
                print("callback POST", ct, raw[:300])
                if "json" in ct:
                    d = json.loads(raw or "{}")
                    d = d.get("data", d) if isinstance(d.get("data", d), dict) else d
                    q.update({k: v for k, v in d.items() if isinstance(v, str)})
                else:
                    q.update(dict(urllib.parse.parse_qsl(raw)))
            else:
                print("callback GET", self.path[:300])
            return q

        def _cors(self):
            o = self.headers.get("Origin")
            self.send_header("Access-Control-Allow-Origin", o or "*")
            if o:
                self.send_header("Access-Control-Allow-Credentials", "true")
            self.send_header("Access-Control-Allow-Methods", "GET, POST, OPTIONS")
            self.send_header("Access-Control-Allow-Headers", self.headers.get("Access-Control-Request-Headers") or "Content-Type")
            self.send_header("Access-Control-Allow-Private-Network", "true")

        def do_OPTIONS(self):
            self.send_response(204); self._cors(); self.end_headers()

        def handle_one(self):
            v = self._vals()
            if v.get("code") == csrf and v.get("tempToken"):
                got["t"] = v["tempToken"]
                self.send_response(302); self._cors()
                self.send_header("Location", f"{BASE}/console/DevEcoIDE/loginSuccess"); self.end_headers()
            else:
                self.send_response(200); self._cors(); self.end_headers(); self.wfile.write(b"ok")

        do_GET = handle_one
        do_POST = handle_one

        def log_message(self, *a):
            pass

    srv = http.server.HTTPServer(("127.0.0.1", 0), H)
    port = srv.server_address[1]
    threading.Thread(target=srv.serve_forever, daemon=True).start()
    url = f"{BASE}/console/DevEcoIDE/apply?" + urllib.parse.urlencode({"port": port, "appid": APP_ID, "code": csrf})
    print("请在浏览器中登录华为账号：\n" + url)
    webbrowser.open(url)
    while "t" not in got:
        time.sleep(0.3)
    srv.shutdown()
    temp = got["t"]
    jwt = fetch("GET", f"{BASE}/authrouter/auth/api/temptoken/check?" + urllib.parse.urlencode(
        {"tempToken": temp, "site": "CN", "version": "5.0.5", "appid": APP_ID})).decode().strip()
    data = json.loads(fetch("GET", f"{BASE}/authrouter/auth/api/jwToken/check", {"jwtToken": jwt, "refresh": "false"}))
    assert data.get("status"), data
    claims = json.loads(base64.urlsafe_b64decode(jwt.split(".")[1] + "=="))
    u = data["userInfo"]
    print("登录成功 user=%s realName=%s" % (claims.get("userName"), u.get("realName")))
    return {"access_token": u["accessToken"], "user_id": claims["userId"], "jwt": jwt}


class Api:
    def __init__(self, tok):
        self.tok = tok

    def req(self, method, path, team="", payload=None, form=False):
        h = {"oauth2Token": self.tok["access_token"], "uid": self.tok["user_id"], "User-Agent": UA, "Accept-Language": "zh-CN"}
        if team:
            h["teamId"] = team
        if path.startswith("/authrouter/"):
            h["accessToken"] = self.tok["access_token"]
        url = (BASE if path.startswith("/authrouter/") else CLOUD) + path
        body = ctype = None
        if payload is not None:
            if method == "GET":
                url += "?" + urllib.parse.urlencode(payload)
            elif form:
                body, ctype = urllib.parse.urlencode(payload), "application/x-www-form-urlencoded"
            else:
                body, ctype = json.dumps(payload), "application/json"
        r = json.loads(fetch(method, url, h, body, ctype))
        print(f"  {method} {path} -> {json.dumps(r, ensure_ascii=False)[:400]}")
        return r


def code(r):
    return str((r.get("ret") if isinstance(r.get("ret"), dict) else r).get("code"))


def download(api, team, src, dest):
    r = api.req("POST", "/api/amis/app-manage/v1/objects/url/reapply", team, {"sourceUrls": src}, form=True)
    url = r["urlsInfo"][0]["newUrl"]
    with open(dest, "wb") as f:
        f.write(fetch("GET", url))


def main():
    hap, udid = sys.argv[1], sys.argv[2].strip()
    work = sys.argv[3] if len(sys.argv) > 3 else "/tmp/protosign"
    os.makedirs(work, exist_ok=True)
    with zipfile.ZipFile(hap) as z:
        module = json.loads(z.read("module.json"))
        bundle = module["app"]["bundleName"]
        acls = sorted({p.get("name") for p in module.get("module", {}).get("requestPermissions", [])} & ACL_PERMISSIONS)
    print("bundleName =", bundle)

    api = Api(login())
    teams = api.req("GET", "/api/ups/user-permission-service/v1/user-team-list")
    team = teams["teams"][0]["id"]
    try:
        api.req("POST", "/authrouter/unrealname/agreement", "", {}, form=True)
    except Exception as e:
        print("agreement:", e)

    p12, csr, cer = (os.path.join(work, n) for n in ("debug.p12", "debug.csr", "debug.cer"))
    cert_name = f"hdcudid_{team}"
    certs = api.req("GET", "/api/cps/harmony-cert-manage/v1/cert/list", team)["certList"]
    cert = next((c for c in certs if c.get("certName") == cert_name), None)
    if cert is None or not os.path.exists(p12):
        if cert is not None:
            api.req("DELETE", "/api/cps/harmony-cert-manage/v1/cert/delete", team, {"certIds": [cert["id"]]})
        for f in (p12, csr):
            if os.path.exists(f):
                os.remove(f)
        subprocess.run([SIGNER, "generate-keypair", "-keyAlias", ALIAS, "-keyPwd", PWD, "-keyAlg", "ECC", "-keySize", "NIST-P-256",
                        "-keystoreFile", p12, "-keystorePwd", PWD], check=True)
        subprocess.run([SIGNER, "generate-csr", "-keyAlias", ALIAS, "-keyPwd", PWD, "-subject", "C=CN,O=HdcUdid,CN=DebugKey",
                        "-signAlg", "SHA256withECDSA", "-keystoreFile", p12, "-keystorePwd", PWD, "-outFile", csr], check=True)
        r = api.req("POST", "/api/cps/harmony-cert-manage/v1/cert/add", team,
                    {"csr": open(csr).read(), "certName": cert_name, "certType": "1"}, form=True)
        assert code(r) == "0", r
        certs = api.req("GET", "/api/cps/harmony-cert-manage/v1/cert/list", team)["certList"]
        cert = next(c for c in certs if c.get("certName") == cert_name)
    download(api, team, cert["certObjectId"], cer)

    r = api.req("POST", "/api/cps/device-manage/v1/device/add", team,
                {"udid": udid, "deviceType": "4", "deviceName": f"hdcudid_{int(time.time())}"}, form=True)
    devices = api.req("GET", "/api/cps/device-manage/v1/device/list", team,
                      {"encodeFlag": "0", "start": "1", "pageSize": "100"})["list"]
    device = next(d for d in devices if d["udid"].lower() == udid.lower())

    r = api.req("POST", "/api/cps/provision-manage/v1/ide/test/provision/add", team,
                {"certList": [cert["id"]], "packageName": bundle, "deviceList": [device["id"]],
                 "provisionName": bundle, "aclPermissionList": acls})
    assert code(r) == "0", r
    p7b = os.path.join(work, "debug.p7b")
    download(api, team, r["provisionFileUrl"], p7b)
    if r.get("id"):
        api.req("DELETE", "/api/cps/provision-manage/v1/provision/delete?" + urllib.parse.urlencode({"id": r["id"]}), team, {})

    out = os.path.join(work, "signed.hap")
    subprocess.run([SIGNER, "sign-app", "-mode", "localSign", "-keyAlias", ALIAS, "-keyPwd", PWD, "-appCertFile", cer,
                    "-profileFile", p7b, "-inFile", hap, "-signAlg", "SHA256withECDSA", "-keystoreFile", p12,
                    "-keystorePwd", PWD, "-outFile", out, "-compatibleVersion", "10", "-signCode", "1"], check=True)
    print("签名完成:", out)


if __name__ == "__main__":
    main()
