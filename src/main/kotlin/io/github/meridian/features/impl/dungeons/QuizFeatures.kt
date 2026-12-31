package io.github.meridian.features.impl.dungeons

import io.github.meridian.features.types.SwitchFeature
import io.github.meridian.hud.HudElement
import io.github.meridian.hud.HudManager
import io.github.meridian.utils.DungeonState
import io.github.meridian.utils.QuizAnswers
import io.github.meridian.utils.modMessage

// Combined quiz HUD: progress line, plus optional countdown and answer lines.
object QuizHud : SwitchFeature(
    name = "Quiz Hud",
    description = "Quiz progress hud with optional countdown and answer lines",
    category = "Dungeons",
    configKey = "quiz_hud_combined",
    subcategory = "Clear",
) {

    private const val FIRST_QUESTION_DELAY_MS = 12000L
    private const val READY_DELAY_MS = 7000L

    private var progress: Int = -1 // -1 = not started, 0-3 = questions answered
    private var completedAt: Long? = null
    private var countdownEndAt: Long? = null

    private var currentAnswers: List<String>? = null
    private var correctLetter: Char? = null

    // Question text as seen in chat (may span lines), for the "no answer" error.
    private val questionLines = mutableListOf<String>()
    private var collectingQuestion = false

    private val startRegex = Regex("^\\[STATUE] Oruo the Omniscient: I am Oruo the Omniscient\\. I have lived many lives\\. I have learned all there is to know\\.$")
    private val q1Regex = Regex("^\\[STATUE] Oruo the Omniscient: .+ answered Question #1 correctly!$")
    private val q2Regex = Regex("^\\[STATUE] Oruo the Omniscient: .+ answered Question #2 correctly!$")
    private val finalRegex = Regex("^\\[STATUE] Oruo the Omniscient: .+ answered the final question correctly!$")
    private val optionRegex = Regex("^([ⓐⓑⓒ])\\s*(.+)$")
    private val questionHeaderRegex = Regex("^Question #\\d$")

    private val element = object : HudElement(
        id = "quiz_hud_combined",
        name = name,
        defaultAnchorX = 0.5f,
        defaultAnchorY = 0.5f,
    ) {
        override val shadow = true

        override fun content(): List<String> {
            val now = System.currentTimeMillis()
            val completed = completedAt
            if (completed != null) {
                if (now - completed >= 2000L) {
                    reset()
                    return emptyList()
                }
                return listOf("§a§lQuiz Complete!")
            }

            if (progress < 0) return emptyList()

            val lines = mutableListOf(progressLine(progress))

            if (QuizHudTimer.activeState.value) {
                // Stays set until the question is answered, so once it hits zero it counts up instead (DOWNTIME!!!!).
                val endAt = countdownEndAt
                if (endAt != null) {
                    val remainingMs = endAt - now
                    lines += if (remainingMs > 0) timerLine(remainingMs) else readyLine(-remainingMs)
                }
            }

            if (QuizHudAnswer.activeState.value) {
                val letter = correctLetter
                if (letter != null) lines += answerLine(letter)
            }

            return lines
        }

        override fun preview(): List<String> = buildList {
            add(progressLine(0))
            if (QuizHudTimer.enabled) add(timerLine(4000L))
            if (QuizHudAnswer.enabled) add(answerLine('ⓑ'))
        }
    }

    private fun progressLine(p: Int): String {
        val numberColor = when (p) {
            0, 1 -> "§c"
            2 -> "§e"
            else -> "§8"
        }
        return "§6§l✦§5§l Quiz ($numberColor§l$p§5§l/§a§l3§5§l)§6§l ✦"
    }

    private fun timerLine(remainingMs: Long): String {
        val seconds = remainingMs / 1000
        val hundredths = (remainingMs % 1000) / 10
        return "§b§lNext Question: §f§l${seconds}.${"%02d".format(hundredths)}s"
    }

    // no mili seconds on downtime
    private fun readyLine(wastedMs: Long): String =
        "§b§lNext Question: §a§lReady §c§l(${wastedMs / 1000}s)"

    private fun answerLine(letter: Char): String {
        val upper = when (letter) {
            'ⓐ' -> 'A'
            'ⓑ' -> 'B'
            else -> 'C'
        }
        return "§a§lCorrect Answer: §f§l$upper"
    }

    init {
        HudManager.register(element, this)

        DungeonState.state.listen { inDungeon -> if (!inDungeon) reset() }

        onChat(DungeonState.state) { raw, _, _ ->
            val text = raw.trim()
            when {
                startRegex.matches(text) -> {
                    reset()
                    progress = 0
                    countdownEndAt = System.currentTimeMillis() + FIRST_QUESTION_DELAY_MS
                }
                q1Regex.matches(text) -> answered(1)
                q2Regex.matches(text) -> answered(2)
                finalRegex.matches(text) -> {
                    progress = 3
                    completedAt = System.currentTimeMillis()
                    countdownEndAt = null
                    clearAnswer()
                }
                progress >= 0 -> handleQuestionOrOption(text)
            }
        }
    }

    private fun answered(p: Int) {
        progress = p
        countdownEndAt = System.currentTimeMillis() + READY_DELAY_MS
        clearAnswer()
    }

    private fun handleQuestionOrOption(text: String) {
        if (questionHeaderRegex.matches(text)) {
            clearAnswer()
            collectingQuestion = true
            return
        }

        val option = optionRegex.find(text)
        if (option != null) {
            collectingQuestion = false
            val letter = option.groupValues[1][0]
            val optionText = option.groupValues[2].trim()
            val answers = currentAnswers
            if (answers != null && answers.any { it.equals(optionText, ignoreCase = true) }) {
                correctLetter = letter
            }
            // All three options are out and none matched: the answer list is missing or wrong.
            if (letter == 'ⓒ' && correctLetter == null) reportMissingAnswer(answers != null)
            return
        }

        if (collectingQuestion && text.isNotEmpty()) questionLines += text

        QuizAnswers.answersFor(text)?.let {
            currentAnswers = it
            correctLetter = null
        }
    }

    private fun reportMissingAnswer(knownQuestion: Boolean) {
        if (!QuizHudAnswer.activeState.value) return
        val question = questionLines.joinToString(" ").ifEmpty { "unknown question" }
        val reason = if (knownQuestion) "none of the options matched answers in repo" else "question isn't in repo"
        modMessage("§cERROR: No quiz answer found for §f\"$question\"§c ($reason).\n§7Try running§a /md quiz reload§7, or report it in our discord.")
    }

    private fun clearAnswer() {
        currentAnswers = null
        correctLetter = null
        questionLines.clear()
        collectingQuestion = false
    }

    private fun reset() {
        progress = -1
        completedAt = null
        countdownEndAt = null
        clearAnswer()
    }

    override fun onDeactivate() = reset()
}

object QuizHudTimer : SwitchFeature(
    name = "Quiz Hud Timer",
    description = "Adds a countdown line until the next question to the Quiz Hud",
    category = "Dungeons",
    configKey = "quiz_hud_timer",
    subcategory = "Clear",
    dependsOn = QuizHud,
)

object QuizHudAnswer : SwitchFeature(
    name = "Quiz Hud Answer",
    description = "Adds a line with the correct answer to the Quiz Hud",
    category = "Dungeons",
    configKey = "quiz_hud_answer",
    subcategory = "Clear",
    dependsOn = QuizHud,
)
