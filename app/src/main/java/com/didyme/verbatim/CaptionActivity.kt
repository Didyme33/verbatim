package com.didyme.verbatim

import android.Manifest
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import com.didyme.verbatim.data.Prefs
import com.didyme.verbatim.recorder.CaptionService
import com.didyme.verbatim.recorder.Captions
import com.didyme.verbatim.recorder.Recorder
import com.didyme.verbatim.recorder.RecorderState
import com.didyme.verbatim.recorder.TranslationService

/**
 * L'étape avant les sous-titres, sans écran à elle : elle s'ouvre par-dessus la vidéo ou l'accueil, demande ce
 * qu'Android exige, puis disparaît. S'il manque quelque chose, elle mène au panneau « Sous-titrer le téléphone ».
 */
class CaptionActivity : ComponentActivity() {
    private val permissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r ->
        if (r[Manifest.permission.RECORD_AUDIO] == false) {
            Toast.makeText(this, L("Android range le son des applis sous la permission Micro : elle est nécessaire", "Android files app sound under the Microphone permission: it is needed"), Toast.LENGTH_LONG).show()
            finish()
        } else ask()
    }
    private val consent = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        r.data?.takeIf { r.resultCode == RESULT_OK }?.let { CaptionService.start(this, it) }
        finish()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) return // la question d'Android est encore à l'écran
        if (Captions.state.value != null) { finish(); return }
        if (Recorder.get(this).state.value.phase != RecorderState.Phase.IDLE) {
            Toast.makeText(this, L("Un enregistrement est en cours.", "A recording is in progress."), Toast.LENGTH_LONG).show()
            finish(); return
        }
        if (!Settings.canDrawOverlays(this) || !Captions.ready(Prefs.get(this).settings.value, Recorder.get(this), TranslationService.get(this))) {
            startActivity(Intent(this, MainActivity::class.java).setAction(MainActivity.CAPTIONS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            finish(); return
        }
        val need = buildList {
            add(Manifest.permission.RECORD_AUDIO)
            if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) ask() else permissions.launch(need.toTypedArray())
    }

    private fun ask() {
        val m = getSystemService(MediaProjectionManager::class.java)
        // Le son de tout le téléphone, sans avoir à choisir une appli. L'image n'est jamais demandée.
        consent.launch(if (Build.VERSION.SDK_INT >= 34) m.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay()) else m.createScreenCaptureIntent())
    }
}

/** La tuile des Réglages rapides : commence ou arrête les sous-titres sans quitter la vidéo. */
class CaptionTile : TileService() {
    override fun onStartListening() {
        qsTile?.apply { state = if (Captions.state.value != null) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE; updateTile() }
    }

    override fun onClick() {
        if (Captions.state.value != null) { CaptionService.stop(this); return }
        unlockAndRun {
            val i = Intent(this, CaptionActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (Build.VERSION.SDK_INT >= 34) startActivityAndCollapse(PendingIntent.getActivity(this, 5, i, PendingIntent.FLAG_IMMUTABLE))
            else @Suppress("DEPRECATION") startActivityAndCollapse(i)
        }
    }
}
