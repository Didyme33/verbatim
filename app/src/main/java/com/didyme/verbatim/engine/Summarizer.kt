package com.didyme.verbatim.engine

import com.didyme.verbatim.L

/** Les trois usages prévus (09/10/2026), chacun avec sa structure de résumé. */
enum class SummaryKind(private val fr: Pair<String, String>, private val en: Pair<String, String>) {
    MEETING("Réunion" to "Résumé, points clés, décisions et actions", "Meeting" to "Summary, key points, decisions and action items"),
    NOTE("Note perso" to "Un titre, l'essentiel et les choses à faire", "Personal note" to "A title, the essentials and things to do"),
    CONVERSATION("Conversation" to "Sujets abordés, accords et désaccords, suites", "Conversation" to "Topics, agreements and disagreements, follow-ups");

    val label: String get() = L(fr.first, en.first)
    val hint: String get() = L(fr.second, en.second)
}

/**
 * Résumé d'une transcription par un [ChatModel] (Gemma 4, Qwen3.5 ; llama.cpp ou LiteRT-LM), après coup. Si le texte dépasse le contexte,
 * il est découpé en parties résumées une à une en notes, puis les notes sont résumées (récursivement s'il
 * le faut). Bloquant ; [Llm.cancel] interrompt l'étape en cours.
 */
class Summarizer(private val llm: ChatModel) {

    /** [step] sur [steps] (une par partie, plus la synthèse finale) ; [text] = sortie de l'étape en cours. */
    data class Progress(val step: Int, val steps: Int, val promptDone: Int, val promptTotal: Int, val text: String)

    data class Result(val text: String, val parts: Int, val stats: List<Llm.Stats>)

    fun summarize(paragraphs: List<String>, kind: SummaryKind, lang: String, sides: Boolean = false, onProgress: (Progress) -> Unit): Result {
        val stats = ArrayList<Llm.Stats>()
        var texts = paragraphs.map { it.trim() }.filter { it.isNotEmpty() }
        require(texts.isNotEmpty()) { L("Transcription vide", "Empty transcript") }
        var notes = false
        var parts = 1
        while (true) {
            val chunks = chunk(texts, budget(FINAL_TOKENS))
            if (chunks.size == 1) {
                val out = run(system(kind, lang, notes, sides), (if (notes) "Notes:\n\n" else "Transcript:\n\n") + chunks[0], FINAL_TOKENS, stats) { d, t, s -> onProgress(Progress(parts, parts, d, t, s)) }
                return Result(out, parts, stats)
            }
            // Trop long : chaque partie devient des notes, et l'on recommence sur les notes.
            parts = chunks.size + 1
            texts = chunks.mapIndexed { i, c ->
                run(partSystem(lang, sides), "Transcript (part ${i + 1} of ${chunks.size}):\n\n$c", PART_TOKENS, stats) { d, t, s -> onProgress(Progress(i + 1, parts, d, t, s)) }
            }
            notes = true
        }
    }

    private fun run(system: String, text: String, maxTokens: Int, stats: MutableList<Llm.Stats>, progress: (Int, Int, String) -> Unit): String {
        val buf = java.io.ByteArrayOutputStream()
        var total = 0
        val out = llm.chat(system, text, maxTokens, object : Llm.Listener {
            override fun onPrompt(done: Int, total_: Int) { total = total_; progress(done, total_, "") }
            override fun onPiece(bytes: ByteArray) { buf.write(bytes); progress(total, total, plain(Llm.clean(buf.toString(Charsets.UTF_8.name())))) }
        })
        stats += llm.stats()
        return plain(out)
    }

    /** Les modèles glissent parfois du Markdown malgré la consigne : gras et dièses retirés. */
    private fun plain(text: String) = text.replace("**", "").replace(Regex("(?m)^#+\\s*"), "")

    /** Jetons disponibles pour le texte : contexte moins la sortie et la consigne. */
    private fun budget(out: Int) = llm.context - out - OVERHEAD

    /** Regroupe les paragraphes en parties tenant dans [budget] jetons ; coupe au besoin un paragraphe trop long. */
    private fun chunk(texts: List<String>, budget: Int): List<String> {
        val chunks = ArrayList<String>()
        val cur = StringBuilder(); var used = 0
        for (t in texts.flatMap { split(it, budget) }) {
            val n = llm.countTokens(t) + 1
            if (used + n > budget && cur.isNotEmpty()) { chunks += cur.toString(); cur.clear(); used = 0 }
            if (cur.isNotEmpty()) cur.append("\n")
            cur.append(t); used += n
        }
        if (cur.isNotEmpty()) chunks += cur.toString()
        return chunks
    }

    private fun split(text: String, budget: Int): List<String> {
        if (llm.countTokens(text) <= budget) return listOf(text)
        val mid = text.lastIndexOf(' ', text.length / 2).takeIf { it > 0 } ?: (text.lastIndexOf('。', text.length / 2) + 1).takeIf { it > 0 } ?: (text.length / 2)
        return split(text.substring(0, mid), budget) + split(text.substring(mid).trim(), budget)
    }

    companion object {
        const val FINAL_TOKENS = 1024
        const val PART_TOKENS = 600
        private const val OVERHEAD = 400

        private fun langName(lang: String) = Llm.NAMES.getValue(lang)

        /**
         * Titres de section imposés dans la langue du résumé : sinon les petits modèles les laissent en anglais
         * (constaté sur PC le 09/10 avec Gemma 4 E2B et Qwen3.5 2B).
         * Ordre : résumé, points clés, décisions, actions, titre, à faire, sujets, accords, suites.
         */
        val HEADINGS = mapOf(
            "fr" to listOf("Résumé", "Points clés", "Décisions", "Actions", "Titre", "À faire", "Sujets", "Accords et désaccords", "Suites à donner"),
            "en" to listOf("Summary", "Key points", "Decisions", "Action items", "Title", "To do", "Topics", "Agreements and disagreements", "Follow-ups"),
            "es" to listOf("Resumen", "Puntos clave", "Decisiones", "Tareas", "Título", "Pendientes", "Temas", "Acuerdos y desacuerdos", "Próximos pasos"),
            "de" to listOf("Zusammenfassung", "Kernpunkte", "Entscheidungen", "Aufgaben", "Titel", "Zu erledigen", "Themen", "Einigkeit und Uneinigkeit", "Nächste Schritte"),
            "it" to listOf("Riepilogo", "Punti chiave", "Decisioni", "Azioni", "Titolo", "Da fare", "Argomenti", "Accordi e disaccordi", "Prossimi passi"),
            "pt" to listOf("Resumo", "Pontos principais", "Decisões", "Ações", "Título", "A fazer", "Temas", "Acordos e desacordos", "Próximos passos"),
            "nl" to listOf("Samenvatting", "Kernpunten", "Besluiten", "Actiepunten", "Titel", "Te doen", "Onderwerpen", "Overeenstemming en meningsverschillen", "Vervolgstappen"),
            "pl" to listOf("Podsumowanie", "Najważniejsze punkty", "Decyzje", "Zadania", "Tytuł", "Do zrobienia", "Tematy", "Zgodność i różnice zdań", "Dalsze kroki"),
            "cs" to listOf("Shrnutí", "Hlavní body", "Rozhodnutí", "Úkoly", "Název", "Udělat", "Témata", "Shody a neshody", "Další kroky"),
            "sk" to listOf("Zhrnutie", "Hlavné body", "Rozhodnutia", "Úlohy", "Názov", "Urobiť", "Témy", "Zhody a nezhody", "Ďalšie kroky"),
            "uk" to listOf("Підсумок", "Ключові моменти", "Рішення", "Завдання", "Назва", "Зробити", "Теми", "Згода та розбіжності", "Подальші кроки"),
            "ru" to listOf("Краткое содержание", "Ключевые моменты", "Решения", "Задачи", "Название", "Сделать", "Темы", "Согласие и разногласия", "Дальнейшие шаги"),
            "zh" to listOf("摘要", "要点", "决定", "行动事项", "标题", "待办事项", "话题", "共识与分歧", "后续步骤"),
        )

        /**
         * Conversation gardée : on sait qui parle. Comment appeler le lecteur du résumé et son interlocuteur ;
         * les mêmes mots servent d'étiquettes aux phrases. Essai sur PC (24/12/2026, Gemma 4 E2B, 12 phrases) :
         * sans étiquette le résumé reste vague, avec « Me » et « Other » il se trompe de personne, avec ces mots non.
         */
        val PEOPLE = mapOf(
            "fr" to ("Vous" to "L'autre personne"), "en" to ("You" to "The other person"), "es" to ("Usted" to "La otra persona"),
            "de" to ("Sie" to "Die andere Person"), "it" to ("Lei" to "L'altra persona"), "pt" to ("Você" to "A outra pessoa"),
            "nl" to ("U" to "De andere persoon"), "pl" to ("Ty" to "Druga osoba"), "cs" to ("Vy" to "Druhá osoba"),
            "sk" to ("Vy" to "Druhá osoba"), "uk" to ("Ви" to "Інша особа"), "ru" to ("Вы" to "Собеседник"), "zh" to ("您" to "对方"),
        )

        /** Une phrase de conversation, précédée de qui l'a dite ([side] 0 = le lecteur du résumé). */
        fun spoken(side: Int, text: String, lang: String) = PEOPLE.getValue(lang).let { if (side == 0) it.first else it.second } + ": " + text

        private fun speakers(lang: String, fromNotes: Boolean): String {
            val (you, other) = PEOPLE.getValue(lang)
            return (if (fromNotes) "In these notes, " else "Each line starts with who is speaking: ") +
                "\"$you\" is the reader of this summary, always call them \"${you.lowercase()}\"; " +
                "\"$other\" is the person they were talking to, always call them \"${other.lowercase()}\". "
        }

        private fun common(lang: String, sides: Boolean, fromNotes: Boolean = false) =
            (if (sides) "The text comes from automatic speech recognition and machine translation: it may contain errors. " + speakers(lang, fromNotes)
            else "The text comes from automatic speech recognition: it may contain recognition errors and has no speaker labels. ") +
                "Use only information present in the text; never invent names, dates or figures. " +
                "Write everything in ${langName(lang)}. Plain text only, no Markdown (no #, no **); " +
                "put each section title alone on its own line, and start bullets with \"- \". Be concise."

        fun system(kind: SummaryKind, lang: String, fromNotes: Boolean, sides: Boolean = false): String {
            val h = HEADINGS.getValue(lang)
            val src = if (fromNotes) "notes taken on successive parts of the transcript of " else "the transcript of "
            val task = when (kind) {
                SummaryKind.MEETING -> "You summarize ${src}a meeting.\nStructure, with exactly these section titles:\n" +
                    "${h[0]}: 2 to 4 sentences.\n${h[1]}: bullets.\n${h[2]}: bullets.\n${h[3]}: bullets, \"who — what — when\" when stated.\n"
                SummaryKind.NOTE -> "You summarize ${src}a personal voice memo dictated by its author.\nStructure, with exactly these section titles:\n" +
                    "${h[4]}: a short title (8 words at most).\n${h[0]}: bullets with the essential ideas, from the author's point of view.\n" +
                    "${h[5]}: tasks, reminders or ideas to follow up.\n"
                SummaryKind.CONVERSATION -> "You summarize ${src}a conversation between ${if (sides) "two people" else "two or more people"}.\nStructure, with exactly these section titles:\n" +
                    "${h[0]}: 2 to 4 sentences.\n${h[6]}: one bullet per topic discussed, with what was said about it.\n" +
                    "${h[7]}: bullets.\n${h[8]}: bullets.\n"
            }
            return task + "If nothing in the text fits a section, write its title followed by a line with only \"—\", and nothing else.\n" + common(lang, sides, fromNotes)
        }

        private fun partSystem(lang: String, sides: Boolean) =
            "You take notes on one part of a longer transcript. Write a dense list of bullets keeping every fact, " +
                "name, figure, decision, task and opinion of this part, in the order they appear. No introduction, no conclusion.\n" +
                common(lang, sides)
    }
}
