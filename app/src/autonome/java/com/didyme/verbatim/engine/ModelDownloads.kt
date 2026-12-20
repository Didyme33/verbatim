package com.didyme.verbatim.engine

import com.didyme.verbatim.L
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Handler
import android.os.Looper
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.util.concurrent.CopyOnWriteArrayList

/**
 * La file de téléchargement de la variante autonome : un modèle à la fois, sur un fil à part,
 * gardé en vie par [DownloadService] (écran éteint ou appli fermée).
 *
 * - Chaque fichier est contrôlé par SHA-256 avant d'être accepté ; un modèle n'est « installé »
 *   qu'une fois tous ses fichiers vérifiés (fichier témoin `.ok`, celui que lit [ModelStore]).
 * - Sans réseau, la file se met en pause et reprend seule ; une coupure ne fait rien perdre
 *   (reprise par `Range` sur le fichier `.part`).
 * - La file survit à l'arrêt du processus : elle est relue au démarrage suivant.
 */
class ModelDownloads private constructor(private val ctx: Context) : DownloadQueue {
    private val store = ModelStore.get(ctx)
    private val catalog: Map<String, ModelSpec> by lazy {
        Catalog.parse(ctx.assets.open("catalog.json").bufferedReader().readText()).associateBy { it.id }
    }
    private val main = Handler(Looper.getMainLooper())
    private val lock = Object()
    private val queue = LinkedHashMap<String, ModelSpec>()
    private val states = HashMap<String, Download>()
    private val listeners = CopyOnWriteArrayList<() -> Unit>()
    @Volatile private var cancelled: String? = null
    private var worker: Thread? = null

    private val cm = ctx.getSystemService(ConnectivityManager::class.java)
    @Volatile private var online = cm.activeNetwork?.let { cm.getNetworkCapabilities(it) }?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true

    private val saved = File(ctx.noBackupFilesDir, "downloads.txt")

    init {
        cm.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(network: Network, c: NetworkCapabilities) {
                online = c.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET); wake()
            }
            override fun onLost(network: Network) { online = false; wake() }
        })
        // Ce qui restait à télécharger au dernier arrêt.
        val pending = runCatching { saved.readLines() }.getOrDefault(emptyList()).mapNotNull { catalog[it.trim()] }
        if (pending.isNotEmpty()) enqueue(pending)
    }

    override fun addListener(l: () -> Unit) { listeners += l }
    private fun changed() = main.post { listeners.forEach { it() } }

    override fun snapshot(): Map<String, Download> = synchronized(lock) { HashMap(states) }

    override fun enqueue(models: List<ModelSpec>) {
        synchronized(lock) {
            for (m in models) {
                if (store.isInstalled(m) || queue.containsKey(m.id)) continue
                queue[m.id] = m
                states[m.id] = Download(store.bytesPresent(m), running = false)
            }
        }
        save()
        ensureWorker()
        changed()
    }

    override fun cancel(id: String) {
        val m = synchronized(lock) { states.remove(id); queue.remove(id) }
        save()
        if (m != null) {
            cancelled = id
            if (!store.isLocal(m)) store.localDir(m).deleteRecursively()
        }
        changed()
    }

    private fun save() {
        val ids = synchronized(lock) { queue.keys.toList() }
        runCatching { saved.writeText(ids.joinToString("\n")) }
    }

    private fun wake() {
        synchronized(lock) { lock.notifyAll() }
        changed()
    }

    private fun ensureWorker() {
        synchronized(lock) {
            if (queue.isEmpty()) return
            if (worker?.isAlive == true) { lock.notifyAll(); return }
            worker = Thread(::run, "verbatim-downloads").apply { isDaemon = true; start() }
        }
        runCatching { ctx.startForegroundService(Intent(ctx, DownloadService::class.java)) }
    }

    private fun run() {
        while (true) {
            val m: ModelSpec
            synchronized(lock) {
                while (true) {
                    if (queue.isEmpty()) { worker = null; changed(); return }
                    if (online) break
                    queue.keys.forEach { id -> states[id] = states[id]!!.copy(running = false, waitingNetwork = true) }
                    changed()
                    lock.wait(15_000)
                }
                m = queue.values.first()
            }
            cancelled = null
            set(m.id) { it.copy(running = true, waitingNetwork = false, error = null) }
            try {
                download(m) { done -> set(m.id) { it.copy(done = done) } }
                failures.remove(m.id)
                synchronized(lock) { queue.remove(m.id); states.remove(m.id) }
                save()
                store.changed()
            } catch (e: StoppedException) {
                // Annulé (le partiel est déjà effacé) ou réseau perdu : la boucle attendra.
                set(m.id) { it.copy(running = false) }
            } catch (e: IOException) {
                if (e is PermanentException) { fail(m, e.message!!); continue }
                // Erreur de réseau (coupure, DNS, serveur) : le partiel est gardé et on réessaie,
                // sans limite tant que le réseau manque ; réseau présent, au bout de quelques essais
                // espacés, c'est un échec. Le rappel réseau arrive parfois après l'exception.
                val tries = (failures[m.id] ?: 0) + 1
                failures[m.id] = tries
                if (online && tries >= MAX_TRIES) { fail(m, L("Hugging Face ne répond pas. Réessayez plus tard.", "Hugging Face is not responding. Try again later.")); continue }
                set(m.id) { it.copy(running = false, waitingNetwork = !online) }
                synchronized(lock) { lock.wait(RETRY_MS) }
                if (!online) failures[m.id] = 0 // une vraie coupure ne compte pas comme un échec
            } catch (e: Exception) {
                fail(m, e.message ?: e.javaClass.simpleName)
            }
            changed()
        }
    }

    /** Essais en échec par modèle, réseau présent (remis à zéro par une coupure). */
    private val failures = HashMap<String, Int>()

    /** En échec : retiré de la file, l'erreur reste affichée jusqu'au prochain essai. */
    private fun fail(m: ModelSpec, message: String) {
        failures.remove(m.id)
        synchronized(lock) { queue.remove(m.id) }
        save()
        set(m.id) { it.copy(running = false, waitingNetwork = false, error = message) }
    }

    private fun set(id: String, f: (Download) -> Download) {
        synchronized(lock) { states[id]?.let { states[id] = f(it) } }
        changed()
    }

    private class StoppedException : IOException("interrompu")

    /** Fichier reçu mais faux, ou refusé par le serveur (4xx) : réessayer ne servirait à rien. */
    private class PermanentException(message: String) : IOException(message)

    private fun stopped(id: String) = cancelled == id || !online

    /** Télécharge (avec reprise) et vérifie tous les fichiers. [progress] reçoit les octets cumulés. */
    private fun download(model: ModelSpec, progress: (Long) -> Unit) {
        val d = store.localDir(model).apply { mkdirs() }
        var before = 0L
        val verified = HashSet<String>()
        for (f in model.files) {
            val dst = File(d, f.path)
            dst.parentFile?.mkdirs()
            if (!(dst.exists() && dst.length() == f.size)) {
                dst.delete()
                val part = File(d, f.path + ".part")
                fetch(model.id, f.url, part, f.size) { progress(before + it) }
                if (stopped(model.id)) throw StoppedException()
                val got = ModelStore.sha256(part)
                if (got != f.sha256) {
                    part.delete()
                    throw PermanentException(f.path + L(" : empreinte SHA-256 incorrecte", ": wrong SHA-256 checksum"))
                }
                if (!part.renameTo(dst)) throw IOException(L("Impossible de renommer ", "Cannot rename ") + part.name)
                verified += f.path
            }
            before += f.size
            progress(before)
        }
        // Les fichiers déjà là (reprise) sont vérifiés avant de déclarer le modèle installé.
        for (f in model.files) {
            if (f.path in verified) continue
            if (ModelStore.sha256(File(d, f.path)) != f.sha256) {
                File(d, f.path).delete()
                throw PermanentException(f.path + L(" : empreinte SHA-256 incorrecte", ": wrong SHA-256 checksum"))
            }
        }
        File(d, ".ok").writeText(model.files.joinToString("\n") { "${it.sha256}  ${it.path}" })
    }

    private fun fetch(id: String, url: String, part: File, size: Long, progress: (Long) -> Unit) {
        var offset = if (part.exists()) part.length() else 0L
        if (offset > size) { part.delete(); offset = 0 }
        if (offset == size) return
        val conn = Net.get(url, offset)
        try {
            val code = conn.responseCode
            if (code == HttpURLConnection.HTTP_OK && offset > 0) { part.delete(); offset = 0 } // reprise refusée
            else if (code in 400..499) throw PermanentException(L("Hugging Face a refusé le fichier ($code)", "Hugging Face refused the file ($code)"))
            else if (code != HttpURLConnection.HTTP_PARTIAL && code != HttpURLConnection.HTTP_OK) throw IOException(L("Hugging Face a répondu $code", "Hugging Face answered $code"))
            conn.inputStream.use { input ->
                FileOutputStream(part, offset > 0).use { out ->
                    val buf = ByteArray(1 shl 16)
                    var total = offset
                    var lastReport = 0L
                    while (true) {
                        if (stopped(id)) throw StoppedException()
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        total += n
                        if (total - lastReport > 1 shl 20) { progress(total); lastReport = total }
                    }
                    progress(total)
                }
            }
        } finally {
            conn.disconnect()
        }
    }

    companion object {
        private const val MAX_TRIES = 4
        private const val RETRY_MS = 10_000L
        @Volatile private var instance: ModelDownloads? = null

        fun get(ctx: Context): ModelDownloads = instance ?: synchronized(this) {
            instance ?: ModelDownloads(ctx.applicationContext).also { instance = it }
        }
    }
}
