package com.didyme.verbatim.engine

import android.content.Context
import android.os.Build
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
    /** Fait pour une seule puce (« Tensor G6 ») ; null : pour tous les téléphones. */
    val soc: String? = null,
) {
    fun file(role: String): ModelFile = files.first { it.role == role }
    val isAsr get() = kind == "asr"
}

object Catalog {
    /** Le catalogue de Verbatim, sans les modèles faits pour une autre puce que celle du téléphone. */
    fun load(context: Context): List<ModelSpec> =
        forDevice(parse(context.assets.open("catalog.json").bufferedReader().use { it.readText() }), if (Build.VERSION.SDK_INT >= 31) Build.SOC_MODEL else "")

    fun forDevice(all: List<ModelSpec>, soc: String) = all.filter { it.soc == null || it.soc == soc }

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
                soc = o.optString("soc").ifEmpty { null },
            )
        }
    }
}

val LANGUAGE_NAMES: Map<String, String> get() = if (com.didyme.verbatim.Lang.french) NAMES_FR else NAMES_EN

/** En français et en minuscules, pour les consignes données à Gemma. */
fun frenchName(code: String) = NAMES_FR.getValue(code).lowercase()

private val NAMES_FR = mapOf(
    "fr" to "Français", "en" to "Anglais", "es" to "Espagnol", "de" to "Allemand", "it" to "Italien", "pt" to "Portugais",
    "nl" to "Néerlandais", "pl" to "Polonais", "cs" to "Tchèque", "sk" to "Slovaque", "uk" to "Ukrainien", "ru" to "Russe", "zh" to "Chinois",
)
private val NAMES_EN = mapOf(
    "fr" to "French", "en" to "English", "es" to "Spanish", "de" to "German", "it" to "Italian", "pt" to "Portuguese",
    "nl" to "Dutch", "pl" to "Polish", "cs" to "Czech", "sk" to "Slovak", "uk" to "Ukrainian", "ru" to "Russian", "zh" to "Chinese",
)

/** Le nom d'un modèle : les voix du catalogue portent leur pays en français (« Amy · États-Unis »). */
fun modelName(name: String): String {
    if (com.didyme.verbatim.Lang.french) return name
    val (voice, place) = name.split(" · ").takeIf { it.size == 2 } ?: return name
    return "$voice · ${PLACES_EN[place] ?: place}"
}

private val PLACES_EN = mapOf(
    "Royaume-Uni" to "United Kingdom", "États-Unis" to "United States", "Mexique" to "Mexico", "Brésil" to "Brazil",
    "Pologne" to "Poland", "Espagne" to "Spain", "Russie" to "Russia", "Tchéquie" to "Czechia", "Slovaquie" to "Slovakia", "Allemagne" to "Germany",
    "France" to "France", "Pays-Bas" to "Netherlands", "Belgique" to "Belgium", "Italie" to "Italy", "Portugal" to "Portugal",
    "Ukraine" to "Ukraine", "Chine" to "China",
)
