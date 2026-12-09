package com.example.voice

sealed interface WakeMatch {
    data object WakeOnly : WakeMatch
    data class WakeWithCommand(val command: String) : WakeMatch
    data class PlainText(val text: String) : WakeMatch
}

object WakeWordDetector {

    private val wakePrefixRegex = Regex(
        pattern = "^(?:(?:hey|ok|okay|hi|hello|oye|arey|bhai|ji)\\s+)?(?:jani|jaani|jane|jaane|janni|johny|johnny|joni|jony|jarvis|giani|zany|janey|johnnie)\\s*(?:suno|sunno|sunna|listen|bhai|ji)?[\\s,.:;!?-]*",
        option = RegexOption.IGNORE_CASE
    )

    private val sunoJaniRegex = Regex(
        pattern = "^(?:suno|sunno|sun|ji\\s+suno|bhai\\s+suno|oye\\s+suno)\\s*(?:jani|jaani|jane|jaane|johny|johnny|joni|jony|jarvis)?[\\s,.:;!?-]*",
        option = RegexOption.IGNORE_CASE
    )

    private val attachedWakeRegex = Regex(
        pattern = "^(?:janisuno|jaanisuno|johnysuno|johnnysuno|janesuno|jarvissuno)[\\s,.:;!?-]*",
        option = RegexOption.IGNORE_CASE
    )

    private val urduHindiWakeRegex = Regex(
        pattern = "^(?:(?:جانی|جونی|جاروس|جانی\\s+بھائی|ارے\\s+جانی)\\s*(?:سنو|سنئے|سنیے)?|(?:سنو)\\s*(?:جانی|جونی|جاروس)|(?:जानी|जॉनी|जोनी|जार्विस)\\s*(?:सुनो|सुनिए)?|(?:सुनो)\\s*(?:जानी|जॉनी|जार्विस))[\\s،,:;!?-]*",
        option = RegexOption.IGNORE_CASE
    )

    private val trailingSunoWakeRegex = Regex(
        pattern = "^(?:(?:[\\p{L}]{2,14}\\s+)?(?:suno|sunno|سنو|सुनो)|(?:suno|sunno)\\s+bhai)[\\s,،.!?]*$",
        option = RegexOption.IGNORE_CASE
    )

    private val anyJaniSunoAnywhereRegex = Regex(
        pattern = "\\b(?:jani|jaani|jane|jaane|johny|johnny|joni|jony|jarvis)\\s+(?:suno|sunno)\\b",
        option = RegexOption.IGNORE_CASE
    )

    fun parse(rawTranscript: String): WakeMatch {
        val text = rawTranscript.trim()
        if (text.isEmpty()) return WakeMatch.PlainText("")

        val matchedRest = extractAfterWake(text)
        if (matchedRest != null) {
            return if (matchedRest.isBlank()) {
                WakeMatch.WakeOnly
            } else {
                WakeMatch.WakeWithCommand(matchedRest)
            }
        }

        if (trailingSunoWakeRegex.matches(text)) {
            return WakeMatch.WakeOnly
        }

        val midMatch = anyJaniSunoAnywhereRegex.find(text)
        if (midMatch != null) {
            val after = text.substring(midMatch.range.last + 1).trim(' ', ',', '.', ':', ';', '!', '?')
            return if (after.isBlank()) WakeMatch.WakeOnly else WakeMatch.WakeWithCommand(after)
        }

        return WakeMatch.PlainText(text)
    }

    fun detectVoiceGenderCommand(rawTranscript: String): String? {
        val lower = rawTranscript.trim().lowercase()
        if (lower.isEmpty()) return null

        val femaleMatch = Regex(
            "(?:female\\s*(?:voice|aawaz|awaz|mode)|ladki\\s*ki\\s*(?:aawaz|awaz)|aurat\\s*ki\\s*(?:aawaz|awaz)|woman\\s*voice|girl\\s*voice|لڑکی\\s*کی\\s*آواز|فیمیل\\s*وائس|लड़की\\s*की\\s*आवाज़|फीमेल\\s*वॉइस)"
        ).containsMatchIn(lower)
        if (femaleMatch) return "female"

        val maleMatch = Regex(
            "(?:\\bmale\\s*(?:voice|aawaz|awaz|mode)|ladke\\s*ki\\s*(?:aawaz|awaz)|mard\\s*ki\\s*(?:aawaz|awaz)|man\\s*voice|boy\\s*voice|لڑکے\\s*کی\\s*آواز|میل\\s*وائس|लड़के\\s*की\\s*आवाज़|मेल\\s*वॉइस)"
        ).containsMatchIn(lower)
        if (maleMatch) return "male"

        val wantsChange = listOf("voice", "aawaz", "awaz", "sound", "bolo", "bolna", "karo", "change", "switch", "lagao", "set", "آواز", "आवाज़")
            .any { it in lower }
        if (wantsChange) {
            if ("female" in lower || "ladki" in lower || "girl" in lower || "aurat" in lower || "फीमेल" in lower) {
                return "female"
            }
            if (Regex("\\bmale\\b").containsMatchIn(lower) || "ladke" in lower || "boy" in lower || "mard" in lower || "मेल" in lower) {
                return "male"
            }
        }
        return null
    }

    fun isInterruptStopCommand(rawTranscript: String): Boolean {
        val clean = rawTranscript.trim().lowercase().replace(Regex("[.,!?،]+"), "").trim()
        if (clean.isEmpty()) return false
        val exactTriggers = setOf(
            "stop",
            "stop speaking",
            "stop talking",
            "jani stop",
            "johny stop",
            "johnny stop",
            "ruko",
            "ruk jao",
            "bas",
            "bas karo",
            "chup",
            "chup karo",
            "chup ho jao",
            "khamosh",
            "quiet",
            "shut up",
            "bolna band karo",
            "رکو",
            "بس",
            "چپ",
            "بند کرو",
            "रुको",
            "बस",
            "चुप",
            "स्टॉप",
        )
        if (clean in exactTriggers) return true
        return Regex("^(?:jani|johny|johnny|hey jani)?\\s*(?:stop|ruko|chup|bas karo|stop speaking|stop talking)$")
            .matches(clean)
    }

    fun isMicTurnOffCommand(rawTranscript: String): Boolean {
        val lower = rawTranscript.trim().lowercase()
        if (lower.isEmpty()) return false
        return Regex("(?:turn off mic|mic band karo|mike band karo|microphone off|stop listening|listening band karo|apne aap ko band karo)")
            .containsMatchIn(lower)
    }

    private fun extractAfterWake(text: String): String? {
        for (regex in listOf(attachedWakeRegex, wakePrefixRegex, sunoJaniRegex, urduHindiWakeRegex)) {
            val match = regex.find(text)
            if (match != null && match.range.first == 0) {
                val matchedSlice = match.value.trim()
                // Require either explicit "jani/johny" OR explicit "suno" trigger
                if (matchedSlice.isNotEmpty()) {
                    return text.substring(match.range.last + 1)
                        .trim(' ', ',', '.', ':', ';', '!', '?', '،')
                }
            }
        }
        return null
    }
}
