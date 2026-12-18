#!/usr/bin/env python3
"""Push local files to nymkl33-bit/xiaolu-netdisk via GitHub git-data API.

Uses the registered custom.github credential (surrogate); the token never
appears here. Usage: push_github.py file1 [file2 ...]  (paths relative to repo root)
Creates one commit on main with the given files (add/update).
"""
import base64
import json
import os
import sys
import urllib.error
import urllib.request

sys.path.insert(0, "/opt/muse/skills/custom-connector-setup/bin")
from dynamic_credentials import add_surrogate_to_request, read_json_response

REPO = "nymkl33-bit/xiaolu-netdisk"
ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))


class NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, *args):
        raise RuntimeError("redirect refused")


def call(method, path, body=None, timeout=300):
    data = json.dumps(body).encode() if body is not None else None
    req = urllib.request.Request("https://api.github.com" + path, data=data, method=method)
    req.add_header("Accept", "application/vnd.github+json")
    req.add_header("X-GitHub-Api-Version", "2022-11-28")
    if data is not None:
        req.add_header("Content-Type", "application/json")
    add_surrogate_to_request(req, "custom.github",
                             allowed_hosts=["api.github.com", "github.com"])
    try:
        with urllib.request.build_opener(NoRedirect()).open(req, timeout=timeout) as r:
            return r.status, read_json_response(r)
    except urllib.error.HTTPError as e:
        try:
            payload = json.loads(e.read().decode() or "{}")
        except Exception:
            payload = {}
        return e.code, payload


def main():
    files = sys.argv[1:]
    if not files:
        print(__doc__)
        return 2
    message = os.environ.get("COMMIT_MSG", "update")
    status, ref = call("GET", f"/repos/{REPO}/git/ref/heads/main")
    assert status == 200, (status, ref)
    base_sha = ref["object"]["sha"]
    status, commit = call("GET", f"/repos/{REPO}/git/commits/{base_sha}")
    assert status == 200, (status, commit)
    base_tree = commit["tree"]["sha"]
    tree = []
    for rel in os.environ.get("DELETE", "").split(","):
        if rel:
            tree.append({"path": rel, "mode": "100644", "type": "blob", "sha": None})
            print("delete", rel)
    for rel in files:
        path = os.path.join(ROOT, rel)
        with open(path, "rb") as f:
            content = base64.b64encode(f.read()).decode()
        status, blob = call("POST", f"/repos/{REPO}/git/blobs",
                            {"content": content, "encoding": "base64"})
        assert status in (200, 201), (rel, status, str(blob)[:300])
        tree.append({"path": rel, "mode": "100644", "type": "blob",
                     "sha": blob["sha"]})
        print("blob", rel, os.path.getsize(path))
    status, new_tree = call("POST", f"/repos/{REPO}/git/trees",
                            {"base_tree": base_tree, "tree": tree})
    assert status in (200, 201), (status, new_tree)
    status, new_commit = call("POST", f"/repos/{REPO}/git/commits", {
        "message": message, "tree": new_tree["sha"], "parents": [base_sha]})
    assert status in (200, 201), (status, new_commit)
    status, upd = call("PATCH", f"/repos/{REPO}/git/refs/heads/main",
                       {"sha": new_commit["sha"]})
    assert status == 200, (status, upd)
    print("commit", new_commit["sha"])
    return 0


if __name__ == "__main__":
    sys.exit(main())
