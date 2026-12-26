package com.didyme.verbatim

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.didyme.verbatim.data.Prefs
import com.didyme.verbatim.recorder.CaptionService
import com.didyme.verbatim.recorder.Captions
import com.didyme.verbatim.recorder.Conversation
import com.didyme.verbatim.recorder.Processor
import com.didyme.verbatim.recorder.Recorder
import com.didyme.verbatim.recorder.RecorderState
import com.didyme.verbatim.recorder.RecordingService
import com.didyme.verbatim.ui.*
import kotlinx.coroutines.launch

/** Écrans de l'application (navigation simple, pile gérée à la main). */
sealed interface Screen {
    data object Library : Screen
    data object Recording : Screen
    data class Player(val id: Long, val atMs: Long?) : Screen
    data object Languages : Screen
    data object Settings : Screen
    data object Captions : Screen
    data object Lab : Screen
    data object Conversation : Screen
}

class MainActivity : ComponentActivity() {
    private val vm: BenchViewModel by viewModels()
    private val stack = mutableStateListOf<Screen>(Screen.Library)
    private var captionSheet by mutableStateOf(false)
    private var importing by mutableStateOf<Uri?>(null)
    private var labTab by mutableIntStateOf(0)

    private val pickImport = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let { importing = it } }
    private val pickLabFile = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let(::openLabFile) }
    private val labMic = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> if (ok) vm.startLive() }
    private val recordPermissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r ->
        if (r[Manifest.permission.RECORD_AUDIO] == true) startRecording() else Toast.makeText(this, L("Le micro est nécessaire pour enregistrer", "The microphone is needed to record"), Toast.LENGTH_LONG).show()
    }

    private val conversationMic = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) go(Screen.Conversation) else Toast.makeText(this, L("Le micro est nécessaire pour la conversation", "The microphone is needed for conversation mode"), Toast.LENGTH_LONG).show()
    }

    private fun openConversation() {
        CaptionService.stop(this) // la conversation a besoin des mêmes modèles, et du silence
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) go(Screen.Conversation)
        else conversationMic.launch(Manifest.permission.RECORD_AUDIO)
    }

    private fun go(s: Screen) { stack.add(s) }
    private fun back() { if (stack.size > 1) stack.removeAt(stack.lastIndex) else finish() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        handleShare(intent)
        if (savedInstanceState == null) handleCaptions(intent)
        lifecycleScope.launch { Processor.get(this@MainActivity).recover() }
        // Retour dans l'application pendant un enregistrement : on rouvre l'écran d'enregistrement.
        if (Recorder.get(this).state.value.phase != RecorderState.Phase.IDLE) go(Screen.Recording)
        // Même chose pour une conversation (téléphone tourné, thème changé) : elle n'est gardée qu'à la fermeture.
        else if (Conversation.current != null) go(Screen.Conversation)

        setContent {
            val settings by Prefs.get(this).settings.collectAsStateWithLifecycle()
            val dark = when (settings.theme) { "dark" -> true; "light" -> false; else -> isSystemInDarkTheme() }
            // Barres système assorties au papier (ou à la nuit).
            LaunchedEffect(dark) {
                val p = if (dark) CarnetDark else CarnetLight
                val style = if (dark) SystemBarStyle.dark(p.paper.toArgb()) else SystemBarStyle.light(p.paper.toArgb(), p.paper.toArgb())
                enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
            }
            VerbatimTheme(dark) {
                val models by vm.models.collectAsStateWithLifecycle()
                val rec by Recorder.get(this).state.collectAsStateWithLifecycle()
                val bench by vm.benchUi.collectAsStateWithLifecycle()
                val live by vm.liveUi.collectAsStateWithLifecycle()
                val file by vm.fileUi.collectAsStateWithLifecycle()
                // Écran allumé pendant l'enregistrement, les mesures et les téléchargements.
                val busy = rec.phase != RecorderState.Phase.IDLE || bench.running || live.running || file.running || models.any { it.downloading }
                LaunchedEffect(busy) {
                    if (busy) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                }
                Box(Modifier.fillMaxSize().background(Ink.Paper)) {
                    when (val s = stack.last()) {
                        Screen.Library -> LibraryScreen(
                            onOpen = { id, at -> go(Screen.Player(id, at)) },
                            onRecord = ::requestRecording,
                            onShowRecording = { go(Screen.Recording) },
                            onImport = { pickImport.launch(arrayOf("audio/*", "video/*", "application/ogg")) },
                            onSettings = { go(Screen.Settings) },
                            onLanguages = { go(Screen.Languages) },
                            onConversation = ::openConversation,
                            onCaptions = { if (Captions.state.value != null) CaptionService.stop(this@MainActivity) else startActivity(Intent(this@MainActivity, CaptionActivity::class.java)) },
                            onCaptionSheet = { captionSheet = true },
                            // Une langue (transcription) : Gemma, les traductions ou les voix déjà dans Réserve ne comptent pas.
                            noModel = models.none { it.installed && it.spec.isAsr },
                            installed = models.count { it.installed },
                        )
                        Screen.Recording -> RecordingScreen(onBack = ::back, onFinished = { id -> stack.removeAt(stack.lastIndex); go(Screen.Player(id, null)) }, onLanguages = { go(Screen.Languages) })
                        is Screen.Player -> key(s.id) { PlayerScreen(s.id, s.atMs, onBack = ::back, onLanguages = { go(Screen.Languages) }) }
                        Screen.Languages -> LanguagesScreen(vm, onBack = ::back, onLab = { labTab = 0; go(Screen.Lab) })
                        Screen.Settings -> SettingsScreen(vm, onBack = ::back, onLanguages = { go(Screen.Languages) }, onLab = { labTab = 1; go(Screen.Lab) }, onCaptions = { go(Screen.Captions) })
                        Screen.Captions -> CaptionSettingsScreen(onBack = ::back, onSettings = { if (stack.getOrNull(stack.size - 2) == Screen.Settings) back() else go(Screen.Settings) })
                        Screen.Lab -> Lab()
                        Screen.Conversation -> ConversationScreen(onBack = ::back, onLanguages = { go(Screen.Languages) })
                    }
                    if (captionSheet) CaptionSheet(models.count { it.installed },
                        onStart = { captionSheet = false; startActivity(Intent(this@MainActivity, CaptionActivity::class.java)) },
                        onInstall = { captionSheet = false; go(Screen.Languages) }, onDismiss = { captionSheet = false })
                    importing?.let { uri ->
                        ImportSheet(uri, onDismiss = { importing = null }) { lang, auto -> importing = null; import(uri, lang, auto) }
                    }
                }
            }
        }
    }

    /** Le Labo : l'ancien banc d'essai (modèles, banc, live, fichier, traduction, résumé), dans son thème sombre d'origine. */
    @Composable
    private fun Lab() {
        BackHandler(onBack = ::back)
        val bench by vm.benchUi.collectAsStateWithLifecycle()
        val live by vm.liveUi.collectAsStateWithLifecycle()
        val file by vm.fileUi.collectAsStateWithLifecycle()
        val models by vm.models.collectAsStateWithLifecycle()
        val translate by vm.translateUi.collectAsStateWithLifecycle()
        val summary by vm.summaryUi.collectAsStateWithLifecycle()
        MaterialTheme(colorScheme = darkColorScheme(primary = Color(0xFFE8B04A), background = Color(0xFF101012), surface = Color(0xFF101012))) {
            Scaffold(
                containerColor = Color(0xFF101012),
                bottomBar = {
                    NavigationBar {
                        listOf(L("Modèles", "Models"), L("Banc", "Bench"), "Live", L("Fichier", "File"), L("Traduire", "Translate"), L("Résumer", "Summarize")).forEachIndexed { i, label ->
                            NavigationBarItem(selected = labTab == i, onClick = { labTab = i }, icon = {}, label = { Text(label) })
                        }
                    }
                },
            ) { pad ->
                Box(Modifier.padding(pad).fillMaxSize()) {
                    when (labTab) {
                        0 -> ModelsScreen(vm, models)
                        1 -> BenchScreen(vm, bench, onCopy = ::copyReport, onShare = ::shareReport)
                        2 -> LiveScreen(vm, live, onStart = ::startLabLive)
                        3 -> FileScreen(vm, file, onPick = { pickLabFile.launch(arrayOf("audio/*", "video/*")) })
                        4 -> TranslateScreen(vm, translate)
                        5 -> SummaryScreen(vm, summary, models)
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleShare(intent)
        handleCaptions(intent)
    }

    override fun onResume() {
        super.onResume()
        if (RecordActivity.take()) recordNow()
    }

    /** L'enregistrement demandé par une autre appli de la famille. Rien de ce qui est en cours n'est interrompu. */
    private fun recordNow() = when {
        Recorder.get(this).state.value.phase != RecorderState.Phase.IDLE -> if (stack.last() != Screen.Recording) go(Screen.Recording) else Unit
        Conversation.current != null -> Toast.makeText(this, L("Une conversation est en cours : ferme-la pour enregistrer", "A conversation is in progress: close it to record"), Toast.LENGTH_LONG).show()
        else -> { importing = null; captionSheet = false; requestRecording() }
    }

    /** Venu des sous-titres : du panneau, de la notification, ou de la tuile quand il manque quelque chose. */
    private fun handleCaptions(intent: Intent?) {
        fun show(s: Screen) { if (stack.last() != s) go(s) }
        when (intent?.action) {
            CAPTIONS -> { captionSheet = true; while (stack.size > 1 && stack.last() != Screen.Recording && stack.last() != Screen.Conversation) stack.removeAt(stack.lastIndex) }
            CAPTION_STYLE -> show(Screen.Captions)
            LANGUAGES -> show(Screen.Languages)
        }
    }

    /** Fichier audio partagé depuis une autre application, ou ouvert avec Verbatim. */
    private fun handleShare(intent: Intent?) {
        val uri = when (intent?.action) {
            Intent.ACTION_SEND -> if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                else @Suppress("DEPRECATION") intent.getParcelableExtra(Intent.EXTRA_STREAM)
            Intent.ACTION_VIEW -> intent.data
            else -> null
        } ?: return
        importing = uri
        while (stack.size > 1 && stack.last() != Screen.Recording && stack.last() != Screen.Conversation) stack.removeAt(stack.lastIndex)
    }

    private fun import(uri: Uri, lang: String, auto: Boolean) {
        lifecycleScope.launch {
            runCatching { Processor.get(this@MainActivity).import(uri, lang, auto) }
                .onSuccess { id -> go(Screen.Player(id, null)) }
                .onFailure { Toast.makeText(this@MainActivity, L("Import impossible : ", "Import failed: ") + it.message, Toast.LENGTH_LONG).show() }
        }
    }

    private fun requestRecording() {
        val perms = buildList {
            add(Manifest.permission.RECORD_AUDIO)
            if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (perms.all { checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }) startRecording()
        else recordPermissions.launch(perms.toTypedArray())
    }

    private fun startRecording() {
        CaptionService.stop(this)
        Prefs.get(this).settings.value.let { Recorder.get(this).start(it.language, it.translateTo, it.autoLanguage) }
        RecordingService.start(this)
        go(Screen.Recording)
    }

    private fun openLabFile(uri: Uri) {
        val name = contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null } ?: L("fichier", "file")
        vm.updateFile { it.copy(uri = uri, name = name, output = "", stats = "") }
    }

    private fun startLabLive() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) vm.startLive() else labMic.launch(Manifest.permission.RECORD_AUDIO)
    }

    private fun copyReport() {
        getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(L("Rapport Verbatim", "Verbatim report"), vm.report()))
        Toast.makeText(this, L("Rapport copié", "Report copied"), Toast.LENGTH_SHORT).show()
    }

    private fun shareReport() {
        startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, vm.report()), L("Rapport", "Report")))
    }

    companion object {
        /** Ouvrir le panneau « Sous-titrer le téléphone », l'aspect des sous-titres, l'écran Langues. */
        const val CAPTIONS = "com.didyme.verbatim.CAPTIONS"
        const val CAPTION_STYLE = "com.didyme.verbatim.CAPTION_STYLE"
        const val LANGUAGES = "com.didyme.verbatim.LANGUAGES"
    }
}
