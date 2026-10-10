package com.didyme.verbatim.engine

import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.ensureActive

/**
 * Modèles installés dans filesDir/models/<id>/.
 *
 * C'est le SEUL code de l'application qui accède au réseau, et uniquement vers Hugging Face
 * (huggingface.co et son CDN *.hf.co) : les redirections sont suivies à la main pour vérifier
 * chaque hôte. Chaque fichier est contrôlé par SHA-256 avant d'être accepté ; un modèle n'est
 * « installé » qu'une fois tous ses fichiers vérifiés (fichier témoin `.ok`).
 */
class ModelStore(private val root: File) {

    fun dir(model: ModelSpec) = File(root, model.id)
    fun path(model: ModelSpec, role: String) = File(dir(model), model.file(role).path).absolutePath
    fun isInstalled(model: ModelSpec) = File(dir(model), ".ok").exists()
    fun delete(model: ModelSpec) { dir(model).deleteRecursively() }

    /** Octets déjà présents (téléchargement interrompu compris), pour afficher la reprise. */
    fun bytesPresent(model: ModelSpec): Long = model.files.sumOf { f ->
        val done = File(dir(model), f.path)
        if (done.exists()) done.length() else File(dir(model), f.path + ".part").let { if (it.exists()) it.length() else 0L }
    }

    /** Télécharge (avec reprise) et vérifie tous les fichiers. [progress] reçoit les octets cumulés. */
    suspend fun download(model: ModelSpec, progress: (Long) -> Unit) {
        val d = dir(model).apply { mkdirs() }
        var before = 0L
        for (f in model.files) {
            val dst = File(d, f.path)
            dst.parentFile?.mkdirs()
            if (!(dst.exists() && dst.length() == f.size && sha256(dst) == f.sha256)) {
                dst.delete()
                val part = File(d, f.path + ".part")
                fetch(f.url, part, f.size) { progress(before + it) }
                val got = sha256(part)
                if (got != f.sha256) {
                    part.delete()
                    throw IOException("${f.path} : empreinte SHA-256 incorrecte ($got)")
                }
                if (!part.renameTo(dst)) throw IOException("Impossible de renommer ${part.name}")
            }
            before += f.size
            progress(before)
        }
        File(d, ".ok").writeText(model.files.joinToString("\n") { "${it.sha256}  ${it.path}" })
    }

    private suspend fun fetch(url: String, part: File, size: Long, progress: (Long) -> Unit) {
        var offset = if (part.exists()) part.length() else 0L
        if (offset > size) { part.delete(); offset = 0 }
        if (offset == size) return
        val conn = open(url, offset)
        try {
            val code = conn.responseCode
            if (code == HttpURLConnection.HTTP_OK && offset > 0) { part.delete(); offset = 0 } // reprise refusée
            else if (code != HttpURLConnection.HTTP_PARTIAL && code != HttpURLConnection.HTTP_OK) throw IOException("HTTP $code pour $url")
            conn.inputStream.use { input ->
                java.io.FileOutputStream(part, offset > 0).use { out ->
                    val buf = ByteArray(1 shl 16)
                    var total = offset
                    var lastReport = 0L
                    while (true) {
                        coroutineContext.ensureActive()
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

    private fun open(start: String, offset: Long): HttpURLConnection {
        var url = URL(start)
        repeat(8) {
            require(url.protocol == "https" && isAllowedHost(url.host)) { "Hôte refusé : ${url.host}" }
            val c = url.openConnection() as HttpURLConnection
            c.instanceFollowRedirects = false
            c.connectTimeout = 20_000
            c.readTimeout = 60_000
            if (offset > 0) c.setRequestProperty("Range", "bytes=$offset-")
            when (c.responseCode) {
                301, 302, 303, 307, 308 -> {
                    val loc = c.getHeaderField("Location") ?: throw IOException("Redirection sans destination")
                    c.disconnect()
                    url = URL(url, loc)
                }
                else -> return c
            }
        }
        throw IOException("Trop de redirections")
    }

    companion object {
        fun isAllowedHost(host: String) =
            host == "huggingface.co" || host.endsWith(".huggingface.co") || host.endsWith(".hf.co")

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
