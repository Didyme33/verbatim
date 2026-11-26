"""Profils de langue de Verbatim (assets/langid.txt) : les 3000 n-grammes de lettres (1 à 3) les plus
fréquents de chaque langue, comptés sur les phrases du split *train* de FLEURS (aucune phrase commune
avec le test qui sert à mesurer, vérifié). Source : bench-data/langid/train.json (fetch_train.py).
Le découpage doit rester identique à SpokenLanguage.grams (Kotlin)."""
import json, re, collections, sys
TOP = 3000
train = json.load(open(sys.argv[1] if len(sys.argv) > 1 else "/data/home/didyme/verbatim/bench-data/langid/train.json"))

def grams(t):
    t = " " + re.sub(r" +", " ", "".join(c if c.isalpha() or c == "'" else " " for c in t.lower())).strip() + " "
    for n in (1, 2, 3):
        for i in range(len(t) - n + 1):
            g = t[i:i + n]
            if g.strip(): yield g

with open("../app/src/main/assets/langid.txt", "w") as out:
    for l, ss in train.items():
        c = collections.Counter(g for s in ss for g in grams(s))
        out.write(f"@{l}\t{sum(c.values())}\n")
        for g, k in c.most_common(TOP): out.write(f"{g}\t{k}\n")
