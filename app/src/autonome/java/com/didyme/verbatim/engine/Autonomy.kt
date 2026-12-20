package com.didyme.verbatim.engine

import android.content.Context

/** Variante autonome : Verbatim télécharge ses modèles quand Réserve n'est pas là. */
object Autonomy {
    fun downloads(ctx: Context): DownloadQueue = ModelDownloads.get(ctx)
}
