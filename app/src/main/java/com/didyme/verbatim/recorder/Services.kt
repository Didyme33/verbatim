package com.didyme.verbatim.recorder

import com.didyme.verbatim.L
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import com.didyme.verbatim.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

private const val CHANNEL = "work"

private fun Context.channel() {
    getSystemService(NotificationManager::class.java).createNotificationChannel(
        NotificationChannel(CHANNEL, L("Enregistrement et transcription", "Recording and transcription"), NotificationManager.IMPORTANCE_LOW),
    )
}

private fun Context.notification(title: String, text: String, progress: Int? = null, stopAction: Boolean = false): Notification {
    val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE)
    return Notification.Builder(this, CHANNEL)
        .setSmallIcon(com.didyme.verbatim.R.drawable.ic_notif)
        .setContentTitle(title)
        .setContentText(text)
        .setContentIntent(open)
        .setOngoing(true)
        .setOnlyAlertOnce(true)
        .apply { if (progress != null) setProgress(100, progress, false) }
        .apply {
            if (stopAction) {
                val stop = PendingIntent.getService(this@notification, 1, Intent(this@notification, RecordingService::class.java).setAction(RecordingService.ACTION_STOP), PendingIntent.FLAG_IMMUTABLE)
                addAction(Notification.Action.Builder(null, L("Arrêter", "Stop"), stop).build())
            }
        }
        .build()
}

/**
 * Service de premier plan (type micro) : garde l'enregistrement actif écran éteint ou application
 * en arrière-plan. Il suit l'état du [Recorder] et s'arrête de lui-même quand l'enregistrement se termine.
 */
class RecordingService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var collecting = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val recorder = Recorder.get(this)
        if (intent?.action == ACTION_STOP) { recorder.stop(); return START_NOT_STICKY }
        channel()
        startForeground(1, notification(L("Enregistrement", "Recording"), L("Démarrage…", "Starting…"), stopAction = true), ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        if (collecting) return START_NOT_STICKY
        collecting = true
        scope.launch {
            recorder.state.collect { s ->
                if (s.phase == RecorderState.Phase.IDLE) stopSelf()
                else {
                    val t = s.elapsedSec.toInt()
                    val status = if (s.phase == RecorderState.Phase.PAUSED) L("En pause", "Paused") else L("Enregistrement", "Recording")
                    getSystemService(NotificationManager::class.java).notify(1, notification("$status · %d:%02d".format(t / 60, t % 60), s.lines.lastOrNull()?.text ?: "", stopAction = true))
                }
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() { scope.cancel(); super.onDestroy() }

    companion object {
        const val ACTION_STOP = "stop"
        fun start(context: Context) = context.startForegroundService(Intent(context, RecordingService::class.java))
    }
}

/**
 * Service de premier plan pour l'encodage et la passe finale (une heure d'audio ≈ 10 à 20 min
 * de calcul) : type « traitement média » sur Android 15+, « synchronisation » avant.
 */
class ProcessingService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var running = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        channel()
        val type = if (Build.VERSION.SDK_INT >= 35) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING else ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        startForeground(2, notification(L("Transcription", "Transcription"), L("En attente…", "Waiting…")), type)
        if (running) return START_NOT_STICKY
        running = true
        val processor = Processor.get(this)
        scope.launch {
            combine(processor.state, Recorder.get(this@ProcessingService).state) { p, r -> p to r }.collect { (p, r) ->
                if (p.queued == 0) { stopSelf(); return@collect }
                val text = when {
                    r.phase != RecorderState.Phase.IDLE -> L("En pause pendant l'enregistrement", "Paused while recording")
                    p.step.isEmpty() -> L("En attente…", "Waiting…")
                    else -> "${Processor.stepName(p.step)} · %d %%".format((p.progress * 100).toInt())
                }
                getSystemService(NotificationManager::class.java).notify(2, notification("Transcription (${p.queued})", text, (p.progress * 100).toInt()))
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() { scope.cancel(); super.onDestroy() }
}
