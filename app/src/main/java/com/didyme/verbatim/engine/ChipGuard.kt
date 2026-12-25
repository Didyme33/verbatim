package com.didyme.verbatim.engine

import java.io.File

/**
 * Garde-fou du Tensor G6 : un plantage de son pilote arrête Verbatim sans prévenir. On note dans
 * [file] chaque passage risqué, le chargement puis la première réponse, et on retire la note à la sortie.
 * Deux arrêts de suite : la puce est laissée de côté une journée, ou jusqu'à la version suivante.
 */
class ChipGuard(private val file: File, private val version: Int, private val now: () -> Long = System::currentTimeMillis) {
    /** « version nombre date » de la dernière entrée dans un passage risqué. */
    private fun read(): Pair<Int, Long> {
        val p = runCatching { file.readText().split(' ') }.getOrNull() ?: return 0 to 0L
        val at = p.getOrNull(2)?.toLongOrNull() ?: return 0 to 0L
        if (p[0].toIntOrNull() != version || now() - at !in 0..DAY) return 0 to 0L
        return (p[1].toIntOrNull() ?: 0) to at
    }

    fun blocked() = read().first >= 2

    fun starting() { runCatching { file.writeText("$version ${read().first + 1} ${now()}") } }

    /** Chargé : cet essai ne compte plus, mais un arrêt précédent compte encore, tant que rien n'est rendu. */
    fun loaded() { val n = read().first - 1; if (n > 0) runCatching { file.writeText("$version $n ${now()}") } else passed() }

    fun passed() { file.delete() }

    private companion object { const val DAY = 24 * 3600 * 1000L }
}
