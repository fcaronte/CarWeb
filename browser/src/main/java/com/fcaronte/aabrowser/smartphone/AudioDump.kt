// SPDX-License-Identifier: GPL-3.0-or-later
package com.fcaronte.aabrowser.smartphone

/** Legge il testo di `dumpsys audio`: chi suona e chi ha chiesto il focus. */
object AudioDump {
    private val started = Regex("""u/pid:(\d+)/\d+ state:started .*?usage=USAGE_(MEDIA|GAME|UNKNOWN)\b""")
    private val focus = Regex("""-- pack: .*?-- uid: (\d+) --""")

    /** Cosa si è letto, in soli numeri: serve quando il controllo dice di no e non si sa perché. */
    fun describe(dump: String, uids: Set<Int>): String {
        val playing = started.findAll(dump).map { it.groupValues[1].toInt() }.toList()
        val focused = focus.findAll(dump).map { it.groupValues[1].toInt() }.toList()
        val players = dump.lineSequence().filter { "AudioPlaybackConfiguration piid" in it }.toList()
        return "chars=${dump.length} apps=${uids.size} players=${players.size} started=${players.count { "state:started" in it }} " +
            "mediaStarted=${playing.size} appPlaying=${uids.count { it in playing }} focusEntries=${focused.size} appFocused=${uids.count { it in focused }}"
    }

    /**
     * Quali di [wanted] (nomi di pacchetto) hanno una sessione multimediale attiva, da `dumpsys media_session`: l'app che ne ha una ha
     * già la sua scheda sul player di Android Auto, e CarWeb non ne mette un'altra. Ogni sessione ha una riga `package=nome` e,
     * poco sotto, `active=true|false` (se manca si conta come attiva).
     */
    fun sessionPackages(dump: String, wanted: Set<String>): Set<String> {
        val lines = dump.lines()
        val found = mutableSetOf<String>()
        for ((i, line) in lines.withIndex()) {
            val name = line.substringAfter("package=", "").trim().substringBefore(' ').substringBefore(',')
            if (name.isEmpty() || name !in wanted) continue
            val window = lines.subList(i + 1, minOf(lines.size, i + 12)).takeWhile { "package=" !in it }
            if (window.none { "active=false" in it }) found += name
        }
        return found
    }

    /** Un'app di [uids] suona e non ha né chiesto il focus ([silent]) né una sessione multimediale ([withSession]): serve la scheda. */
    fun cardNeeded(dump: String, uids: Set<Int>, uidsWithSession: Set<Int>): Boolean {
        val playing = started.findAll(dump).map { it.groupValues[1].toInt() }.toSet()
        return uids.any { it in playing && it !in uidsWithSession }
    }

    /** Almeno uno degli [uids] ha un lettore di media che suona e non è tra chi ha chiesto il focus. */
    fun playsWithoutFocus(dump: String, uids: Set<Int>): Boolean {
        val playing = started.findAll(dump).map { it.groupValues[1].toInt() }.toSet()
        val focused = focus.findAll(dump).map { it.groupValues[1].toInt() }.toSet()
        return uids.any { it in playing && it !in focused }
    }
}
