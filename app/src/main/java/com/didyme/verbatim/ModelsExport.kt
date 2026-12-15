package com.didyme.verbatim

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import com.didyme.reserve.client.Reserve
import com.didyme.reserve.client.ReserveFs
import com.didyme.verbatim.engine.Catalog
import com.didyme.verbatim.engine.ModelSpec
import com.didyme.verbatim.engine.ModelStore
import java.io.File
import java.io.FileNotFoundException

/**
 * Le transfert des modèles de Verbatim vers Réserve (une seule fois). Seule Verbatim peut lire ses
 * fichiers : elle les montre en lecture seule à Réserve (même permission « signature » que pour le
 * prêt), Réserve les copie et vérifie leur empreinte, puis demande ici d'effacer la copie locale.
 *
 * - `query(…/models)` : les modèles encore rangés chez Verbatim (`id`, `size`).
 * - `openFile(…/files/<id>/<chemin>)` : un de leurs fichiers.
 * - `call("check")` : la couche de prêt fonctionne-t-elle sur ce téléphone ?
 * - `call("release", id)` : efface la copie locale, si Réserve a bien le modèle.
 */
class ModelsExport : ContentProvider() {
    private val catalog: List<ModelSpec> by lazy { Catalog.parse(context!!.assets.open("catalog.json").bufferedReader().readText()) }
    private fun store() = ModelStore.get(context!!)

    override fun onCreate() = true

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, args: Array<out String>?, sort: String?): Cursor? {
        if (uri.lastPathSegment != "models") return null
        val c = MatrixCursor(arrayOf("id", "size"))
        store().localModels(catalog).forEach { c.addRow(arrayOf<Any>(it.id, it.sizeBytes)) }
        return c
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (mode != "r") throw SecurityException("Lecture seule")
        val seg = uri.pathSegments
        if (seg.size < 3 || seg[0] != "files") throw FileNotFoundException(uri.toString())
        val model = catalog.firstOrNull { it.id == seg[1] } ?: throw FileNotFoundException(seg[1])
        val rel = seg.drop(2).joinToString("/")
        if (model.files.none { it.path == rel } || !store().isLocal(model)) throw FileNotFoundException(rel)
        return ParcelFileDescriptor.open(File(store().localDir(model), rel), ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
        context!!.enforceCallingOrSelfPermission(Reserve.PERMISSION, "Réservé à Réserve")
        return when (method) {
            "check" -> check()
            "release" -> release(arg ?: "")
            else -> Bundle().apply { putString("error", "Méthode inconnue") }
        }
    }

    /** Vérifie que la couche native se branche sur les moteurs de Verbatim. */
    private fun check(): Bundle = try {
        val counts = listOf("onnxruntime", "sherpa-onnx-jni", "LiteRt", "litertlm_jni").associateWith { lib ->
            System.loadLibrary(lib); ReserveFs.hook("lib$lib.so")
        }
        val ok = counts.values.all { it > 0 }
        Bundle().apply {
            putBoolean("ok", ok)
            putString("detail", counts.entries.joinToString(", ") { "${it.key} ${it.value}" })
        }
    } catch (e: Throwable) {
        Bundle().apply { putBoolean("ok", false); putString("detail", e.toString()) }
    }

    private fun release(id: String): Bundle {
        val model = catalog.firstOrNull { it.id == id } ?: return Bundle().apply { putString("error", "Modèle inconnu") }
        val store = store()
        store.refresh()
        if (!store.inReserve(model)) return Bundle().apply { putString("error", "Réserve n'a pas ce modèle") }
        store.delete(model)
        // Le cache de calcul de Gemma est lié au fichier : il sera refait une fois avec celui de Réserve.
        if (model.engine == "litert") File(context!!.noBackupFilesDir, "litertlm-cache").deleteRecursively()
        return Bundle().apply { putBoolean("ok", true) }
    }

    override fun getType(uri: Uri) = "application/octet-stream"
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, args: Array<out String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?) = 0
}
