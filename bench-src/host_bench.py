"""Transcrit le corpus avec chaque modèle sur l'hôte : WER/CER de référence + textes (fixtures)."""
import json, subprocess, sys, time, os
import numpy as np, sherpa_onnx
from textnorm import normalize, edits

cat = {m["id"]: m for m in json.load(open("catalog.json"))}
corpus = json.load(open("corpus/corpus.json"))
THREADS = int(os.environ.get("THREADS", "8"))

def load(path):
    raw = subprocess.check_output(["ffmpeg", "-v", "error", "-i", path, "-f", "f32le", "-ac", "1", "-ar", "16000", "-"])
    return np.frombuffer(raw, dtype=np.float32)

def P(mid, role):
    f = next(f for f in cat[mid]["files"] if f["role"] == role)
    return f"models/{mid}/{f['path']}"

def recognizer(mid, lang):
    e = cat[mid]["engine"]
    if e == "whisper":
        return sherpa_onnx.OfflineRecognizer.from_whisper(P(mid, "encoder"), P(mid, "decoder"), P(mid, "tokens"), language=lang, num_threads=THREADS)
    if e == "transducer":
        return sherpa_onnx.OfflineRecognizer.from_transducer(P(mid, "encoder"), P(mid, "decoder"), P(mid, "joiner"), P(mid, "tokens"), num_threads=THREADS, model_type="nemo_transducer")
    if e == "canary":
        return sherpa_onnx.OfflineRecognizer.from_nemo_canary(P(mid, "encoder"), P(mid, "decoder"), P(mid, "tokens"), src_lang=lang, tgt_lang=lang, num_threads=THREADS)
    if e == "qwen3":
        return sherpa_onnx.OfflineRecognizer.from_qwen3_asr(P(mid, "convFrontend"), P(mid, "encoder"), P(mid, "decoder"), f"models/{mid}/tokenizer", num_threads=THREADS)
    if e == "cohere":
        return sherpa_onnx.OfflineRecognizer.from_cohere_transcribe(P(mid, "encoder"), P(mid, "decoder"), P(mid, "tokens"), language=lang, num_threads=THREADS)
    if e == "omnilingual":
        return sherpa_onnx.OfflineRecognizer.from_omnilingual_asr_ctc(P(mid, "model"), P(mid, "tokens"), num_threads=THREADS)
    if e == "zipformer-streaming":
        return sherpa_onnx.OnlineRecognizer.from_transducer(P(mid, "tokens"), P(mid, "encoder"), P(mid, "decoder"), P(mid, "joiner"), num_threads=THREADS)
    raise ValueError(e)

def transcribe(rec, mid, audio):
    if cat[mid]["streaming"]:
        s = rec.create_stream()
        s.accept_waveform(16000, audio)
        s.accept_waveform(16000, np.zeros(int(0.8 * 16000), dtype=np.float32))
        s.input_finished()
        while rec.is_ready(s): rec.decode_stream(s)
        return rec.get_result(s)
    s = rec.create_stream()
    s.accept_waveform(16000, audio)
    rec.decode_stream(s)
    return s.result.text

results = json.load(open("host_results.json")) if os.path.exists("host_results.json") else {}
for mid in sys.argv[1:]:
    for lang in cat[mid]["languages"]:
        key = f"{mid}/{lang}"
        if key in results: continue
        t0 = time.time(); rec = recognizer(mid, lang); load_s = time.time() - t0
        rows, we, wn, ce, cn, audio_s, dec_s = [], 0, 0, 0, 0, 0.0, 0.0
        for c in (c for c in corpus if c["lang"] == lang):
            a = load("corpus/" + c["file"])
            t = time.time(); hyp = transcribe(rec, mid, a).strip(); dt = time.time() - t
            r, h = normalize(c["text"]), normalize(hyp)
            we += edits(r, h); wn += len(r)
            rc, hc = list(" ".join(r)), list(" ".join(h)); ce += edits(rc, hc); cn += len(rc)
            audio_s += len(a) / 16000; dec_s += dt
            rows.append({"id": c["id"], "hyp": hyp})
        results[key] = {"wer": we / wn, "cer": ce / cn, "rtf": dec_s / audio_s, "load_s": load_s, "rows": rows}
        print(f"{key:24} WER {100*we/wn:5.1f} %  CER {100*ce/cn:5.1f} %  RTF(hôte,{THREADS}t) {dec_s/audio_s:.3f}", flush=True)
        json.dump(results, open("host_results.json", "w"), ensure_ascii=False, indent=1)
        del rec
