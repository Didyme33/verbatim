package com.didyme.reserve.client

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor

/**
 * Ce qu'une app de la famille (Verbatim, Touche) utilise pour emprunter les modèles de Réserve.
 * Manifeste de l'app : `<uses-permission android:name="com.didyme.reserve.permission.MODELS"/>`,
 * la même `<permission>` déclarée (au cas où l'app serait installée avant Réserve), et
 * `<queries><package android:name="com.didyme.reserve"/></queries>`.
 */
object Reserve {
    const val PACKAGE = "com.didyme.reserve"
    const val AUTHORITY = "com.didyme.reserve.models"
    const val PERMISSION = "com.didyme.reserve.permission.MODELS"
    val MODELS: Uri = Uri.parse("content://$AUTHORITY/models")

    /** Réserve est-elle installée (et nous permet-elle d'emprunter) ? */
    fun available(ctx: Context): Boolean = ctx.packageManager.resolveContentProvider(AUTHORITY, 0) != null

    /** Les modèles installés dans Réserve. */
    fun installed(ctx: Context): Set<String> = try {
        ctx.contentResolver.query(MODELS, null, null, null, null)?.use { c ->
            val id = c.getColumnIndexOrThrow("id"); val ok = c.getColumnIndexOrThrow("installed")
            buildSet { while (c.moveToNext()) if (c.getInt(ok) == 1) add(c.getString(id)) }
        } ?: emptySet()
    } catch (_: Exception) { emptySet() }

    /**
     * Emprunte tous les fichiers du modèle [id] et les présente sous `/reserve/<id>/` ; renvoie ce
     * dossier. [purpose] s'affiche dans Réserve (« Résumé »). Lève une exception si Réserve refuse.
     */
    fun lend(ctx: Context, id: String, purpose: String): String {
        ReserveFs.resolver = ctx.applicationContext.contentResolver
        val b = ctx.contentResolver.call(Uri.parse("content://$AUTHORITY"), "lend", id, Bundle().apply { putString("purpose", purpose) })
            ?: error("Réserve ne répond pas")
        b.getString("error")?.let { error(it) }
        val paths = b.getStringArray("paths") ?: error("Réponse de Réserve incomplète")
        @Suppress("DEPRECATION")
        val fds = b.getParcelableArray("fds")?.map { it as ParcelFileDescriptor } ?: error("Réponse de Réserve incomplète")
        try {
            paths.zip(fds).forEach { (p, fd) -> check(ReserveFs.add("/reserve/$id/$p", fd.fd)) { "Trop de fichiers prêtés" } }
        } finally {
            fds.forEach { it.close() }
        }
        return "/reserve/$id"
    }

    /** Ouvre la feuille de Réserve qui propose de télécharger [ids] (à lancer avec startActivityForResult). */
    fun requestIntent(ids: List<String>, purpose: String) = Intent("com.didyme.reserve.action.INSTALL")
        .setPackage(PACKAGE)
        .putExtra("ids", ids.toTypedArray())
        .putExtra("purpose", purpose)
}
