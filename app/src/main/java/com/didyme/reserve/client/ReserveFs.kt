package com.didyme.reserve.client

/**
 * Couche native (`reserve_fs.c`) : présente aux moteurs les fichiers prêtés par Réserve sous
 * `/reserve/<modèle>/<chemin>`. Android interdit d'ouvrir par son chemin un fichier rangé chez une
 * autre app ; on remplace donc, dans la bibliothèque du moteur seulement, ses appels à open, fopen,
 * stat… : un chemin `/reserve/…` rend une copie du descripteur reçu de Réserve.
 */
object ReserveFs {
    init { System.loadLibrary("reservefs") }

    /** Pour demander à Réserve un descripteur neuf à chaque ouverture (voir [open]). */
    @Volatile var resolver: android.content.ContentResolver? = null

    /**
     * Appelé par la couche native à chaque ouverture d'un chemin `/reserve/<id>/<chemin>` : un
     * descripteur neuf, avec sa propre position de lecture. -1 en cas d'échec (la couche se rabat
     * alors sur une copie du descripteur prêté).
     */
    /** Ouvertures servies par un descripteur neuf (pour le diagnostic). */
    val opened = java.util.concurrent.atomic.AtomicInteger()

    @JvmStatic fun open(path: String): Int = try {
        val rel = path.removePrefix("/reserve/")
        val uri = android.net.Uri.parse("content://${Reserve.AUTHORITY}/files/" + android.net.Uri.encode(rel, "/"))
        // Lien « instable » avec Réserve : `openFileDescriptor` en garde un stable tant que le
        // descripteur rendu n'est pas fermé (jamais, ici), et Android tue alors notre processus
        // dès qu'il arrête Réserve en arrière-plan (les moteurs chargés étaient perdus).
        val client = resolver?.acquireUnstableContentProviderClient(Reserve.AUTHORITY)
        (try { client?.openFile(uri, "r")?.detachFd() } finally { client?.close() } ?: -1).also { if (it >= 0) opened.incrementAndGet() }
    } catch (_: Exception) { -1 }

    /** Branche la couche sur une bibliothèque déjà chargée (« liblitertlm_jni.so ») ; renvoie le nombre d'imports remplacés. */
    @JvmStatic external fun hook(lib: String): Int

    /** Enregistre un fichier prêté (le descripteur est copié : l'original peut être fermé). */
    @JvmStatic external fun add(path: String, fd: Int): Boolean
}
