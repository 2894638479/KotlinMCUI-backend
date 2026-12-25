"""One-off in-place metadata correction. No file uploads, new versions or tag changes."""
from hashlib import sha256
from http.client import HTTPSConnection
import json
import os
from pathlib import Path
import sys

targets = json.loads(Path(".github/sides-35.json").read_text(encoding="utf8"))


def request(host, path, method="GET", body=None, headers=None):
    conn = HTTPSConnection(host, timeout=35)
    conn.request(method, path, body, {"User-Agent": "2894638479/KotlinMCUI-backend/35.1", **(headers or {})})
    response = conn.getresponse()
    raw = response.read()
    conn.close()
    if not 200 <= response.status < 300:
        raise RuntimeError(f"{method} {host}{path}: HTTP {response.status}")
    return json.loads(raw) if raw.strip() else None


def modrinth_patch(d, item):
    assert d["project_id"] == "FjVgWB2Y" and d["status"] == "listed"
    assert d["version_number"].startswith("1.0.0-alpha.35.1+")
    primary, = [f for f in d["files"] if f["primary"]]
    assert primary["filename"] == item["filename"] and primary["hashes"]["sha512"] == item["sha512"]
    patch = {}
    if "+headless+" in item["filename"]:
        assert d["environment"] in ("dedicated_server_only", "client_or_server")
        if d["environment"] != "client_or_server":
            patch["environment"] = "client_or_server"
        name = d["name"].replace(" · Server · ", " · ").replace("Headless server ·", "Headless ·")
        if name != d["name"]:
            patch["name"] = name
        old = d["changelog"]
        new = item.get("notes") or old.replace("Headless server ·", "Headless ·").replace(
            "Dedicated server only. No GUI. 仅用于无界面专服。",
            "No in-game UI. Install independently on a client or dedicated server. 无游戏内界面，可按需单独装在客户端或专服。")
        if old != new:
            assert sha256(old.encode()).hexdigest() == item["old_notes_sha256"]
            patch["changelog"] = new
    else:
        assert d["environment"] == "client_only"
    if "+forge" in item["filename"]:
        deps = d["dependencies"]
        pt = "FFeAJNCx"
        keep = [x for x in deps if x["project_id"] != pt]
        core = "embedded" if "-bundle-" in item["filename"] else "required"
        assert len(keep) == 2 and {x["project_id"]: x["dependency_type"] for x in keep} == {
            "q8Q5ZFT7": core, "1vrSzlao": "required"}
        if keep != deps:
            assert len(deps) == 3
            patch["dependencies"] = keep
    return patch


def modrinth():
    host = "api.modrinth.com"
    pending = {}
    for vid, item in targets.items():
        path = "/v3/version/" + vid
        d = request(host, path)
        assert d["id"] == vid
        pending[path] = modrinth_patch(d, item)
    for path, patch in pending.items():
        print(path, sorted(patch), flush=True)
        if patch:
            request(host, path, "PATCH", json.dumps(patch).encode(),
                    {"Authorization": os.environ["MODRINTH_TOKEN"], "Content-Type": "application/json"})


def curseforge():
    # File IDs confirmed by comparing public CDN files against the exact Modrinth SHA-512.
    host = "minecraft.curseforge.com"
    headers = {"X-Api-Token": os.environ["CURSEFORGE_TOKEN"]}
    versions = request(host, "/api/game/versions", headers=headers)
    types = request(host, "/api/game/version-types", headers=headers)

    def version(name, category):
        # Match CurseforgeVersions in Mod Publish Plugin 2.2.1: names alone are ambiguous.
        valid = {t["id"] for t in types if t["slug"] == category
                 or (category == "minecraft" and t["slug"].startswith("minecraft"))}
        return next(v["id"] for v in versions if v["gameVersionTypeID"] in valid
                    and v["name"].casefold() == name.casefold())

    # Only the newly verified KLF standalone files. Do not repeat Fabric or NeoForge edits.
    for fid, vid in [(10603534, "jxYhSF9B"), (10603573, "n5jN4A6M")]:
        item = targets[vid]
        data = {"fileID": fid, "relations": {"projects": [
            {"slug": "kotlinmcui", "type": "requiredDependency"},
            {"slug": "kotlinlangforge", "type": "requiredDependency"},
        ]}}
        if fid == 10603534:
            data.update(gameVersions=[version("1.20.1", "minecraft"), version("Forge", "modloader"),
                                      version("Client", "environment"), version("Server", "environment")],
                        changelog=item["notes"], changelogType="markdown")
        print(fid, data.get("gameVersions"), data["relations"], flush=True)
        body = ('--mcui35\r\nContent-Disposition: form-data; name="metadata"\r\n\r\n'
                + json.dumps(data) + '\r\n--mcui35--\r\n').encode()
        reply = request(host, "/api/projects/1460645/update-file", "POST", body,
                        {**headers, "Content-Type": "multipart/form-data; boundary=mcui35"})
        assert int(reply["id"]) == fid
        print("updated", fid, flush=True)


if __name__ == "__main__":
    {"modrinth": modrinth, "curseforge": curseforge}[sys.argv[1]]()
