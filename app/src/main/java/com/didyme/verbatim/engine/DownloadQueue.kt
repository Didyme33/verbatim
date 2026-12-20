package com.didyme.verbatim.engine

/** Où en est un modèle dans la file de téléchargement de la variante autonome. */
data class Download(
    /** Octets déjà reçus (reprise comprise). */
    val done: Long,
    val running: Boolean,
    /** En pause faute de réseau : reprend seul quand il revient. */
    val waitingNetwork: Boolean = false,
    val error: String? = null,
)

/**
 * La file de téléchargement de la variante **autonome** : Verbatim télécharge elle-même ses
 * modèles, quand Réserve n'est pas installée. La variante Réserve n'en a pas
 * ([Autonomy.downloads] y rend `null`) : elle ne contient aucun code réseau.
 */
interface DownloadQueue {
    fun enqueue(models: List<ModelSpec>)
    /** Retire de la file et efface le fichier partiel. */
    fun cancel(id: String)
    fun snapshot(): Map<String, Download>
    fun addListener(l: () -> Unit)
}
