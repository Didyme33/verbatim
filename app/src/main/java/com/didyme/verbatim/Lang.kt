package com.didyme.verbatim

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.util.Locale

/**
 * La langue de l'interface : français si le téléphone est en français, anglais sinon.
 * Le choix peut être forcé dans les Réglages.
 *
 * Les textes sont écrits sur place, dans les deux langues, par [L] : un texte se lit mieux
 * à côté du code qui l'affiche que dans un fichier de ressources. [current] est un état Compose : changer de langue redessine l'écran tout de
 * suite, sans recréer l'activité. Les services (notifications, erreurs) lisent la même valeur.
 */
object Lang {
    /** Ce que l'utilisateur a choisi : suivre le système, ou forcer une langue. */
    enum class Choice(val code: String) { AUTO("auto"), FR("fr"), EN("en") }

    var choice by mutableStateOf(Choice.AUTO)
        private set

    /** La langue effective : « fr » ou « en ». */
    val current: String get() = when (choice) {
        Choice.FR -> "fr"
        Choice.EN -> "en"
        Choice.AUTO -> system()
    }

    val french: Boolean get() = current == "fr"

    fun set(c: Choice) { choice = c }

    fun system(): String = if (Locale.getDefault().language == "fr") "fr" else "en"

    /** La locale des nombres (« 1,5 Go » ou « 1.5 GB »). */
    val locale: Locale get() = if (french) Locale.FRANCE else Locale.US

    fun parse(code: String?): Choice = Choice.entries.firstOrNull { it.code == code } ?: Choice.AUTO
}

/** Le texte dans la langue de l'interface. */
fun L(fr: String, en: String): String = if (Lang.french) fr else en

/** « 1 mot », « 3 mots » / « 1 word », « 3 words » : le pluriel en « s » vaut pour les deux langues ici. */
fun plural(n: Int, fr: String, en: String) = L(fr, en).let { if (n == 1) "1 $it" else "$n ${it}s" }

/** Une taille de fichier : « 1,5 Go », « 740 Mo » / « 1.5 GB », « 740 MB ». */
fun sizeLabel(b: Long): String =
    if (b >= 1e9) String.format(Lang.locale, "%.1f %s", b / 1e9, L("Go", "GB"))
    else String.format(Lang.locale, "%d %s", (b / 1e6).toLong(), L("Mo", "MB"))
