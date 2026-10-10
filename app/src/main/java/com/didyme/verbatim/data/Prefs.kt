package com.didyme.verbatim.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class Settings(
    val language: String = "fr",
    /** Passe finale lancée d'office après chaque enregistrement ou import. */
    val autoFinal: Boolean = true,
    /** Passe finale seulement téléphone en charge. */
    val chargingOnly: Boolean = false,
    /** Apparence : "system" (suit Android), "light" ou "dark". */
    val theme: String = "system",
    /** Traduction en direct : dernière langue choisie, ou null (pas de traduction). */
    val translateTo: String? = null,
    /** Mode conversation : langue de l'interlocuteur (la mienne est [language]). */
    val conversationLang: String = "en",
    /** Mode conversation : lire chaque traduction à voix haute. */
    val speakAloud: Boolean = true,
    /** Voix préférée par langue (id du catalogue), sinon la voix par défaut. */
    val voices: Map<String, String> = emptyMap(),
    /** Résumé : calcul sur le GPU (rapide) ou le CPU (plus lent, plus sûr pour les chiffres). */
    val summaryGpu: Boolean = true,
    /** Résumé : format proposé (SummaryKind.name). */
    val summaryKind: String = "MEETING",
)

/** Réglages de l'application (SharedPreferences), observables. */
class Prefs private constructor(context: Context) {
    private val sp = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val _settings = MutableStateFlow(load())
    val settings: StateFlow<Settings> = _settings.asStateFlow()

    private fun load() = Settings(
        language = sp.getString("language", "fr")!!,
        autoFinal = sp.getBoolean("autoFinal", true),
        chargingOnly = sp.getBoolean("chargingOnly", false),
        theme = sp.getString("theme", "system")!!,
        translateTo = sp.getString("translateTo", null),
        conversationLang = sp.getString("conversationLang", "en")!!,
        speakAloud = sp.getBoolean("speakAloud", true),
        summaryGpu = sp.getBoolean("summaryGpu", true),
        summaryKind = sp.getString("summaryKind", "MEETING")!!,
        voices = sp.getString("voices", "")!!.split(',').mapNotNull { e -> e.split('=').takeIf { it.size == 2 }?.let { it[0] to it[1] } }.toMap(),
    )

    fun update(f: (Settings) -> Settings) {
        val s = f(_settings.value)
        sp.edit().putString("language", s.language).putBoolean("autoFinal", s.autoFinal).putBoolean("chargingOnly", s.chargingOnly).putString("theme", s.theme)
            .putString("translateTo", s.translateTo).putString("conversationLang", s.conversationLang).putBoolean("speakAloud", s.speakAloud)
            .putString("voices", s.voices.entries.joinToString(",") { "${it.key}=${it.value}" })
            .putBoolean("summaryGpu", s.summaryGpu).putString("summaryKind", s.summaryKind).apply()
        _settings.value = s
    }

    companion object {
        @Volatile private var instance: Prefs? = null
        fun get(context: Context): Prefs = instance ?: synchronized(this) { instance ?: Prefs(context.applicationContext).also { instance = it } }
    }
}
