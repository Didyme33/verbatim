package com.didyme.verbatim.engine

import com.didyme.verbatim.L
import java.io.Closeable

/**
 * Traduction hors ligne par Bergamot (moteur de Firefox Translations), via libbergamot-jni.so
 * (native/bergamot). Un modèle par sens X↔EN ; les autres paires passent par l'anglais (pivot).
 *
 * Mesures PC (FLEURS, 100 phrases, 110 paires, chrF) : 54,3 en moyenne, 52,7 avec pivot —
 * devant Opus-MT, NLLB-600M et HY-MT, à égalité avec TranslateGemma 4B, pour 35 Mo par sens.
 *
 * Appels bloquants, à faire hors du thread UI, toujours depuis le même thread.
 */
class Bergamot(private val store: ModelStore, private val models: List<ModelSpec>) : Closeable {

    private val service = nativeService(CACHE_SIZE)
    private val loaded = HashMap<String, Long>()

    fun route(src: String, tgt: String): List<ModelSpec>? = MtRoute.route(store, models, src, tgt)

    fun canTranslate(src: String, tgt: String) = route(src, tgt) != null

    /** Traduit des phrases ; l'ordre et le nombre sont conservés. */
    fun translate(texts: List<String>, src: String, tgt: String): List<String> {
        if (texts.isEmpty()) return emptyList()
        val route = route(src, tgt) ?: error(L("Modèle de traduction manquant pour $src→$tgt", "Translation model missing for $src→$tgt"))
        val arr = texts.toTypedArray()
        return when (route.size) {
            0 -> texts
            1 -> nativeTranslate(service, load(route[0]), arr).toList()
            else -> nativePivot(service, load(route[0]), load(route[1]), arr).toList()
        }
    }

    private fun load(m: ModelSpec): Long = loaded.getOrPut(m.id) {
        // Config Marian/Bergamot en YAML ; mêmes réglages que Firefox (glouton, int8, shortlist).
        val yaml = """
            models: [${store.path(m, "model")}]
            vocabs: [${store.path(m, "vocab")}, ${store.path(m, "vocab")}]
            shortlist: [${store.path(m, "shortlist")}, false]
            beam-size: 1
            normalize: 1.0
            word-penalty: 0
            max-length-break: 128
            mini-batch-words: 1024
            workspaces: 128
            max-length-factor: 2.0
            skip-cost: true
            cpu-threads: 0
            quiet: true
            quiet-translation: true
            gemm-precision: int8shiftAlphaAll
            alignment: soft
        """.trimIndent()
        nativeLoad(yaml)
    }

    /** Libère les modèles chargés (≈ 40 Mo de mémoire chacun) ; le service reste utilisable. */
    fun unload() { loaded.values.forEach(::nativeFree); loaded.clear() }

    override fun close() = unload()

    companion object {
        /** Phrases mémorisées : le live retraduit souvent la même phrase en cours de dictée. */
        private const val CACHE_SIZE = 256

        init { System.loadLibrary("bergamot-jni") }

        @JvmStatic private external fun nativeService(cacheSize: Int): Long
        @JvmStatic private external fun nativeLoad(yaml: String): Long
        @JvmStatic private external fun nativeFree(model: Long)
        @JvmStatic private external fun nativeTranslate(service: Long, model: Long, texts: Array<String>): Array<String>
        @JvmStatic private external fun nativePivot(service: Long, first: Long, second: Long, texts: Array<String>): Array<String>
    }
}

/** Choix des modèles Bergamot d'une paire, sans charger le moteur natif (utilisable depuis l'interface). */
object MtRoute {
    /** Modèles du catalogue nécessaires à src→tgt (un, ou deux par l'anglais), installés ou non. */
    fun needed(models: List<ModelSpec>, src: String, tgt: String): List<ModelSpec> = when {
        src == tgt -> emptyList()
        src == "en" || tgt == "en" -> listOfNotNull(models.firstOrNull { it.id == "bergamot-$src-$tgt" })
        else -> listOfNotNull(models.firstOrNull { it.id == "bergamot-$src-en" }, models.firstOrNull { it.id == "bergamot-en-$tgt" })
    }

    /** Les modèles installés nécessaires à src→tgt, ou null s'il en manque. */
    fun route(store: ModelStore, models: List<ModelSpec>, src: String, tgt: String): List<ModelSpec>? {
        val n = needed(models, src, tgt)
        val expected = if (src == tgt) 0 else if (src == "en" || tgt == "en") 1 else 2
        return n.takeIf { it.size == expected && it.all(store::isInstalled) }
    }
}
