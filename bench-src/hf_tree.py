import json, sys, urllib.request
out = {}
for r in sys.argv[1:]:
    t = json.load(urllib.request.urlopen(f"https://huggingface.co/api/models/{r}/tree/main?recursive=true"))
    out[r] = [{"path": f["path"], "size": f.get("size", 0), "sha256": (f.get("lfs") or {}).get("oid")} for f in t if f["type"] == "file"]
    for f in out[r]: print(r.split('/')[1][:50], f["path"], round(f["size"]/1e6,1), "MB", (f["sha256"] or "")[:10])
json.dump(out, open("hf_trees.json", "w"), indent=1)
