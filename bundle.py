"""Build player jars from pinned GitHub release binaries, without recompiling either mod."""
from hashlib import sha256
from io import BytesIO
import json
from pathlib import Path
import sys
from urllib.parse import quote
from urllib.request import urlopen
from zipfile import ZipFile, ZipInfo

VERSION = "1.0.0-alpha.35.1"
CORE = "kotlinmcui-" + VERSION + ".jar"
OUT = Path("build/bundles")
CACHE = Path("build/inputs")


def digest(data):
    return sha256(data).hexdigest()


def release(name, checksum):
    cache = CACHE / name
    if not cache.exists():
        repo = "KotlinMCUI" if name == CORE else "KotlinMCUI-backend"
        tag = "v" + name[name.index(VERSION):-4].replace("+", "-")
        url = f"https://github.com/2894638479/{repo}/releases/download/{tag}/{quote(name)}"
        with urlopen(url, timeout=100) as source:
            data = source.read()
    else:
        data = cache.read_bytes()
    if digest(data) != checksum:
        raise ValueError(f"Unexpected input: {name}")
    if not cache.exists():
        cache.write_bytes(data)
    return data


def assemble(core, backend, fabric, dest):
    with ZipFile(BytesIO(backend)) as src:
        entries = {name: src.read(name) for name in src.namelist() if not name.endswith("/")}
    if any(name.upper().endswith((".SF", ".DSA", ".RSA", ".EC")) for name in entries):
        raise ValueError("Refusing to change a signed jar")
    if fabric:
        manifest = "fabric.mod.json"
        path = "META-INF/jars/" + CORE
        meta = json.loads(entries[manifest])
        if meta["id"] != "kotlinmcuibackend" or meta["version"] != VERSION:
            raise ValueError("Unexpected Fabric backend")
        binding = {"file": path}
    else:
        manifest = "META-INF/jarjar/metadata.json"
        path = "META-INF/jarjar/" + CORE
        meta = json.loads(entries.get(manifest, "{}"))
        binding = {
            "identifier": {"group": "com.github.2894638479", "artifact": "KotlinMCUI"},
            "version": {"range": f"[{VERSION},1.0.0-alpha.36)", "artifactVersion": VERSION},
            "path": path, "isObfuscated": False,
        }
    if path in entries:
        raise ValueError(f"Already bundled: {dest}")
    meta.setdefault("jars", []).append(binding)
    entries[manifest] = json.dumps(meta, indent=2).encode()
    entries[path] = core

    # Fixed timestamps and stored entries make the output identical across OS / zlib versions.
    with ZipFile(dest, "w") as out:
        for name, data in entries.items():
            entry = ZipInfo(name)
            entry.create_system = 3
            entry.external_attr = 0o100644 << 16
            out.writestr(entry, data)
    with ZipFile(dest) as check:
        record = json.loads(check.read(manifest))["jars"][-1]
        if check.read(record["file" if fabric else "path"]) != core or check.testzip():
            raise ValueError(f"Invalid bundle: {dest}")


def build():
    CACHE.mkdir(parents=True, exist_ok=True)
    OUT.mkdir(parents=True, exist_ok=True)
    inputs = json.loads(Path("inputs.json").read_text())
    core = release(CORE, inputs.pop(CORE))
    expected = {name.replace("KotlinMCUI-backend-", "KotlinMCUI-bundle-") for name in inputs}
    if {p.name for p in OUT.glob("*.jar")} - expected:
        raise ValueError("Extra jar in the output directory: use a clean checkout")
    lines = []
    for name, checksum in inputs.items():
        dest = OUT / name.replace("KotlinMCUI-backend-", "KotlinMCUI-bundle-")
        assemble(core, release(name, checksum), "+fabric" in name, dest)
        lines.append(f"{digest(dest.read_bytes())}  {dest.name}\n")
    (OUT / "SHA256SUMS").write_text("".join(lines), newline="\n")
    if "--verify" in sys.argv and Path("SHA256SUMS").read_text() != "".join(lines):
        raise ValueError("Output does not match the tested jars")


if __name__ == "__main__":
    build()
