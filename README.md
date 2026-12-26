# Verbatim

<p align="center">
  <img src="docs/captures/lecteur.png" width="270" alt="Un enregistrement transcrit par Parakeet, avec sa forme d'onde">
  <img src="docs/captures/traduction.png" width="270" alt="La transcription et sa traduction anglaise par Bergamot, côte à côte">
  <img src="docs/captures/resume.png" width="270" alt="Le résumé écrit par Gemma 4 sur le téléphone">
</p>

<p align="center"><sub>Captures sur émulateur : extraits audio du corpus FLEURS, transcrits, traduits et résumés hors ligne.</sub></p>

[English](#english) · [Français](#français)

## English

**Voice recorder, transcription, translation and summary — 100% offline, on Android.**

Verbatim records, transcribes live, translates, reads aloud and summarizes, without ever sending
the audio or the text off the phone. Designed for a Pixel running GrapheneOS, **without any
Google service**: Google's Recorder, done its own way, and locally.

> A personal app, not published on any store.

### Install and get updates

Verbatim comes in two versions; pick one once and for all:

| | **Standalone** | **With Réserve** |
|---|---|---|
| For whom | Verbatim on its own | Verbatim alongside Touche or Glyphe |
| Models | Downloaded by Verbatim | Lent by [Réserve](https://github.com/Didyme33/reserve), shared between the apps |
| Network permission | Yes, for models only | None |
| File | `verbatim-standalone-X.Y.Z.apk` | `verbatim-X.Y.Z.apk` |

You switch from one to the other by installing the other APK on top, without losing anything.

1. Install [Obtainium](https://github.com/ImranR98/Obtainium/releases/latest) (`app-arm64-v8a-release.apk` on almost every recent phone). It follows GitHub releases and offers each new version.
2. On the phone, open one of these links, then tap *Import* and *Install*:
   - **[Verbatim standalone](https://apps.obtainium.imranr.dev/redirect?r=obtainium%3A%2F%2Fapp%2F%257B%2522id%2522%253A%2522com.didyme.verbatim%2522%252C%2522url%2522%253A%2522https%253A%252F%252Fgithub.com%252FDidyme33%252Fverbatim%2522%252C%2522author%2522%253A%2522Didyme33%2522%252C%2522name%2522%253A%2522Verbatim%2522%252C%2522additionalSettings%2522%253A%2522%257B%255C%2522apkFilterRegEx%255C%2522%253A%255C%2522standalone%257Cautonome%255C%2522%252C%255C%2522invertAPKFilter%255C%2522%253Afalse%257D%2522%257D)**
   - **[Verbatim with Réserve](https://apps.obtainium.imranr.dev/redirect?r=obtainium%3A%2F%2Fapp%2F%257B%2522id%2522%253A%2522com.didyme.verbatim%2522%252C%2522url%2522%253A%2522https%253A%252F%252Fgithub.com%252FDidyme33%252Fverbatim%2522%252C%2522author%2522%253A%2522Didyme33%2522%252C%2522name%2522%253A%2522Verbatim%2522%252C%2522additionalSettings%2522%253A%2522%257B%255C%2522apkFilterRegEx%255C%2522%253A%255C%2522standalone%257Cautonome%255C%2522%252C%255C%2522invertAPKFilter%255C%2522%253Atrue%257D%2522%257D)**, then [add Réserve as well](https://apps.obtainium.imranr.dev/redirect?r=obtainium://add/https://github.com/Didyme33/reserve): it downloads and lends the models.

Without Obtainium: the APK from the [latest release](https://github.com/Didyme33/verbatim/releases/latest), installed by hand (again for every version).
The APK is built for arm64 processors: almost every Android phone since 2017.

SHA-256 fingerprint of the signing certificate, shown by Obtainium on the app's page:
`B7:40:FE:EE:D7:AD:22:89:50:0B:9E:36:4A:0F:8E:DF:F1:C4:1A:1C:B6:E6:61:DB:0C:7F:3B:91:9E:ED:E8:B5`.
Versions older than 20 December 2026 were signed with another key: uninstall such a version before installing the new one.

### What it does

| | |
|---|---|
| 🎙️ **Record** | Starts instantly, Opus-compressed audio, real waveform (peaks in dB), markers placed while recording. An assistant signed with the same key can also ask for it; no other app can. |
| ✍️ **Transcribe live** | Text appears while you speak, then a more accurate, punctuated **final pass** once the recording ends. |
| 🧭 **Detect the language** | The spoken language is recognized on its own, **sentence by sentence**: switch from French to English midway and the transcription follows, and each sentence is translated from its own language. |
| 📥 **Import** | Audio files shared from another app, language detected or chosen. |
| 🔁 **Review** | Synchronized playback (the word you hear is underlined), text correction, full-text search across the whole library. |
| 🌍 **Translate** | Live (split screen original / translation) or afterwards; Original · Translation · Side by side views; Bergamot translates at once, then **Gemma**, if installed, takes over sentence by sentence (on the Tensor G6 of a Pixel 11 when possible); *Stop* keeps what is done. Optional “maximum accuracy” retranslation. |
| 🗣️ **Converse** | One tap from the home screen, next to Record. Face-to-face mode: each person has their own mic and language, and the translation is read aloud. When you close it, you choose whether to keep the text in the library (voices are never recorded). Three engines can translate, and you can switch during the conversation, for instance when a sentence was not understood: the last one is then translated again. **Gemma on the Tensor G6** (Pixel 11) answers fast, **TranslateGemma** is made for translation but slower, **Bergamot** is the lightest. The first two avoid the detour through English, and use about 1.3 and 2.5 GB of memory. On a phone without the Tensor G6 model, the regular **Gemma** takes its place, on the processor and more slowly. |
| 💬 **Caption the phone** | The sound of a video, a podcast or a game, written over the app you are using, in the spoken language (detected or chosen) and, if you like, translated below in larger type. One tap on the captions changes the languages or the size, pauses or stops; drag them to move them. Position, font, size, color, background and number of lines are in the settings; a Quick Settings tile starts them. Nothing is recorded. |
| 📝 **Summarize** | Structured summary of a meeting, a voice note or a conversation, on the **Tensor G6** of a Pixel 11, otherwise on the phone's **GPU** or CPU, your choice. |
| 🌙 **Night notebook** | Light paper-and-ink theme, and its dark counterpart. |
| 🇬🇧🇫🇷 **English or French** | The interface is in French on a phone set to French, in English otherwise; either can be forced in the settings. |

**13 languages**: French, English, Spanish, German, Italian, Portuguese, Polish, Czech, Slovak, Ukrainian, Dutch, Russian, Chinese (Mandarin) — for transcription, translation (all pairs) and voice.

### Privacy

- **Nothing leaves the phone.** Audio, transcripts, translations and summaries stay on the device.
- **Version with Réserve: no network permission.** The models live in
  [Réserve](https://github.com/Didyme33/reserve), the model app shared by Verbatim, Touche and
  Glyphe: it downloads them (Hugging Face only, **SHA-256** checksum verified) and lends them. What
  Verbatim records or transcribes therefore cannot leave the phone, not even by mistake.
- **Standalone version**: Verbatim downloads its models itself, with the same guarantees (HTTPS to
  Hugging Face only, every host checked, redirects included; SHA-256 of every file; resume after a
  dropped connection). The network is used for nothing else: all the network code lives in
  `app/src/autonome/`, absent from the version with Réserve. If Réserve is installed, the
  standalone version goes through it for new models.
- **No Google service, no telemetry**, no SDK that calls the network.
- **Captions** need two authorizations from Android: sharing what the phone plays, asked every time, and
  displaying over other apps. Android words the first one as recording the screen; Verbatim only takes the
  sound, never the image, and keeps neither the sound nor the text. Android does not lend the sound of
  calls, nor of apps that forbid it (Chrome does).
- Models install on demand, language by language, from the *Languages* screen. Nothing downloads
  without your consent.

The technical documentation below (engines and models, architecture, build) is in French.

---

## Français

**Dictaphone, transcription, traduction et résumé — 100 % hors ligne, sur Android.**

Verbatim enregistre, transcrit en direct, traduit, lit à voix haute et résume, sans jamais envoyer l'audio ni le texte hors du téléphone. Pensé pour un Pixel sous GrapheneOS, **sans aucun service Google** : c'est l'Enregistreur de Google, à sa sauce, et en local.

> Application personnelle, non publiée sur un store.

---

## Installer et recevoir les mises à jour

Verbatim existe en deux versions, à choisir une fois pour toutes :

| | **Autonome** | **Avec Réserve** |
|---|---|---|
| Pour qui | Verbatim seule | Verbatim avec Touche ou Glyphe |
| Modèles | Téléchargés par Verbatim | Prêtés par [Réserve](https://github.com/Didyme33/reserve), partagés entre les applis |
| Permission Réseau | Oui, pour les modèles seulement | Aucune |
| Fichier | `verbatim-standalone-X.Y.Z.apk` | `verbatim-X.Y.Z.apk` |

On passe de l'une à l'autre en installant l'autre APK par-dessus, sans rien perdre.

1. Installer [Obtainium](https://github.com/ImranR98/Obtainium/releases/latest) (`app-arm64-v8a-release.apk` sur presque tous les téléphones récents). Il suit les releases GitHub et propose chaque nouvelle version.
2. Sur le téléphone, ouvrir l'un de ces liens, puis toucher *Importer* et *Installer* :
   - **[Verbatim autonome](https://apps.obtainium.imranr.dev/redirect?r=obtainium%3A%2F%2Fapp%2F%257B%2522id%2522%253A%2522com.didyme.verbatim%2522%252C%2522url%2522%253A%2522https%253A%252F%252Fgithub.com%252FDidyme33%252Fverbatim%2522%252C%2522author%2522%253A%2522Didyme33%2522%252C%2522name%2522%253A%2522Verbatim%2522%252C%2522additionalSettings%2522%253A%2522%257B%255C%2522apkFilterRegEx%255C%2522%253A%255C%2522standalone%257Cautonome%255C%2522%252C%255C%2522invertAPKFilter%255C%2522%253Afalse%257D%2522%257D)**
   - **[Verbatim avec Réserve](https://apps.obtainium.imranr.dev/redirect?r=obtainium%3A%2F%2Fapp%2F%257B%2522id%2522%253A%2522com.didyme.verbatim%2522%252C%2522url%2522%253A%2522https%253A%252F%252Fgithub.com%252FDidyme33%252Fverbatim%2522%252C%2522author%2522%253A%2522Didyme33%2522%252C%2522name%2522%253A%2522Verbatim%2522%252C%2522additionalSettings%2522%253A%2522%257B%255C%2522apkFilterRegEx%255C%2522%253A%255C%2522standalone%257Cautonome%255C%2522%252C%255C%2522invertAPKFilter%255C%2522%253Atrue%257D%2522%257D)**, puis [ajouter aussi Réserve](https://apps.obtainium.imranr.dev/redirect?r=obtainium://add/https://github.com/Didyme33/reserve) : c'est elle qui télécharge et prête les modèles.

Sans Obtainium : l'APK de la [dernière release](https://github.com/Didyme33/verbatim/releases/latest), à installer à la main (et à refaire à chaque version).
L'APK est compilé pour les processeurs arm64 : c'est le cas de presque tous les téléphones Android depuis 2017.

Empreinte SHA-256 du certificat de signature, affichée par Obtainium sur la fiche de l'appli :
`B7:40:FE:EE:D7:AD:22:89:50:0B:9E:36:4A:0F:8E:DF:F1:C4:1A:1C:B6:E6:61:DB:0C:7F:3B:91:9E:ED:E8:B5`.
Les versions antérieures au 20/12/2026 étaient signées avec une autre clé : désinstaller une telle version avant d'installer la nouvelle.

## Ce que fait l'application

| | |
|---|---|
| 🎙️ **Enregistrer** | Démarrage immédiat, audio compressé en Opus, forme d'onde réelle (crêtes en dB), repères posés pendant l'enregistrement. Une assistante signée avec la même clé peut aussi le demander ; aucune autre appli ne le peut. |
| ✍️ **Transcrire en direct** | Texte qui s'affiche pendant qu'on parle, puis une **passe finale** plus précise et ponctuée une fois l'enregistrement terminé. |
| 🧭 **Détecter la langue** | Langue parlée reconnue d'elle-même, **phrase par phrase** : si l'on passe du français à l'anglais en cours de route, la transcription suit, et chaque phrase se traduit depuis sa propre langue. |
| 📥 **Importer** | Fichiers audio partagés depuis une autre app, langue détectée ou choisie. |
| 🔁 **Relire** | Lecture synchronisée (le mot entendu est souligné), correction du texte, recherche plein texte dans toute la bibliothèque. |
| 🌍 **Traduire** | En direct (écran partagé original / traduction) ou après coup ; vues Original · Traduction · Côte à côte ; Bergamot traduit tout de suite, puis **Gemma**, s'il est installé, reprend phrase par phrase (sur le Tensor G6 d'un Pixel 11 si possible) ; *Arrêter* garde ce qui est fait. Retraduction « précision maximale » en option. |
| 🗣️ **Converser** | Un appui depuis l'accueil, à côté d'Enregistrer. Mode face à face : chacun son micro, sa langue, et la traduction lue à voix haute. En fermant, vous choisissez de garder ou non le texte dans la bibliothèque (les voix ne sont jamais enregistrées). Trois moteurs peuvent traduire, et l'on en change pendant la conversation, par exemple quand une phrase n'a pas été comprise : la dernière est alors reprise. **Gemma sur le Tensor G6** (Pixel 11) répond vite, **TranslateGemma** est fait pour traduire mais plus lent, **Bergamot** est le plus léger. Les deux premiers évitent le détour par l'anglais, et occupent environ 1,3 et 2,5 Go de mémoire. Sans le modèle du Tensor G6, le **Gemma** ordinaire prend sa place, sur le processeur et plus lentement. |
| 💬 **Sous-titrer le téléphone** | Le son d'une vidéo, d'un podcast ou d'un jeu, écrit par-dessus l'appli du moment, dans la langue parlée (détectée ou choisie) et, si l'on veut, traduit dessous en plus grand. Un appui sur les sous-titres change les langues ou la taille, met en pause ou arrête ; on les déplace en les glissant. Position, police, taille, couleur, fond et nombre de lignes se règlent ; une tuile des Réglages rapides les lance. Rien n'est enregistré. |
| 📝 **Résumer** | Résumé structuré d'une réunion, d'une note vocale ou d'une conversation, sur le **Tensor G6** d'un Pixel 11, sinon sur le **GPU** du téléphone ou le CPU, au choix. |
| 🌙 **Carnet de nuit** | Thème papier/encre clair, et son pendant sombre. |
| 🇫🇷🇬🇧 **Français ou anglais** | L'interface est en français sur un téléphone en français, en anglais sinon ; l'un ou l'autre peut être imposé dans les réglages. |

**13 langues** : français, anglais, espagnol, allemand, italien, portugais, polonais, tchèque, slovaque, ukrainien, néerlandais, russe, chinois (mandarin) — en transcription, en traduction (toutes les paires) et en voix.

---

## Confidentialité

- **Rien ne sort du téléphone.** L'audio, les transcriptions, les traductions et les résumés restent sur l'appareil.
- **Version avec Réserve : aucune permission Réseau** (depuis la 0.8). Les modèles sont rangés dans
  [Réserve](https://github.com/Didyme33/reserve), l'app de modèles commune à Verbatim, Touche et Glyphe :
  c'est elle qui les télécharge (Hugging Face seulement, empreinte **SHA-256** vérifiée) et qui les
  prête. Ce que Verbatim enregistre ou transcrit ne peut donc pas quitter le téléphone, même par erreur.
- **Version autonome** (depuis la 0.10) : Verbatim télécharge ses modèles elle-même, avec les mêmes
  garanties (HTTPS vers Hugging Face seulement, chaque hôte vérifié, redirections comprises ; empreinte
  SHA-256 de chaque fichier ; reprise après coupure). Le réseau ne sert qu'à ça : tout le code réseau
  tient dans `app/src/autonome/` (`Net.kt`, `ModelDownloads.kt`), absent de la version avec Réserve.
  Si Réserve est installée, la version autonome passe par elle pour les nouveaux modèles.
- **Aucun service Google, aucune télémétrie**, aucun SDK qui appelle le réseau.
- **Les sous-titres** demandent deux autorisations à Android : le partage de ce que joue le téléphone,
  redemandé à chaque fois, et l'affichage par-dessus les autres applis. Android parle, pour la première,
  d'enregistrer l'écran ; Verbatim ne prend que le son, jamais l'image, et ne garde ni le son ni le texte.
  Android ne prête ni le son des appels, ni celui des applis qui l'interdisent (c'est le cas de Chrome).
- Les modèles s'installent à la demande, langue par langue, depuis l'écran *Langues* : « installer »
  ouvre la feuille de Réserve (ou, en version autonome sans Réserve, lance le téléchargement).
  Rien ne se télécharge sans accord.

### Modèles empruntés à Réserve

Android interdit à une app d'ouvrir par son chemin un fichier rangé chez une autre. Réserve donne
donc à Verbatim les **descripteurs** des fichiers d'un modèle, et une petite couche native
(`app/src/main/cpp/reserve_fs.c`) les présente aux moteurs (sherpa-onnx, LiteRT-LM, Bergamot,
llama.cpp) sous `/reserve/<modèle>/…`, en remplaçant leurs appels `open`, `fopen`, `stat`… Chaque
ouverture reçoit un descripteur neuf de Réserve. Les modèles installés avant la 0.8 restent lisibles
sur place jusqu'à ce que Réserve les reprenne (copie vérifiée, puis effacement chez Verbatim).
Ces descripteurs sont demandés par un lien *instable* avec Réserve (0.8.1) : avec un lien stable,
Android arrêtait aussi Verbatim chaque fois qu'il arrêtait Réserve en arrière-plan.

---

## Moteurs et modèles

| Rôle | Moteur | Modèle |
|---|---|---|
| Transcription en direct | [sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx) | Kroko streaming (FR, EN, DE, ES) ; Parakeet v3 par pauses pour les autres langues, SenseVoiceSmall pour le chinois |
| Transcription finale | sherpa-onnx | NVIDIA Parakeet TDT 0.6B v3 ; SenseVoiceSmall (Alibaba) pour le chinois |
| Précision maximale (option) | sherpa-onnx | Cohere Transcribe 2B |
| Détection de parole | sherpa-onnx | Silero VAD (+ contrôle de gain automatique) |
| Langue parlée (détectée) | Verbatim | Parakeet v3 transcrit sans qu'on lui donne la langue ; un classifieur de n-grammes de lettres (`assets/langid.txt`, 250 Ko) lit sa sortie, phrase par phrase ; Kroko de la langue en cours pour le texte en continu. Si SenseVoice est installé, il écoute chaque phrase d'abord, et n'est gardé que s'il a vraiment entendu du chinois |
| Traduction | [Bergamot](https://github.com/mozilla/translations) (Mozilla, natif) | Modèles Firefox Translations, pivot par l'anglais ; un petit lexique pour les formules de politesse isolées, entre le chinois et le français ou l'anglais |
| Traduction « précision max. » (option) | [llama.cpp](https://github.com/ggml-org/llama.cpp) | TranslateGemma 4B (Q4_K_M), après coup ou, au choix, en conversation ; la consigne de chaque sens de traduction reste en mémoire d'une phrase à l'autre |
| Traduction reprise par Gemma (v0.18, réglable) | LiteRT-LM | Gemma 4 E2B préparé par Google pour le Tensor G6, sinon le Gemma ordinaire sur le processeur ; sinon Bergamot, qui garde aussi le tchèque, le slovaque et ce qui part vers l'ukrainien, où Gemma perd des points de chrF (tchèque 11 à 13, slovaque 8 à 22, vers l'ukrainien 1 à 6) (`Translator.gemmaSuits`). La puce est laissée de côté une journée après deux arrêts brutaux |
| Synthèse vocale | sherpa-onnx | Voix Piper (58 voix, 13 langues) |
| Résumé | [LiteRT-LM](https://github.com/google-ai-edge/LiteRT-LM) (Tensor G6, GPU ou CPU) | Gemma 4 E2B ; sur le Tensor G6, 4 096 jetons au lieu de 8 192, donc plus de parties ; le Gemma ordinaire prend la suite s'il échoue |

Le catalogue complet (≈ 95 entrées, URL, tailles, empreintes) est généré par `bench-src/gen_catalog.py` dans `app/src/main/assets/catalog.json`.

### Quelques mesures

Taux d'erreur de mots en français (FLEURS, 20 phrases) :

| Cohere 2B | Parakeet v3 | Kroko | Whisper small |
|---|---|---|---|
| **6,9 %** | 9,8 % | 12,2 % | 16,7 % |

Langue parlée, sur la sortie réelle de Parakeet (30 phrases FLEURS par langue, 12 langues) : **351/360** phrases entières bien reconnues (Whisper tiny, qui écoute l'audio : 307/360) ; suites de phrases en 14 changements de langue, tchèque et slovaque côte à côte : **84/84**.

Chinois (FLEURS, 100 phrases, sur PC) : SenseVoiceSmall se trompe sur **7,3 %** des caractères, 3,5 % sans compter les phrases qui contiennent des chiffres ou des mots en lettres latines. En langue détectée, 60 extraits chinois sur 60 sont reconnus ; dans les 12 autres langues, aucune des 120 phrases entières n'est prise pour du chinois (1 sur 120 pour des extraits de 3 s).

Traduction (chrF moyen sur 110 paires, 100 phrases FLEURS) : **Bergamot 54,3** · Opus-MT 51,7 · NLLB 600M 51,7. Sur le Pixel, Parakeet transcrit environ **12× plus vite que le temps réel**.

---

## Architecture

```
app/src/main/java/com/didyme/verbatim/
├── engine/     Moteurs : catalogue, ModelStore (modèles locaux ou prêtés par Réserve), décodage audio,
│               VAD + segmentation, transcripteurs, Bergamot, Piper (Speech),
│               llama.cpp (Llm), LiteRT-LM (LiteLlm), Summarizer, SummaryText
├── recorder/   Enregistrement, passe finale reprenable, services de premier plan,
│               traduction, conversation, résumé (SummaryService), sous-titres (Captions :
│               son des autres applis par AudioPlaybackCapture, rien n'est écrit)
├── data/       Room (bibliothèque, segments, repères, traductions, résumés, FTS4), réglages
├── ui/         Jetpack Compose : bibliothèque, enregistrement, lecteur, conversation,
│               réglages, langues, fenêtres des sous-titres (CaptionWindows)
├── bench/      « Labo » : banc d'essai embarqué (vitesse, mémoire, qualité sur le téléphone)
└── ModelsExport.kt  transfert des anciens modèles vers Réserve (lecture seule, permission signature)

app/src/main/java/com/didyme/reserve/client/   emprunt à Réserve (repris du dépôt reserve)
app/src/main/cpp/reserve_fs.c                  couche native de prêt

native/
├── llama/      JNI llama.cpp (préremplissage par blocs, rappels au fil de l'eau, arrêt immédiat)
└── bergamot/   JNI Bergamot (service unique, ruy sur ARM)

bench-src/      Outils PC : génération du catalogue, téléchargement, bancs WER/chrF, corpus FLEURS
libs/           API Kotlin de sherpa-onnx
```

Principes : le moteur est mesuré avant d'écrire l'interface, chaque écran est maquetté et validé avant d'être codé, et les chiffres viennent de mesures, pas d'intuitions.

---

## Compiler

**Prérequis** : JDK 17, SDK Android (compileSdk 35, minSdk 29). Gradle 8.14.3 est fourni par le wrapper.

```sh
# APK de test (arm64 + x86_64 pour l'émulateur)
./gradlew assembleDebug

# APK release pour le téléphone (arm64 seul, minifié) : les deux versions
./gradlew -Ppixel assembleReserveRelease    # app/build/outputs/apk/reserve/release/
./gradlew -Ppixel assembleAutonomeRelease   # app/build/outputs/apk/autonome/release/

# Tests JVM (WER, rééchantillonnage, gabarits de prompt, analyse des résumés…)
./gradlew testReserveDebugUnitTest
```

Le catalogue des modèles (`app/src/main/assets/catalog.json`) est **celui de Réserve**, copié tel
quel : ses URL pointent sur des révisions vérifiées (`/resolve/<commit>/`), jamais sur `main`, sans
quoi un modèle mis à jour sur Hugging Face échouerait à la vérification SHA-256. Ne pas le
régénérer ici avec `bench-src/gen_catalog.py` sans reporter l'épinglage.

Avant un build, régénérer les données du Labo :

```sh
(cd bench-src && python3 export.py)
```

Les bibliothèques natives sont déjà compilées dans `app/src/main/jniLibs/`. Pour les reconstruire (NDK 29, CMake 3.31) :

```sh
native/llama/build.sh       # source llama.cpp : $LLAMA_SRC (défaut /data/src/llama.cpp)
native/bergamot/build.sh    # source : mozilla/translations/inference
```

> L'APK release est signé avec la clé de publication de Didyme33 (hors du dépôt ; `didyme.signing=<chemin de signing.properties>` dans `~/.gradle/gradle.properties`, sans quoi la release ne se construit pas) — la même que Réserve : c'est ce qui autorise le prêt des modèles (permission `signature`).

---

## Pile technique

Kotlin 2.4 · Jetpack Compose (Material 3) · Room 2.8 · Coroutines · AGP 8.13 · sherpa-onnx 1.13.8 · LiteRT-LM 0.20 · llama.cpp · Bergamot · NDK 29

## Licence

Code de Verbatim : GNU GPL v3 (`LICENSE`).

## Licences des composants

sherpa-onnx, LiteRT-LM et Gemma 4 : Apache 2.0 · llama.cpp : MIT · Bergamot : MPL 2.0 · SenseVoiceSmall : FunAudioLLM / FunASR, Alibaba Group, [FunASR Model License](https://github.com/QwenAudio/SenseVoice/blob/main/MODEL_LICENSE.md). Les enregistrements de la voix chinoise Xiao Ya sont réservés à un usage non commercial. Chaque modèle téléchargé garde sa propre licence (voir sa fiche Hugging Face).

Extraits audio de test (`app/src/main/assets/corpus/`, `bench-src/corpus/`) : FLEURS (Google), CC BY 4.0 — A. Conneau et al., « FLEURS: Few-shot Learning Evaluation of Universal Representations of Speech », 2022.
