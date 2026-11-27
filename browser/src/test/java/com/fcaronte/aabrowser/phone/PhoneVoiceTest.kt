package com.fcaronte.aabrowser.phone

import com.fcaronte.aabrowser.voice.VoiceCommands
import com.fcaronte.aabrowser.voice.VoiceCommands.Command
import com.fcaronte.aabrowser.voice.VoiceCommands.PhoneAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Le frasi del telefono (chiamate e messaggi) e le parole del sì e del no. */
class PhoneVoiceTest {
    private fun phone(text: String) = VoiceCommands.parse(text) as? Command.Phone

    @Test fun answerAndHangUp() {
        assertEquals(PhoneAction.ANSWER, phone("rispondi")?.action)
        assertEquals(PhoneAction.ANSWER, phone("answer the call")?.action)
        assertEquals(PhoneAction.ANSWER, phone("décroche")?.action)
        assertEquals(PhoneAction.HANGUP, phone("rifiuta la chiamata")?.action)
        assertEquals(PhoneAction.HANGUP, phone("hang up")?.action)
        assertEquals(PhoneAction.HANGUP, phone("auflegen")?.action)
    }

    @Test fun voiceNotes() {
        assertEquals(PhoneAction.VOICE_NOTE, phone("ascolta il vocale")?.action)
        val from = phone("ascolta il vocale di Marco")
        assertEquals(PhoneAction.VOICE_NOTE, from?.action)
        assertEquals("marco", from?.who)
        assertEquals(PhoneAction.VOICE_NOTE, phone("play the voice message")?.action)
        assertEquals(PhoneAction.VOICE_NOTE, phone("écoute le message vocal de Paul")?.action)
        assertTrue(MessageStore.isVoiceText("\uD83C\uDFA4 Voice message (0:12)"))
        assertTrue(MessageStore.isVoiceText("\u200e\uD83C\uDFA4 Messaggio vocale (0:07)"))
        assertFalse(MessageStore.isVoiceText("ciao"))
    }

    @Test fun callSomeone() {
        val command = phone("chiama Marco Rossi")
        assertEquals(PhoneAction.CALL, command?.action)
        assertEquals("marco rossi", command?.who)
        assertEquals("anna", phone("call Anna")?.who)
        assertEquals("anna", phone("llama a Anna")?.who)
    }

    @Test fun readMessages() {
        assertEquals(PhoneAction.READ, phone("leggi i messaggi")?.action)
        assertEquals(PhoneAction.READ, phone("read my messages")?.action)
        val from = phone("leggi i messaggi di Anna")
        assertEquals(PhoneAction.READ_FROM, from?.action)
        assertEquals("anna", from?.who)
    }

    @Test fun replyToSomeone() {
        val command = phone("rispondi a Marco")
        assertEquals(PhoneAction.REPLY, command?.action)
        assertEquals("marco", command?.who)
        assertEquals("mark", phone("reply to Mark")?.who)
    }

    @Test fun ordinaryCommandsAreUntouched() {
        assertFalse(VoiceCommands.parse("metti la radio") is Command.Phone)
        assertFalse(VoiceCommands.parse("cerca ricette") is Command.Phone)
    }

    @Test fun yesAndNoInSeveralLanguages() {
        for (word in listOf("sì", "invia", "yes", "send it", "oui", "ja", "sim", "да", "是")) assertTrue(word, PhoneVoice.isYes(word))
        for (word in listOf("no", "annulla", "cancel", "non", "nein", "нет", "取消", "chiaro")) assertFalse(word, PhoneVoice.isYes(word))
    }
}
