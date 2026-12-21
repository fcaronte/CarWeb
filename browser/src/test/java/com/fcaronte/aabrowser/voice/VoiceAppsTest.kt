package com.fcaronte.aabrowser.voice

import com.fcaronte.aabrowser.smartphone.VirtualApps.AppEntry
import com.fcaronte.aabrowser.voice.VoiceCommands.Command
import com.fcaronte.aabrowser.voice.VoiceCommands.Plan
import com.fcaronte.aabrowser.voice.VoiceCommands.SayKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Volume, ora, meteo, «apri <app>» e «chiedi a <app> …». */
class VoiceAppsTest {
    private val apps = listOf(
        AppEntry("com.openai.chatgpt", "ChatGPT"), AppEntry("com.whatsapp", "WhatsApp"),
        AppEntry("com.google.android.apps.maps", "Maps"), AppEntry("com.google.android.apps.bard", "Gemini"),
        AppEntry("org.telegram.messenger", "Telegram")
    )

    @Test
    fun volumeTimeWeather() {
        assertEquals(Command.Volume(true), VoiceCommands.parse("alza il volume"))
        assertEquals(Command.Volume(false), VoiceCommands.parse("Turn down the volume"))
        assertEquals(Command.Volume(true), VoiceCommands.parse("lauter"))
        assertEquals(Command.Say(SayKind.TIME), VoiceCommands.parse("che ore sono"))
        assertEquals(Command.Say(SayKind.TIME), VoiceCommands.parse("What time is it?"))
        assertEquals(Command.Say(SayKind.WEATHER), VoiceCommands.parse("che tempo fa"))
        assertEquals(Command.Saver, VoiceCommands.parse("attiva lo screensaver"))
        assertEquals(Command.Saver, VoiceCommands.parse("Start the screensaver"))
        assertEquals(Command.Saver, VoiceCommands.parse("Bildschirmschoner starten"))
        assertEquals(Command.Say(SayKind.WEATHER), VoiceCommands.parse("how's the weather"))
    }

    @Test
    fun askParsedInManyLanguages() {
        assertEquals(Command.Ask("chatgpt una ricetta"), VoiceCommands.parse("chiedi a ChatGPT una ricetta"))
        assertEquals(Command.Ask("gemini what is the capital of peru"), VoiceCommands.parse("ask Gemini what is the capital of Peru"))
        assertEquals(Command.Ask("gemini cómo llego"), VoiceCommands.parse("pregunta a Gemini cómo llego"))
    }

    @Test
    fun openAnAppByName() {
        assertEquals("org.telegram.messenger", VoiceApps.open(apps, "Telegram")?.packageName)
        assertEquals("com.whatsapp", VoiceApps.open(apps, "what's app")?.packageName)
        assertEquals("com.google.android.apps.maps", VoiceApps.open(apps, "google maps")?.packageName)
        assertNull(VoiceApps.open(apps, "non esiste"))
    }

    @Test
    fun askTakesTheLongestAppNameAndKeepsTheQuestion() {
        val match = VoiceApps.ask(apps, "chatgpt che tempo fa domani")!!
        assertEquals("com.openai.chatgpt", match.packageName)
        assertEquals("che tempo fa domani", match.text)
        assertNull(VoiceApps.ask(apps, "sconosciuta ciao"))
        assertNull(VoiceApps.ask(apps, "gemini")!!.text)
    }

    @Test
    fun openFallsBackToTheSearchPlan() {
        val plan = VoiceCommands.plan(Command.Open("telegram"), null, emptyList(), webSearchUrl = { "https://s/?q=$it" })
        assertEquals(true, plan is Plan.App && plan.fallback != null)
    }
}
