"""Exporte les résultats de l'hôte vers l'app : WER de référence (assets) et fixtures des tests."""
import json
r = json.load(open("host_results.json"))
# Transcriptions de l'hôte phrase par phrase : l'app recalcule le WER sur les mêmes phrases qu'elle.
json.dump({k: {row["id"]: row["hyp"] for row in v["rows"]} for k, v in r.items()},
          open("../app/src/main/assets/host_hyp.json", "w"), ensure_ascii=False)
json.dump({k: {"wer": v["wer"], "cer": v["cer"], "rows": v["rows"]} for k, v in r.items()},
          open("../app/src/test/resources/host_results.json", "w"), ensure_ascii=False)
print(len(r), "résultats exportés")
