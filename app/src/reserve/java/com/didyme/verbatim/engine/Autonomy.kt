package com.didyme.verbatim.engine

import android.content.Context

/** Variante Réserve : pas de téléchargement, les modèles viennent de Réserve. */
object Autonomy {
    fun downloads(ctx: Context): DownloadQueue? = null
}
