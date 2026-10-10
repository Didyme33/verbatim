package com.didyme.verbatim.engine

import org.json.JSONArray

/** Un fichier d'un modèle : rôle dans la config sherpa-onnx, URL, taille et empreinte attendues. */
data class ModelFile(val role: String, val path: String, val url: String, val size: Long, val sha256: String)

/**
 * Un modèle du catalogue (assets/catalog.json, généré par bench-src/gen_catalog.py).
 * [kind] : "asr" (transcription), "mt" (traduction, [languages] = source puis cible), "tts", "llm".
 * [forcedLanguage] : la langue se fixe à l'avance ; sinon le modèle la détecte seul.
 */
data class ModelSpec(
    val id: String,
    val name: String,
    val kind: String,
    val engine: String,
    val languages: List<String>,
    val forcedLanguage: Boolean,
    val streaming: Boolean,
    val sizeBytes: Long,
    val files: List<ModelFile>,
) {
    fun file(role: String): ModelFile = files.first { it.role == role }
    val isAsr get() = kind == "asr"
}

object Catalog {
    fun parse(json: String): List<ModelSpec> {
        val arr = JSONArray(json)
        return (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            val langs = o.getJSONArray("languages")
            val files = o.getJSONArray("files")
            ModelSpec(
                id = o.getString("id"),
                name = o.getString("name"),
                kind = o.optString("kind", "asr"),
                engine = o.getString("engine"),
                languages = (0 until langs.length()).map { langs.getString(it) },
                forcedLanguage = o.getBoolean("forcedLanguage"),
                streaming = o.getBoolean("streaming"),
                sizeBytes = o.getLong("sizeBytes"),
                files = (0 until files.length()).map {
                    val f = files.getJSONObject(it)
                    ModelFile(f.getString("role"), f.getString("path"), f.getString("url"), f.getLong("size"), f.getString("sha256"))
                },
            )
        }
    }
}

val LANGUAGE_NAMES = mapOf(
    "fr" to "Français", "en" to "Anglais", "es" to "Espagnol", "de" to "Allemand", "it" to "Italien", "pt" to "Portugais",
    "nl" to "Néerlandais", "pl" to "Polonais", "cs" to "Tchèque", "uk" to "Ukrainien", "ru" to "Russe",
)
