package com.example

import com.example.voice.WakeMatch
import com.example.voice.WakeWordDetector
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WakeWordDetectorTest {

    @Test
    fun recognizesJaniAndJohnySunoVariations() {
        val wakePhrases = listOf(
            "Jani suno",
            "jaane suno",
            "Johny suno",
            "johnny suno",
            "Suno Jani",
            "Hey Jani",
            "Jarvis",
            "Hey Jarvis",
            "suno",
            "جانی سنو",
            "जानी सुनो",
        )
        for (phrase in wakePhrases) {
            assertTrue("Expected WakeOnly for '$phrase'", WakeWordDetector.parse(phrase) is WakeMatch.WakeOnly)
        }
    }

    @Test
    fun extractsTrailingCommandAfterWakePhrase() {
        val result = WakeWordDetector.parse("Jani suno YouTube kholo")
        assertEquals(WakeMatch.WakeWithCommand("YouTube kholo"), result)

        val johnyResult = WakeWordDetector.parse("Johnny suno mera naam Ali yaad rakhna")
        assertEquals(WakeMatch.WakeWithCommand("mera naam Ali yaad rakhna"), johnyResult)
    }

    @Test
    fun keepsPlainCommandIntact() {
        val result = WakeWordDetector.parse("Aaj ka mausam batao")
        assertEquals(WakeMatch.PlainText("Aaj ka mausam batao"), result)
    }

    @Test
    fun detectsMaleAndFemaleVoiceSwitchCommands() {
        assertEquals("female", WakeWordDetector.detectVoiceGenderCommand("Female voice lagao"))
        assertEquals("female", WakeWordDetector.detectVoiceGenderCommand("Ladki ki aawaz mein bolo"))
        assertEquals("male", WakeWordDetector.detectVoiceGenderCommand("Switch to male voice"))
        assertEquals("male", WakeWordDetector.detectVoiceGenderCommand("Ladke ki awaz karo"))
        assertEquals(null, WakeWordDetector.detectVoiceGenderCommand("Aaj ka mausam batao"))
    }

    @Test
    fun distinguishesSpeechStopFromMicOff() {
        assertTrue(WakeWordDetector.isInterruptStopCommand("stop"))
        assertTrue(WakeWordDetector.isInterruptStopCommand("Ruko"))
        assertTrue(WakeWordDetector.isInterruptStopCommand("Chup ho jao"))
        assertTrue(WakeWordDetector.isInterruptStopCommand("Bas karo"))
        assertTrue(!WakeWordDetector.isInterruptStopCommand("YouTube open karo"))

        assertTrue(WakeWordDetector.isMicTurnOffCommand("Mic band karo"))
        assertTrue(WakeWordDetector.isMicTurnOffCommand("Turn off mic"))
        assertTrue(!WakeWordDetector.isMicTurnOffCommand("stop"))
    }
}
