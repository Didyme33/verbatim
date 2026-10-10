"""Télécharge les modèles du catalogue dans models/<id>/ et vérifie chaque SHA-256."""
import hashlib, json, os, sys, urllib.request
from concurrent.futures import ThreadPoolExecutor
cat = {m["id"]: m for m in json.load(open("catalog.json"))}
ids = sys.argv[1:] or list(cat)
def fetch(mid):
    for f in cat[mid]["files"]:
        dst = f"models/{mid}/{f['path']}"
        os.makedirs(os.path.dirname(dst), exist_ok=True)
        h = hashlib.sha256()
        if os.path.exists(dst) and os.path.getsize(dst) == f["size"]:
            with open(dst, "rb") as fh:
                for b in iter(lambda: fh.read(1 << 20), b""): h.update(b)
        else:
            with urllib.request.urlopen(f["url"]) as r, open(dst + ".part", "wb") as out:
                for b in iter(lambda: r.read(1 << 20), b""): h.update(b); out.write(b)
            os.replace(dst + ".part", dst)
        ok = h.hexdigest() == f["sha256"]
        print(mid, f["path"], "OK" if ok else "SHA-256 FAUX", flush=True)
        if not ok: sys.exit(1)
with ThreadPoolExecutor(4) as ex: list(ex.map(fetch, ids))
