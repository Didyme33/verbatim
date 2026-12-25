package com.didyme.verbatim.data

import android.content.Context
import com.didyme.verbatim.engine.Translator
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class Settings(
    /** Langue parlée choisie à la main ; avec [autoLanguage], la langue supposée au départ. */
    val language: String = "fr",
    /** Langue parlée détectée (et suivie si elle change en cours de route). */
    val autoLanguage: Boolean = true,
    /** Passe finale lancée d'office après chaque enregistrement ou import. */
    val autoFinal: Boolean = true,
    /** Passe finale seulement téléphone en charge. */
    val chargingOnly: Boolean = false,
    /** Apparence : "system" (suit Android), "light" ou "dark". */
    val theme: String = "system",
    /** Traduction en direct : dernière langue choisie, ou null (pas de traduction). */
    val translateTo: String? = null,
    /** Mode conversation : ma langue, ou null tant qu'elle n'a pas été choisie (alors [language]). */
    val conversationMine: String? = null,
    /** Mode conversation : langue de l'interlocuteur. */
    val conversationLang: String = "en",
    /** Mode conversation : lire chaque traduction à voix haute. */
    val speakAloud: Boolean = true,
    /** Mode conversation : qui traduit au début (Translator.code), s'il est installé. */
    val talkEngine: String = Translator.CHIP.code,
    /** Enregistrements : Gemma reprend les traductions de Bergamot, s'il est installé. */
    val gemmaFirst: Boolean = true,
    /** Voix préférée par langue (id du catalogue), sinon la voix par défaut. */
    val voices: Map<String, String> = emptyMap(),
    /** Résumé : Gemma sur le Tensor G6, s'il est là ; [summaryGpu] dit alors qui prend la suite s'il échoue. */
    val summaryChip: Boolean = true,
    /** Résumé par le Gemma ordinaire : calcul sur le GPU (rapide) ou le CPU (plus lent, plus sûr pour les chiffres). */
    val summaryGpu: Boolean = true,
    /** Résumé : format proposé (SummaryKind.name). */
    val summaryKind: String = "MEETING",
    /** Langue de l'interface : « auto » (celle du téléphone), « fr » ou « en ». */
    val uiLang: String = "auto",
) {
    /** Les deux langues de la conversation, la mienne d'abord, toujours différentes. */
    val pair: Pair<String, String> get() {
        val mine = conversationMine ?: language
        return mine to (conversationLang.takeIf { it != mine } ?: if (mine == "en") "fr" else "en")
    }

    /** Change une des deux langues ; prendre celle de l'autre côté les échange. */
    fun withPair(mine: Boolean, lang: String): Settings {
        val (a, b) = pair
        val (x, y) = if (mine) lang to (if (lang == b) a else b) else (if (lang == a) b else a) to lang
        return copy(conversationMine = x, conversationLang = y)
    }
}

/** Réglages de l'application (SharedPreferences), observables. */
class Prefs private constructor(context: Context) {
    private val sp = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val _settings = MutableStateFlow(load())
    val settings: StateFlow<Settings> = _settings.asStateFlow()

    private fun load() = Settings(
        language = sp.getString("language", "fr")!!,
        autoLanguage = sp.getBoolean("autoLanguage", true),
        autoFinal = sp.getBoolean("autoFinal", true),
        chargingOnly = sp.getBoolean("chargingOnly", false),
        theme = sp.getString("theme", "system")!!,
        translateTo = sp.getString("translateTo", null),
        conversationMine = sp.getString("conversationMine", null),
        conversationLang = sp.getString("conversationLang", "en")!!,
        speakAloud = sp.getBoolean("speakAloud", true),
        // Avant la 0.18.0, Bergamot était retenu même sans avoir été choisi : seul un Gemma choisi est repris.
        // Avant la 0.17.0, c'était une simple coche pour TranslateGemma.
        talkEngine = sp.getString("talkFirst", null) ?: sp.getString("talkEngine", null)?.takeIf { it != Translator.BERGAMOT.code }
            ?: (if (!sp.contains("talkEngine") && sp.getBoolean("gemmaTalk", false)) Translator.GEMMA else Translator.CHIP).code,
        gemmaFirst = sp.getBoolean("gemmaFirst", true),
        summaryChip = sp.getBoolean("summaryChip", true),
        summaryGpu = sp.getBoolean("summaryGpu", true),
        summaryKind = sp.getString("summaryKind", "MEETING")!!,
        uiLang = sp.getString("uiLang", "auto")!!,
        voices = sp.getString("voices", "")!!.split(',').mapNotNull { e -> e.split('=').takeIf { it.size == 2 }?.let { it[0] to it[1] } }.toMap(),
    )

    fun update(f: (Settings) -> Settings) {
        val s = f(_settings.value)
        sp.edit().putString("language", s.language).putBoolean("autoLanguage", s.autoLanguage).putBoolean("autoFinal", s.autoFinal).putBoolean("chargingOnly", s.chargingOnly).putString("theme", s.theme)
            .putString("translateTo", s.translateTo).putString("conversationMine", s.conversationMine).putString("conversationLang", s.conversationLang).putBoolean("speakAloud", s.speakAloud)
            .putString("talkFirst", s.talkEngine).putBoolean("gemmaFirst", s.gemmaFirst)
            .putString("voices", s.voices.entries.joinToString(",") { "${it.key}=${it.value}" })
            .putBoolean("summaryChip", s.summaryChip).putBoolean("summaryGpu", s.summaryGpu).putString("summaryKind", s.summaryKind)
            .putString("uiLang", s.uiLang).apply()
        _settings.value = s
        com.didyme.verbatim.Lang.set(com.didyme.verbatim.Lang.parse(s.uiLang))
    }

    /** Reprises par Gemma que l'on a arrêtées, « enregistrement:langue » : elles ne repartent pas seules. */
    private fun stops() = sp.getStringSet("refineStopped", emptySet())!!
    fun refineStopped(id: Long, lang: String) = "$id:$lang" in stops()
    fun setRefineStopped(id: Long, lang: String, stopped: Boolean) =
        sp.edit().putStringSet("refineStopped", if (stopped) stops() + "$id:$lang" else stops() - "$id:$lang").apply()

    companion object {
        @Volatile private var instance: Prefs? = null
        fun get(context: Context): Prefs = instance ?: synchronized(this) { instance ?: Prefs(context.applicationContext).also { instance = it } }
    }
}
