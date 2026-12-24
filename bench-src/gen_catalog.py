"""Génère catalog.json (source unique des modèles) : fichiers, tailles, SHA-256.
Les SHA-256 des gros fichiers viennent de l'API HF (oid LFS) ; ceux des petits
fichiers non-LFS sont calculés ici après téléchargement."""
import gzip, hashlib, json, os, re, urllib.parse, urllib.request

EU5 = ["fr", "en", "de", "pl", "cs"]  # modèles du banc initial (écartés ou non mesurés ailleurs)
# Les 11 langues de l'app (06/10/2026) ; Parakeet v3 couvre 25 langues européennes dont celles-ci.
LANGS = ["fr", "en", "es", "de", "it", "pt", "nl", "pl", "cs", "sk", "uk", "ru"]
M = [
    # id, nom, moteur, repo, {rôle: fichier}, langues, langue forcée ?, streaming ?, note
    ("whisper-tiny", "Whisper tiny", "whisper", "csukuangfj/sherpa-onnx-whisper-tiny",
     {"encoder": "tiny-encoder.int8.onnx", "decoder": "tiny-decoder.int8.onnx", "tokens": "tiny-tokens.txt"}, EU5, True, False),
    ("whisper-base", "Whisper base", "whisper", "csukuangfj/sherpa-onnx-whisper-base",
     {"encoder": "base-encoder.int8.onnx", "decoder": "base-decoder.int8.onnx", "tokens": "base-tokens.txt"}, EU5, True, False),
    ("whisper-small", "Whisper small", "whisper", "csukuangfj/sherpa-onnx-whisper-small",
     {"encoder": "small-encoder.int8.onnx", "decoder": "small-decoder.int8.onnx", "tokens": "small-tokens.txt"}, EU5, True, False),
    ("whisper-turbo", "Whisper large-v3 turbo", "whisper", "csukuangfj/sherpa-onnx-whisper-turbo",
     {"encoder": "turbo-encoder.int8.onnx", "decoder": "turbo-decoder.int8.onnx", "tokens": "turbo-tokens.txt"}, EU5, True, False),
    ("parakeet-v3", "Parakeet TDT 0.6B v3", "transducer", "csukuangfj/sherpa-onnx-nemo-parakeet-tdt-0.6b-v3-int8",
     {"encoder": "encoder.int8.onnx", "decoder": "decoder.int8.onnx", "joiner": "joiner.int8.onnx", "tokens": "tokens.txt"}, LANGS, False, False),
    ("canary-180m", "Canary 180M flash", "canary", "csukuangfj/sherpa-onnx-nemo-canary-180m-flash-en-es-de-fr-int8",
     {"encoder": "encoder.int8.onnx", "decoder": "decoder.int8.onnx", "tokens": "tokens.txt"}, ["fr", "en", "de", "es"], True, False),
    ("qwen3-0.6b", "Qwen3-ASR 0.6B", "qwen3", "csukuangfj2/sherpa-onnx-qwen3-asr-0.6B-int8-2026-03-25",
     {"convFrontend": "conv_frontend.onnx", "encoder": "encoder.int8.onnx", "decoder": "decoder.int8.onnx",
      "tokenizer/merges.txt": "tokenizer/merges.txt", "tokenizer/tokenizer_config.json": "tokenizer/tokenizer_config.json",
      "tokenizer/vocab.json": "tokenizer/vocab.json"}, EU5, False, False),
    ("cohere-2b", "Cohere Transcribe 2B", "cohere", "csukuangfj2/sherpa-onnx-cohere-transcribe-14-lang-int8-2026-04-01",
     {"encoder": "encoder.int8.onnx", "encoderData": "encoder.int8.onnx.data", "decoder": "decoder.int8.onnx", "tokens": "tokens.txt"},
     ["fr", "en", "es", "de", "it", "pt", "nl", "pl"], True, False),
    ("omnilingual-300m", "Omnilingual ASR 300M", "omnilingual", "csukuangfj/sherpa-onnx-omnilingual-asr-1600-languages-300M-ctc-int8-2025-11-12",
     {"model": "model.int8.onnx", "tokens": "tokens.txt"}, EU5, False, False),
]
for lang in ["fr", "en", "de", "es"]:
    M.append((f"kroko-{lang}", f"Kroko streaming {lang.upper()}", "zipformer-streaming",
              f"csukuangfj/sherpa-onnx-streaming-zipformer-{lang}-kroko-2025-08-06",
              {"encoder": "encoder.onnx", "decoder": "decoder.onnx", "joiner": "joiner.onnx", "tokens": "tokens.txt"}, [lang], True, True))

out = []
for mid, name, engine, repo, roles, langs, forced, streaming in M:
    tree = {f["path"]: f for f in json.load(urllib.request.urlopen(
        f"https://huggingface.co/api/models/{repo}/tree/main?recursive=true")) if f["type"] == "file"}
    files = []
    for role, path in roles.items():
        f = tree[path]
        sha = (f.get("lfs") or {}).get("oid")
        if not sha:
            sha = hashlib.sha256(urllib.request.urlopen(f"https://huggingface.co/{repo}/resolve/{REV.get(repo, 'main')}/{path}").read()).hexdigest()
        files.append({"role": role, "path": path, "size": f["size"], "sha256": sha,
                      "url": f"https://huggingface.co/{repo}/resolve/{REV.get(repo, 'main')}/{path}"})
    size = sum(f["size"] for f in files)
    out.append({"id": mid, "name": name, "kind": "asr", "engine": engine, "languages": langs, "forcedLanguage": forced,
                "streaming": streaming, "sizeBytes": size, "files": files})
    print(f"{mid:18} {size/1e6:7.0f} Mo  {engine}")

# --- Traduction : Bergamot (Mozilla), un modèle par sens X↔EN, pivot par l'anglais pour le reste ---
# Mozilla publie ses modèles sur storage.googleapis.com (hôte Google, interdit au téléphone) ; on prend des
# copies Hugging Face, acceptées seulement si chaque fichier est identique à l'officiel : soit la copie déjà
# téléchargée chez Mozilla pour le banc (mt-bench/moz), soit l'officielle récupérée ici, côté PC.
MIRRORS = [("TiberiuCristianLeon/Bergamot", "base-memory/{p}/"), ("manateelazycat/firefox-translations-93-pairs", "{p}/")]
moz = json.load(open("../mt-bench/moz_models.json"))
# Versions épinglées : un dépôt modifié après coup (même nom, autre contenu) ferait échouer
# la vérification d'empreinte. Parakeet v3 int8 a été republié le 07/11/2026.
REV = {
    "csukuangfj/sherpa-onnx-nemo-parakeet-tdt-0.6b-v3-int8": "2bda32ec70b097a55adaa07d9a7173915b43cc78",
}


def tree(repo):
    return {f["path"]: f for f in json.load(urllib.request.urlopen(
        f"https://huggingface.co/api/models/{repo}/tree/main?recursive=true")) if f["type"] == "file"}
trees = {r: tree(r) for r, _ in MIRRORS}
def official(pair, name):
    """SHA-256 de toutes les versions officielles Mozilla du fichier `name` pour `pair`."""
    shas = set()
    local = f"../mt-bench/moz/{pair}/{name}"
    if os.path.exists(local): shas.add(hashlib.sha256(open(local, "rb").read()).hexdigest())
    for m in moz["models"].get(pair, []):
        for f in m["files"].values():
            if os.path.basename(f["path"]).removesuffix(".gz") != name: continue
            if f.get("uncompressedHash"): shas.add(f["uncompressedHash"])
            else: shas.add(hashlib.sha256(gzip.decompress(urllib.request.urlopen(f"{moz['baseUrl']}/{f['path']}").read())).hexdigest())
    return shas
for pair in [f"{l}-en" for l in LANGS if l != "en"] + [f"en-{l}" for l in LANGS if l != "en"]:
    src, tgt = pair.split("-"); code = src + tgt
    for repo, pat in MIRRORS:
        base = pat.format(p=code); t = trees[repo]
        names = {"model": f"model.{code}.intgemm.alphas.bin", "shortlist": f"lex.50.50.{code}.s2t.bin", "vocab": f"vocab.{code}.spm"}
        if not all(base + n in t for n in names.values()): continue
        files = []
        for role, n in names.items():
            f = t[base + n]; sha = f["lfs"]["oid"] if f.get("lfs") else None
            assert sha and sha in official(pair, n), f"{repo} {pair} {n} : différent de l'officiel Mozilla"
            files.append({"role": role, "path": n, "size": f["size"], "sha256": sha,
                          "url": f"https://huggingface.co/{repo}/resolve/{REV.get(repo, 'main')}/{base}{n}"})
        size = sum(f["size"] for f in files)
        out.append({"id": f"bergamot-{pair}", "name": f"Bergamot {src.upper()}→{tgt.upper()}", "kind": "mt", "engine": "bergamot",
                    "languages": [src, tgt], "forcedLanguage": True, "streaming": False, "sizeBytes": size, "files": files})
        print(f"bergamot-{pair:6} {size/1e6:7.0f} Mo  {repo}")
        break
    else:
        raise SystemExit(f"{pair} : aucun miroir Hugging Face identique à l'officiel")
# --- Synthèse vocale : Piper (VITS) via sherpa-onnx, une voix « medium » par langue ---
# espeak-ng-data (phonémisation, 355 fichiers, 17 Mo) est commun à toutes les voix : entrée séparée.
VOICES = {"fr": "fr_FR-siwis-medium", "en": "en_US-lessac-medium", "es": "es_ES-davefx-medium", "de": "de_DE-thorsten-medium",
          "it": "it_IT-paola-medium", "pt": "pt_BR-faber-medium", "nl": "nl_BE-nathalie-medium", "pl": "pl_PL-gosia-medium",
          "cs": "cs_CZ-jirka-medium", "sk": "sk_SK-lili-medium", "uk": "uk_UA-ukrainian_tts-medium", "ru": "ru_RU-irina-medium"}
def hf_files(repo, wanted):
    t = tree(repo); files = []
    for role, path in wanted:
        f = t[path]; sha = (f.get("lfs") or {}).get("oid")
        url = f"https://huggingface.co/{repo}/resolve/{REV.get(repo, 'main')}/{urllib.parse.quote(path)}"  # espaces, « ! »…
        if not sha:
            sha = hashlib.sha256(urllib.request.urlopen(url).read()).hexdigest()
        files.append({"role": role, "path": path, "size": f["size"], "sha256": sha, "url": url})
    return files
repo = f"csukuangfj/vits-piper-{VOICES['fr']}"
espeak = sorted(p for p in tree(repo) if p.startswith("espeak-ng-data/"))
files = hf_files(repo, [(p, p) for p in espeak])
out.append({"id": "espeak-ng-data", "name": "Données de prononciation (espeak-ng)", "kind": "tts-data", "engine": "espeak",
            "languages": LANGS, "forcedLanguage": True, "streaming": False, "sizeBytes": sum(f["size"] for f in files), "files": files})
print(f"espeak-ng-data     {sum(f['size'] for f in files)/1e6:7.0f} Mo  {len(files)} fichiers")
# Toutes les voix « medium » publiées pour nos langues (07/10/2026), sauf les « glados » (voix de jeu robotisée).
# La voix par défaut de chaque langue garde l'id `piper-<lang>` (déjà installée chez l'utilisateur) ;
# les autres : `piper-<lang>-<nom>`. Nom affiché : « Siwis · France ».
REGIONS = {"FR": "France", "US": "États-Unis", "GB": "Royaume-Uni", "ES": "Espagne", "MX": "Mexique", "DE": "Allemagne",
           "IT": "Italie", "BR": "Brésil", "PT": "Portugal", "BE": "Belgique", "NL": "Pays-Bas", "PL": "Pologne",
           "CZ": "Tchéquie", "SK": "Slovaquie", "UA": "Ukraine", "RU": "Russie"}
voices = sorted({m["id"].removeprefix("csukuangfj/vits-piper-") for m in json.load(urllib.request.urlopen(
    "https://huggingface.co/api/models?author=csukuangfj&search=vits-piper&limit=1000"))
    if re.fullmatch(r"csukuangfj/vits-piper-[a-z]{2}_[A-Z]{2}-[a-z_]+-medium", m["id"])})
for voice in voices:
    lang, region = voice[:2], voice[3:5]
    nick = voice.split("-")[1]
    if lang not in LANGS or "glados" in nick: continue
    files = hf_files(f"csukuangfj/vits-piper-{voice}", [("model", f"{voice}.onnx"), ("tokens", "tokens.txt")])
    size = sum(f["size"] for f in files)
    vid = f"piper-{lang}" if VOICES[lang] == voice else f"piper-{lang}-{nick.replace('_', '-')}"
    out.append({"id": vid, "name": f"{nick.replace('_', ' ').title()} · {REGIONS.get(region, region)}", "kind": "tts", "engine": "piper",
                "languages": [lang], "forcedLanguage": True, "streaming": False, "sizeBytes": size, "files": files})
    print(f"{vid:28} {size/1e6:5.0f} Mo  {voice}")

# --- Traduction « précision maximale » (option, après coup) : TranslateGemma 4B via llama.cpp ---
# Banc PC (42 paires) : chrF égal à Bergamot ou un peu en dessous, mais reformule plus librement
# (le chrF le pénalise) ; ~60× plus lent. Proposé en téléchargement facultatif, comme Cohere pour la transcription.
files = hf_files("mradermacher/translategemma-4b-it-GGUF", [("model", "translategemma-4b-it.Q4_K_M.gguf")])
out.append({"id": "translategemma-4b", "name": "TranslateGemma 4B", "kind": "llm", "engine": "llama",
            "languages": LANGS, "forcedLanguage": True, "streaming": False, "sizeBytes": files[0]["size"], "files": files})
print(f"translategemma-4b  {files[0]['size']/1e6:7.0f} Mo")

# --- Résumé (après coup) : LLM généralistes via llama.cpp, à départager au Labo sur le Pixel ---
# Q4_0 plutôt que Q4_K_M : llama.cpp le réarrange pour les instructions i8mm/dotprod d'ARM (préremplissage plus rapide).
for mid, name, repo, path in [
    ("gemma-4-e2b", "Gemma 4 E2B", "ggml-org/gemma-4-E2B-it-GGUF", "gemma-4-E2B-it-Q4_0.gguf"),
    ("gemma-4-e4b", "Gemma 4 E4B", "ggml-org/gemma-4-E4B-it-GGUF", "gemma-4-E4B-it-Q4_0.gguf"),
    ("qwen3.5-2b", "Qwen3.5 2B", "unsloth/Qwen3.5-2B-GGUF", "Qwen3.5-2B-Q4_0.gguf"),
    ("qwen3.5-4b", "Qwen3.5 4B", "unsloth/Qwen3.5-4B-GGUF", "Qwen3.5-4B-Q4_0.gguf"),
]:
    files = hf_files(repo, [("model", path)])
    out.append({"id": mid, "name": name, "kind": "llm", "engine": "llama",
                "languages": LANGS, "forcedLanguage": False, "streaming": False, "sizeBytes": files[0]["size"], "files": files})
    print(f"{mid:18} {files[0]['size']/1e6:7.0f} Mo")

# Même Gemma 4 E2B au format LiteRT-LM (Google AI Edge) : CPU (XNNPack) ou GPU (OpenCL), au choix au Labo.
files = hf_files("litert-community/gemma-4-E2B-it-litert-lm", [("model", "gemma-4-E2B-it.litertlm")])
out.append({"id": "gemma-4-e2b-litert", "name": "Gemma 4 E2B · LiteRT", "kind": "llm", "engine": "litert",
            "languages": LANGS, "forcedLanguage": False, "streaming": False, "sizeBytes": files[0]["size"], "files": files})
print(f"gemma-4-e2b-litert {files[0]['size']/1e6:7.0f} Mo")

json.dump(out, open("catalog.json", "w"), indent=1)
