package com.didyme.verbatim.engine

import android.content.Context
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import com.didyme.reserve.client.Reserve
import com.didyme.reserve.client.ReserveFs
import java.io.File
import java.io.FileInputStream
import java.security.MessageDigest
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Où sont les modèles. Deux sources, que les moteurs ne distinguent pas :
 *
 * - Un modèle rangé chez Verbatim (`filesDir/models/<id>/`) est lu sur place. Il y arrive par
 *   la variante **autonome**, qui le télécharge elle-même ([Autonomy]) ; ou il date d'avant la
 *   0.8, en attendant son transfert dans Réserve.
 * - Sinon, il est emprunté à Réserve : ses fichiers sont présentés aux moteurs sous
 *   `/reserve/<id>/…` par la couche native ReserveFs, branchée sur la bibliothèque du moteur.
 *
 * Les moteurs ne voient aucune différence : ils reçoivent un chemin, comme avant.
 */
class ModelStore private constructor(private val ctx: Context) {
    private val root = File(ctx.filesDir, "models")
    @Volatile private var inReserve: Set<String> = emptySet()
    /** Les modèles que Réserve connaît, installés ou non. */
    @Volatile private var known: Set<String> = emptySet()
    private val lent = HashSet<String>()
    private val hooked = HashSet<String>()
    private val listeners = CopyOnWriteArrayList<() -> Unit>()

    init {
        refresh()
        // Réserve prévient à chaque modèle installé, supprimé ou transféré.
        runCatching {
            ctx.contentResolver.registerContentObserver(Reserve.MODELS, true, object : ContentObserver(Handler(Looper.getMainLooper())) {
                override fun onChange(selfChange: Boolean) {
                    Thread { refresh(); listeners.forEach { it() } }.start()
                }
            })
        }
    }

    /** Relit la liste des modèles de Réserve (appelé aussi quand Réserve prévient). */
    fun refresh() {
        inReserve = Reserve.installed(ctx)
        known = try {
            ctx.contentResolver.query(Reserve.MODELS, null, null, null, null)?.use { c ->
                val id = c.getColumnIndexOrThrow("id")
                buildSet { while (c.moveToNext()) add(c.getString(id)) }
            }.orEmpty()
        } catch (_: Exception) { emptySet() }
        synchronized(lent) { lent.clear() } // un modèle réinstallé doit être emprunté à nouveau
    }

    fun addListener(l: () -> Unit) { listeners += l }

    /** Un modèle local vient d'arriver ou de partir (téléchargement de la variante autonome). */
    fun changed() = listeners.forEach { it() }

    /** Octets déjà présents chez Verbatim, partiels compris : pour afficher la reprise. */
    fun bytesPresent(model: ModelSpec): Long = model.files.sumOf { f ->
        val done = File(localDir(model), f.path)
        if (done.exists()) done.length() else File(localDir(model), f.path + ".part").let { if (it.exists()) it.length() else 0L }
    }

    /** Réserve est-elle installée ? */
    fun reserveAvailable() = Reserve.available(ctx)

    fun localDir(model: ModelSpec) = File(root, model.id)
    fun isLocal(model: ModelSpec) = File(localDir(model), ".ok").exists()
    fun inReserve(model: ModelSpec) = model.id in inReserve
    fun isInstalled(model: ModelSpec) = isLocal(model) || inReserve(model)
    /** Peut-on le proposer ? Une version plus ancienne de Réserve ignore les modèles récents : elle ne saurait pas les installer. */
    fun canInstall(model: ModelSpec) = if (reserveAvailable()) model.id in known else com.didyme.verbatim.BuildConfig.AUTONOMOUS

    /** Le dossier du modèle, réel ou prêté (`/reserve/<id>`). À n'appeler que sur un modèle installé. */
    fun dir(model: ModelSpec): File = if (isLocal(model)) localDir(model) else File(lend(model))

    fun path(model: ModelSpec, role: String) = File(dir(model), model.file(role).path).absolutePath

    /** Supprime la copie locale (celle de Réserve se gère dans Réserve). */
    fun delete(model: ModelSpec) { localDir(model).deleteRecursively() }

    /** Modèles encore rangés chez Verbatim (à transférer dans Réserve). */
    fun localModels(catalog: List<ModelSpec>) = catalog.filter(::isLocal)

    private fun lend(model: ModelSpec): String {
        synchronized(lent) {
            val dir = "/reserve/${model.id}"
            if (model.id in lent) return dir
            hookEngine(model.engine)
            Reserve.lend(ctx, model.id, purpose(model))
            lent += model.id
            return dir
        }
    }

    /** Branche la couche de prêt sur la bibliothèque native du moteur (une fois par processus). */
    private fun hookEngine(engine: String) {
        val libs = when (engine) {
            // Depuis LiteRT-LM 0.20, les poids externes sont lus par libLiteRt.so : on la branche aussi.
            "litert" -> listOf("LiteRt", "litertlm_jni")
            "llama" -> listOf("llama-jni")
            "bergamot" -> listOf("bergamot-jni")
            else -> listOf("onnxruntime", "sherpa-onnx-jni")
        }
        synchronized(hooked) {
            for (lib in libs) {
                if (lib in hooked) continue
                System.loadLibrary(lib)
                ReserveFs.hook("lib$lib.so")
                hooked += lib
            }
        }
    }

    /** L'usage affiché dans Réserve (« Verbatim · Résumé »). */
    private fun purpose(m: ModelSpec) = when (m.kind) {
        "asr" -> "Transcription"
        "mt" -> "Traduction"
        "tts", "tts-data" -> "Lecture à voix haute"
        else -> if (m.id.startsWith("translategemma")) "Traduction précise" else if (m.id == ChipGemma.ID) "Conversation" else "Résumé"
    }

    companion object {
        @Volatile private var instance: ModelStore? = null

        fun get(ctx: Context): ModelStore = instance ?: synchronized(this) {
            instance ?: ModelStore(ctx.applicationContext).also { instance = it }
        }

        fun sha256(file: File): String {
            val md = MessageDigest.getInstance("SHA-256")
            FileInputStream(file).use { input ->
                val buf = ByteArray(1 shl 20)
                while (true) { val n = input.read(buf); if (n < 0) break; md.update(buf, 0, n) }
            }
            return md.digest().joinToString("") { "%02x".format(it) }
        }
    }
}
