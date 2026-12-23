#!/usr/bin/env python3
"""Calls DevEco cloud APIs with a cached login (for exploring endpoints).

Usage: probe_api.py METHOD PATH [json-payload] [--form]
Token is cached in ~/.cache/hdcudid/token.json (0600); team id is filled in automatically.
"""
import json
import os
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from proto_sign import Api, login  # noqa: E402

CACHE = os.path.expanduser("~/.cache/hdcudid/token.json")


def token():
    if os.path.exists(CACHE):
        with open(CACHE) as f:
            return json.load(f)
    tok = login()
    os.makedirs(os.path.dirname(CACHE), exist_ok=True)
    fd = os.open(CACHE, os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o600)
    with os.fdopen(fd, "w") as f:
        json.dump(tok, f)
    return tok


def main():
    api = Api(token())
    team = api.req("GET", "/api/ups/user-permission-service/v1/user-team-list")["teams"][0]["id"]
    if len(sys.argv) < 3:
        return
    payload = json.loads(sys.argv[3]) if len(sys.argv) > 3 and not sys.argv[3].startswith("--") else None
    r = api.req(sys.argv[1], sys.argv[2], team, payload, form="--form" in sys.argv)
    print(json.dumps(r, ensure_ascii=False, indent=1)[:6000])


if __name__ == "__main__":
    main()
