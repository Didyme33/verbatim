package com.didyme.verbatim.recorder

import android.annotation.SuppressLint
import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.service.quicksettings.TileService
import android.util.Log
import com.didyme.verbatim.CaptionTile
import com.didyme.verbatim.L
import com.didyme.verbatim.Lang
import com.didyme.verbatim.MainActivity
import com.didyme.verbatim.R
import com.didyme.verbatim.data.Prefs
import com.didyme.verbatim.data.Settings
import com.didyme.verbatim.engine.AutoLive
import com.didyme.verbatim.engine.Chinese
import com.didyme.verbatim.engine.Engines
import com.didyme.verbatim.engine.LANGUAGE_NAMES
import com.didyme.verbatim.engine.LiveTranscriber
import com.didyme.verbatim.engine.ModelChoice
import com.didyme.verbatim.engine.SAMPLE_RATE
import com.didyme.verbatim.engine.StreamingEngine
import com.didyme.verbatim.engine.TimedText
import com.didyme.verbatim.ui.CaptionWindows
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.math.abs

/**
 * Une phrase sous-titrée ; [lang] null : trop courte pour dire sa langue. [shown] : ce qui en est déjà à l'écran, de 0 à 1.
 * Une phrase qu'on n'a pas vue s'écrire arrive d'un bloc : elle se montre mot à mot, sans quoi son début serait passé avant d'être lu.
 */
data class CaptionLine(val id: Int, val text: String, val lang: String?, val translation: String? = null, val shown: Float = 1f)

/** Ce qui empêche de sous-titrer. */
sealed interface CaptionProblem {
    /** Une appli joue du son, mais Android ne nous donne que du silence : elle interdit la capture. */
    data object Blocked : CaptionProblem
    /** Il manque de quoi transcrire la langue choisie, ou la détecter. */
    data object NoModel : CaptionProblem
    data class NoTranslation(val from: String, val to: String) : CaptionProblem
    data class Failed(val message: String) : CaptionProblem
}

data class CaptionState(
    /** Langue parlée imposée, ou null : détectée. */
    val from: String? = null,
    /** La langue en cours : imposée, ou entendue. */
    val heard: String? = from,
    /** Langue de la traduction, ou null. */
    val to: String? = null,
    val ready: Boolean = false,
    val paused: Boolean = false,
    /** Plus rien n'est dit depuis un moment : les sous-titres s'effacent. */
    val quiet: Boolean = false,
    val lines: List<CaptionLine> = emptyList(),
    /** La phrase en cours, et sa traduction provisoire. */
    val partial: String = "",
    val draft: String = "",
    val problem: CaptionProblem? = null,
) {
    /** Les dernières phrases et celle en cours ; l'affichage n'en garde que la fin. */
    fun original(): String = join(lines.map { cut(it.text, it.shown) } + partial.takeIf { it != "…" }.orEmpty())

    /** La même chose traduite ; une phrase qui n'a pas à l'être, ou pas encore, reste telle quelle. Null : rien à traduire. */
    fun translated(): String? {
        if (to == null) return null
        val foreign = lines.any { it.lang != null && it.lang != to } || partial.isNotEmpty() && partial != "…" && heard != null && heard != to
        if (!foreign) return null
        return join(lines.map { cut(it.translation ?: if (it.lang == null || it.lang == to) it.text else "", it.shown) } + if (heard == to) partial.takeIf { it != "…" }.orEmpty() else draft)
    }

    companion object {
        /** Phrases gardées : de quoi remplir trois lignes, même avec des phrases courtes. */
        const val KEPT = 4

        /** Le début de [text], en mots entiers. */
        fun cut(text: String, part: Float): String {
            val n = (text.length * part).toInt()
            return when {
                part >= 1f || n >= text.length -> text
                n == 0 -> ""
                text[n] == ' ' || Chinese.isHan(text[n - 1]) -> text.take(n)
                else -> text.take(text.lastIndexOf(' ', n).coerceAtLeast(0))
            }
        }

        fun join(parts: List<String>): String {
            val sb = StringBuilder()
            for (p in parts) {
                if (p.isBlank()) continue
                if (sb.isNotEmpty() && !(Chinese.isHan(p.first()) || sb.last() in "。，！？；：")) sb.append(' ')
                sb.append(p.trim())
            }
            return sb.toString()
        }
    }
}

/**
 * Sous-titre le son du téléphone : ce que jouent les autres applis, capté par Android (AudioPlaybackCapture) avec l'accord
 * de l'utilisateur, transcrit comme un enregistrement en direct et traduit phrase par phrase. Rien n'est écrit : ni le son, ni
 * le texte. Android ne prête ni les appels, ni les applis qui l'interdisent.
 */
class Captions(private val context: Context, private val projection: MediaProjection) {
    private val prefs = Prefs.get(context)
    private val recorder = Recorder.get(context)
    private val translation = TranslationService.get(context)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val infer = Executors.newSingleThreadExecutor { Thread(it, "captions") }.asCoroutineDispatcher()
    /** Dix secondes au plus : en retard, mieux vaut sauter un passage que sous-titrer le passé. */
    private val audio = Channel<FloatArray>(100, BufferOverflow.DROP_OLDEST)
    @Volatile private var next = 0
    @Volatile private var spokeAt = SystemClock.elapsedRealtime()
    @Volatile private var soundAt = SystemClock.elapsedRealtime()

    fun start() {
        val s = prefs.settings.value
        _state.value = CaptionState(from = s.captionLang, to = s.captionTarget)
        scope.launch(Dispatchers.IO) {
            try { capture() } catch (e: CancellationException) { throw e } catch (e: Throwable) {
                Log.w("Captions", "capture", e)
                put { it.copy(problem = CaptionProblem.Failed(e.message ?: e.toString())) }
            }
        }
        scope.launch(infer) { while (isActive) listen() }
        scope.launch { follow() }
        scope.launch { watch() }
        scope.launch { pace() }
    }

    fun close() {
        scope.cancel()
        translation.endLines()
        // Le fil de transcription finit sa phrase et ferme ses modèles.
        (infer.executor as ExecutorService).shutdown()
        _state.value = null
    }

    private fun put(f: (CaptionState) -> CaptionState) = _state.update { it?.let(f) }

    // --- Le son ----------------------------------------------------------------------------------

    @SuppressLint("MissingPermission")
    private suspend fun capture() {
        val config = AudioPlaybackCaptureConfiguration.Builder(projection)
            .addMatchingUsage(AudioAttributes.USAGE_MEDIA).addMatchingUsage(AudioAttributes.USAGE_GAME).addMatchingUsage(AudioAttributes.USAGE_UNKNOWN).build()
        val chunk = SAMPLE_RATE / 10
        val rec = AudioRecord.Builder().setAudioPlaybackCaptureConfig(config)
            .setAudioFormat(AudioFormat.Builder().setSampleRate(SAMPLE_RATE).setChannelMask(AudioFormat.CHANNEL_IN_MONO).setEncoding(AudioFormat.ENCODING_PCM_FLOAT).build())
            .setBufferSizeInBytes(chunk * 4 * 8).build()
        try {
            rec.startRecording()
            val buf = FloatArray(chunk)
            while (currentCoroutineContext().isActive) {
                val n = rec.read(buf, 0, buf.size, AudioRecord.READ_BLOCKING)
                if (n < 0) error("AudioRecord $n")
                if (n == 0) { delay(20); continue }
                if ((0 until n).any { abs(buf[it]) > 1e-4f }) soundAt = SystemClock.elapsedRealtime()
                if (_state.value?.paused != true) audio.trySend(buf.copyOf(n))
            }
        } finally {
            rec.release()
        }
    }

    // --- Le texte --------------------------------------------------------------------------------

    /** Transcrit jusqu'à ce que la langue choisie change. */
    private suspend fun listen() {
        val from = _state.value?.from
        val installed = recorder.installed()
        val spec = model(from, recorder)
        if (spec == null) {
            put { it.copy(problem = CaptionProblem.NoModel) }
            while (_state.value?.let { it.from == from } == true && model(from, recorder) == null) { audio.tryReceive(); delay(300) }
            put { it.copy(problem = null) }
            return
        }
        try {
            val engine = if (from == null) Engines.detecting(spec, installed, recorder.store, ModelChoice.THREADS) else Engines.create(spec, recorder.store, from, ModelChoice.THREADS)
            engine.use {
                val live = if (from == null) AutoLive(context.assets, engine, prefs.settings.value.captionHeard, MAX_SPEECH) { l ->
                    installed.firstOrNull { it.id == "kroko-$l" }?.let { Engines.create(it, recorder.store, l, ModelChoice.THREADS) as StreamingEngine }
                } else LiveTranscriber.create(context.assets, engine, MAX_SPEECH)
                live.use { t ->
                    val base = next
                    if (t is AutoLive) {
                        put { it.copy(heard = t.language) }
                        t.onLanguage = { l -> put { it.copy(heard = l, draft = "") }; prefs.update { it.copy(captionHeard = l) } }
                        t.onRelabel = { i, l -> relabel(base + i, l) }
                    }
                    t.onPartial = { p -> if (p.isNotEmpty()) spoke(); put { it.copy(partial = p, draft = if (p.isEmpty()) "" else it.draft) } }
                    t.onFinal = ::said
                    put { it.copy(ready = true) }
                    while (currentCoroutineContext().isActive && _state.value?.from == from) t.accept(withTimeoutOrNull(300) { audio.receive() } ?: continue)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            Log.w("Captions", "transcription", e)
            put { it.copy(problem = CaptionProblem.Failed(e.message ?: e.toString())) }
            while (_state.value?.from == from) delay(300)
            put { it.copy(problem = null) }
        }
    }

    private fun spoke() {
        spokeAt = SystemClock.elapsedRealtime()
        put { if (it.quiet || it.problem == CaptionProblem.Blocked) it.copy(quiet = false, problem = it.problem.takeIf { p -> p != CaptionProblem.Blocked }) else it }
    }

    private fun said(t: TimedText) {
        spoke()
        val id = next++
        put { s ->
            val lang = t.lang ?: s.from
            // La traduction provisoire reste en attendant la bonne.
            s.copy(lines = (s.lines + CaptionLine(id, t.text, lang, s.draft.ifBlank { null }.takeIf { lang != s.to }, shown = if (s.partial.length > 1) 1f else 0f)).takeLast(CaptionState.KEPT), partial = "", draft = "")
        }
        translate(id)
    }

    /** Montre peu à peu les phrases arrivées d'un bloc, un peu plus vite qu'on ne parle, et bien plus vite en cas de retard. */
    private suspend fun pace() {
        while (true) {
            delay(100)
            val late = _state.value?.lines?.filter { it.shown < 1f } ?: return
            val line = late.firstOrNull() ?: continue
            spokeAt = SystemClock.elapsedRealtime()
            val speed = if (late.size > 1) 45f else 22f
            change(line.id) { it.copy(shown = (it.shown + 0.1f * speed / maxOf(it.text.length, it.translation?.length ?: 0, 1)).coerceAtMost(1f)) }
        }
    }

    /** La langue s'est confirmée à la phrase suivante : celle-ci était déjà dans la nouvelle. */
    private fun relabel(id: Int, lang: String) {
        change(id) { it.copy(lang = lang, translation = null) }
        translate(id)
    }

    private fun change(id: Int, f: (CaptionLine) -> CaptionLine) = put { s -> s.copy(lines = s.lines.map { if (it.id == id) f(it) else it }) }

    // --- La traduction -----------------------------------------------------------------------------

    /** Bergamot tout de suite, puis Gemma sur le Tensor G6, comme pour un enregistrement. */
    private fun translate(id: Int) {
        scope.launch {
            val s = _state.value ?: return@launch
            val line = s.lines.firstOrNull { it.id == id } ?: return@launch
            val tgt = s.to ?: return@launch
            val src = line.lang ?: return@launch
            if (src == tgt) return@launch
            if (!translation.canTranslate(src, tgt)) { put { it.copy(problem = CaptionProblem.NoTranslation(src, tgt)) }; return@launch }
            put { if (it.problem is CaptionProblem.NoTranslation) it.copy(problem = null) else it }
            fun show(t: String) = put { now -> if (now.to != tgt) now else now.copy(lines = now.lines.map { if (it.id == id && it.lang == src) it.copy(translation = t) else it }) }
            try {
                show(translation.translate(listOf(line.text), src, tgt).first())
                translation.refineLine(line.text, src, tgt)?.let { (better, _) -> show(better) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                Log.w("Captions", "traduction", e)
            }
        }
    }

    /** La phrase en cours, traduite au fil de l'eau. */
    private suspend fun follow() {
        var last = ""
        while (true) {
            delay(400)
            val s = _state.value ?: return
            val src = s.heard ?: continue
            val tgt = s.to ?: continue
            val p = s.partial
            if (p == last || p.length < 6 || src == tgt || !translation.canTranslate(src, tgt)) continue
            last = p
            val at = next
            val t = try { translation.translate(listOf(p), src, tgt).first() } catch (e: CancellationException) { throw e } catch (e: Throwable) { continue }
            put { if (next == at && it.partial.isNotEmpty() && it.to == tgt) it.copy(draft = t) else it }
        }
    }

    /** Efface les sous-titres quand plus rien n'est dit, et reconnaît une appli qui interdit la capture. */
    private suspend fun watch() {
        val am = context.getSystemService(AudioManager::class.java)
        var playing = 0L
        while (true) {
            delay(500)
            val now = SystemClock.elapsedRealtime()
            playing = if (am.isMusicActive) (if (playing == 0L) now else playing) else 0L
            val blocked = blocked(playing, soundAt, now)
            put { s ->
                when {
                    s.paused || !s.ready -> { spokeAt = now; s }
                    blocked && s.problem == null -> s.copy(problem = CaptionProblem.Blocked)
                    !blocked && s.problem == CaptionProblem.Blocked -> s.copy(problem = null)
                    now - spokeAt > QUIET_MS && !s.quiet -> s.copy(quiet = true, lines = emptyList(), partial = "", draft = "")
                    else -> s
                }
            }
        }
    }

    // --- Ce que change l'utilisateur ------------------------------------------------------------------

    fun pause(on: Boolean) = put { it.copy(paused = on, quiet = false) }

    fun speak(lang: String?) {
        prefs.update { it.copy(captionLang = lang) }
        put { if (it.from == lang) it else it.copy(from = lang, heard = lang ?: it.heard, ready = false, quiet = false, lines = emptyList(), partial = "", draft = "", problem = null) }
    }

    fun translateTo(lang: String?) {
        prefs.update { it.copy(captionTranslate = lang != null, captionTo = lang ?: it.captionTo) }
        put { s -> s.copy(to = lang, draft = "", lines = s.lines.map { it.copy(translation = null) }, problem = s.problem.takeIf { it !is CaptionProblem.NoTranslation }) }
        _state.value?.lines?.forEach { translate(it.id) }
    }

    companion object {
        /** Une phrase plus longue est coupée là : des sous-titres ne peuvent pas attendre. */
        private const val MAX_SPEECH = 5f
        private const val QUIET_MS = 7_000L
        private const val BLOCKED_MS = 8_000L

        /**
         * Une appli joue depuis [playing] (0 : aucune) et rien ne nous en est parvenu : elle interdit sans doute la capture.
         * Si on l'a déjà entendue, ce n'est qu'un silence : beaucoup de lecteurs gardent leur sortie ouverte pendant une pause.
         */
        internal fun blocked(playing: Long, soundAt: Long, now: Long) = playing != 0L && soundAt < playing && now - playing > BLOCKED_MS

        private val _state = MutableStateFlow<CaptionState?>(null)
        /** Les sous-titres en cours, ou null. */
        val state: StateFlow<CaptionState?> = _state.asStateFlow()

        /** Le modèle qui transcrit [from], ou détecte la langue (null). */
        fun model(from: String?, recorder: Recorder) = recorder.installed().let { inst -> if (from == null) inst.firstOrNull { it.id == ModelChoice.AUTO } else ModelChoice.live(from, inst) }

        /** Peut-on traduire vers [to] ce qui se dit en [from], ou dans au moins une langue si elle est détectée ? */
        fun canTranslate(from: String?, to: String, t: TranslationService) = if (from != null) from == to || t.canTranslate(from, to) else LANGUAGE_NAMES.keys.any { it != to && t.canTranslate(it, to) }

        /** Tout est là pour commencer avec ces réglages. */
        fun ready(s: Settings, recorder: Recorder, t: TranslationService) = model(s.captionLang, recorder) != null && s.captionTarget.let { it == null || canTranslate(s.captionLang, it, t) }
    }
}

/** La langue des sous-titres traduits, ou null s'ils ne le sont pas. */
val Settings.captionTarget: String? get() = if (captionTranslate) captionTo ?: Lang.current else null

/** Garde les sous-titres en vie par-dessus les autres applis. */
class CaptionService : Service() {
    private val main = Handler(Looper.getMainLooper())
    private var projection: MediaProjection? = null
    private var captions: Captions? = null
    private var windows: CaptionWindows? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        @Suppress("DEPRECATION") val grant = intent?.takeIf { it.action != STOP }?.getParcelableExtra<Intent>(GRANT)
        if (grant == null || projection != null) { if (intent?.action == STOP || projection == null) finish(); return START_NOT_STICKY }
        startForeground(ID, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        val p = try { getSystemService(MediaProjectionManager::class.java).getMediaProjection(Activity.RESULT_OK, grant)!! } catch (e: Exception) { Log.w("Captions", "accord", e); finish(); return START_NOT_STICKY }
        projection = p
        p.registerCallback(callback, main)
        val c = Captions(applicationContext, p).also { it.start() }
        captions = c
        windows = CaptionWindows(this, CaptionWindows.Actions(c::speak, c::translateTo, c::pause, ::finish, ::open)).also { it.show() }
        tile(this)
        return START_NOT_STICKY
    }

    private val callback = object : MediaProjection.Callback() { override fun onStop() = finish() }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        windows?.layout()
    }

    private fun open(action: String) = startActivity(Intent(this, MainActivity::class.java).setAction(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))

    private fun notification(): Notification {
        getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel(CHANNEL, L("Sous-titres", "Captions"), NotificationManager.IMPORTANCE_LOW))
        val stop = PendingIntent.getService(this, 3, Intent(this, CaptionService::class.java).setAction(STOP), PendingIntent.FLAG_IMMUTABLE)
        val open = PendingIntent.getActivity(this, 4, Intent(this, MainActivity::class.java).setAction(MainActivity.CAPTION_STYLE), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_captions)
            .setContentTitle(L("Verbatim sous-titre le téléphone", "Verbatim is captioning the phone"))
            .setContentText(L("Rien n'est enregistré", "Nothing is recorded"))
            .setContentIntent(open).setOngoing(true)
            .addAction(Notification.Action.Builder(null, L("Arrêter", "Stop"), stop).build())
            .build()
    }

    /** Sur le fil principal. */
    private fun finish() {
        windows?.close(); windows = null
        captions?.close(); captions = null
        projection?.let { p -> projection = null; p.unregisterCallback(callback); p.stop() }
        stopSelf()
    }

    override fun onDestroy() {
        finish()
        tile(this)
        super.onDestroy()
    }

    companion object {
        private const val GRANT = "accord"
        private const val STOP = "com.didyme.verbatim.CAPTIONS_STOP"
        private const val CHANNEL = "captions"
        private const val ID = 3

        fun start(ctx: Context, grant: Intent) { ctx.startForegroundService(Intent(ctx, CaptionService::class.java).putExtra(GRANT, grant)) }

        fun stop(ctx: Context) { if (Captions.state.value != null) ctx.startService(Intent(ctx, CaptionService::class.java).setAction(STOP)) }

        /** La tuile des Réglages rapides relit son état. */
        private fun tile(ctx: Context) = runCatching { TileService.requestListeningState(ctx, ComponentName(ctx, CaptionTile::class.java)) }
    }
}
