// SPDX-License-Identifier: GPL-3.0-or-later
package com.fcaronte.aabrowser.direct

import aap_protobuf.service.navigationstatus.message.NavigationCurrentPositionOuterClass.NavigationCurrentPosition
import aap_protobuf.service.navigationstatus.message.NavigationDistanceOuterClass.NavigationDistance
import aap_protobuf.service.navigationstatus.message.NavigationManeuverOuterClass.NavigationManeuver
import aap_protobuf.service.navigationstatus.message.NavigationNextTurnDistanceEventOuterClass.NavigationNextTurnDistanceEvent
import aap_protobuf.service.navigationstatus.message.NavigationNextTurnEventOuterClass.NavigationNextTurnEvent
import aap_protobuf.service.navigationstatus.message.NavigationRoadOuterClass.NavigationRoad
import aap_protobuf.service.navigationstatus.message.NavigationStateOuterClass.NavigationState
import aap_protobuf.service.navigationstatus.message.NavigationStatusOuterClass.NavigationStatus
import aap_protobuf.service.navigationstatus.message.NavigationStepDistanceOuterClass.NavigationStepDistance
import aap_protobuf.service.navigationstatus.message.NavigationStepOuterClass.NavigationStep
import android.util.Log
import com.fcaronte.aabrowser.phone.NavCard
import net.prototux.aare.aap.channels.NavigationStatusChannel
import aap_protobuf.service.navigationstatus.message.NavigationManeuverOuterClass.NavigationManeuver.NavigationType as T

/**
 * La prossima svolta di Maps o Waze (la stessa della scheda, `NavCard`) mandata al display di navigazione dell'auto, in modalità
 * diretta (richiesta dell'utente, 22/12/2026: con Android Auto le indicazioni uscivano anche sul navigatore dell'auto). Solo con
 * il servizio che l'autoradio dichiara, sempre attivo (utente, 22/12/2026: niente impostazione in più). CarWeb non si dichiara navigatore: riempie solo il canale che
 * l'auto offre. Nel registro mai vie né testi: solo tipo di manovra e metri.
 */
class DirectNavFeed(private val channel: NavigationStatusChannel) {
    private var active = false
    private var lastLog = ""
    private val listener: () -> Unit = { update() }

    private val handler = android.os.Handler(android.os.Looper.getMainLooper())

    fun start() {
        NavCard.listen(listener)
        // Il canale si apre qualche istante dopo la sua creazione: riprova finché non è aperto
        handler.postDelayed({ update() }, 1500)
    }

    fun stop() {
        handler.removeCallbacksAndMessages(null)
        NavCard.unlisten(listener)
        if (active) runCatching { channel.status(NavigationStatus.NavigationStatusEnum.INACTIVE) }
        active = false
    }

    private fun update() {
        val now = NavCard.info.value
        if (now == null) {
            if (active) {
                active = false
                runCatching { channel.status(NavigationStatus.NavigationStatusEnum.INACTIVE) }
            }
            return
        }
        if (!channel.opened) {
            handler.removeCallbacksAndMessages(null)
            handler.postDelayed({ update() }, 1000)
            return
        }
        runCatching {
            val maneuver = NavManeuver.of(now.instruction)
            // Waze non scrive la direzione: solo la freccia nell'icona. Prima di fidarsi di una lettura della forma si raccolgono
            // campioni (solo una firma in piccolo del disegno e una prima stima, mai testi): utente, 23/12/2026
            if (maneuver.type == T.UNKNOWN) sampleArrow(now)
            // Senza una svolta riconosciuta né una distanza non c'è niente di utile da mostrare: l'auto resterebbe su uno schermo vuoto
            if (maneuver.type == T.UNKNOWN && now.meters == null) {
                if (active) {
                    active = false
                    channel.status(NavigationStatus.NavigationStatusEnum.INACTIVE)
                }
                return
            }
            if (!active) {
                active = true
                channel.status(NavigationStatus.NavigationStatusEnum.ACTIVE)
            }
            val road = if (now.street.isNotBlank() && now.street != now.instruction) now.street else ""
            val step = NavigationStep.newBuilder().setManeuver(
                NavigationManeuver.newBuilder().setType(maneuver.type).also { b -> maneuver.exitNumber?.let { b.roundaboutExitNumber = it } }
            ).also { if (road.isNotEmpty()) it.setRoad(NavigationRoad.newBuilder().setName(road)) }
            val state = NavigationState.newBuilder().addSteps(step).build()
            val known = now.meters
            val meters = known ?: 0
            val position = NavigationCurrentPosition.newBuilder()
                .also {
                    if (known != null) {
                        val units = unitsOf(now.distance, known)
                        val distance = NavigationDistance.newBuilder().setMeters(known).setDisplayValue(now.distance).setDisplayUnits(units)
                        it.setStepDistance(NavigationStepDistance.newBuilder().setDistance(distance).setTimeToStepSeconds(0))
                    }
                }
                .also { if (road.isNotEmpty()) it.setCurrentRoad(NavigationRoad.newBuilder().setName(road)) }
                .build()
            // Le auto più vecchie leggono ancora i due eventi di una volta
            val turn = NavigationNextTurnEvent.newBuilder().also {
                // La via serve: con Android Auto il quadro strumenti della Ford mostra via, simbolo e metri (foto dell'utente, 22/12/2026)
                if (road.isNotEmpty()) it.road = road
                it.turnSide = when (maneuver.type) {
                    T.TURN_NORMAL_LEFT, T.TURN_SLIGHT_LEFT, T.TURN_SHARP_LEFT, T.KEEP_LEFT, T.FORK_LEFT, T.U_TURN_LEFT, T.DESTINATION_LEFT ->
                        NavigationNextTurnEvent.TurnSide.LEFT
                    T.UNKNOWN, T.STRAIGHT, T.DESTINATION, T.ROUNDABOUT_ENTER_AND_EXIT_CW -> NavigationNextTurnEvent.TurnSide.UNSPECIFIED
                    else -> NavigationNextTurnEvent.TurnSide.RIGHT
                }
                it.event = legacyEvent(maneuver.type)
                it.turnNumber = maneuver.exitNumber ?: 0
                it.turnAngle = 0
            }.build()
            // Un'autoradio 1.3 vuole tutti i campi come li manda Android Auto: tempo alla svolta (a ~50 km/h) e distanza da mostrare
            val shown = unitsOf(now.distance, meters)
            val e3 = when (shown) {
                NavigationDistance.DistanceUnits.KILOMETERS_P1, NavigationDistance.DistanceUnits.KILOMETERS -> meters
                else -> meters * 1000
            }.let { if (shown == NavigationDistance.DistanceUnits.METERS) meters * 1000 else it }
            val legacyDistance = NavigationNextTurnDistanceEvent.newBuilder().setDistanceMeters(meters)
                .setTimeToTurnSeconds((meters / 14).coerceAtLeast(1))
                .setDisplayDistanceE3(e3)
                .setDisplayDistanceUnit(
                    when (shown) {
                        NavigationDistance.DistanceUnits.METERS -> NavigationNextTurnDistanceEvent.DistanceUnits.METERS
                        NavigationDistance.DistanceUnits.MILES, NavigationDistance.DistanceUnits.MILES_P1 -> NavigationNextTurnDistanceEvent.DistanceUnits.MILES
                        NavigationDistance.DistanceUnits.FEET -> NavigationNextTurnDistanceEvent.DistanceUnits.FEET
                        NavigationDistance.DistanceUnits.YARDS -> NavigationNextTurnDistanceEvent.DistanceUnits.YARDS
                        else -> NavigationNextTurnDistanceEvent.DistanceUnits.KILOMETERS_P1
                    }
                ).build()
            // Senza la distanza l'autoradio 1.3 rifiuta il messaggio della distanza (0xff, Ford 23/12/2026: restava «0 m»): si manda solo
            // la svolta
            channel.update(state, position, turn, if (known == null) null else legacyDistance)
            val log = "${maneuver.type.name} ${if (known == null) "no distance" else "${meters / 50 * 50} m"} (car asked: ${channel.active}, ${if (channel.usesModernMessages) "new" else "old"} messages)"
            if (log != lastLog) { lastLog = log; Log.i("DirectNav", "sent to the car: $log") }
        }.onFailure { Log.w("DirectNav", "could not send the turn: ${it.javaClass.simpleName}") }
    }

    private fun unitsOf(text: String, meters: Int): NavigationDistance.DistanceUnits {
        val t = text.lowercase()
        return when {
            t.contains("mi") -> NavigationDistance.DistanceUnits.MILES
            t.contains("ft") -> NavigationDistance.DistanceUnits.FEET
            t.contains("yd") -> NavigationDistance.DistanceUnits.YARDS
            t.contains("km") -> NavigationDistance.DistanceUnits.KILOMETERS_P1
            meters >= 1000 -> NavigationDistance.DistanceUnits.KILOMETERS_P1
            else -> NavigationDistance.DistanceUnits.METERS
        }
    }

    private val sampled = HashSet<String>()

    /** Registra la firma (12x12) dell'icona della svolta e la direzione stimata, una volta per disegno diverso (al massimo 60). */
    private fun sampleArrow(now: NavCard.Info) {
        val arrow = now.arrow ?: return
        if (sampled.size >= 60) return
        runCatching {
            val n = 12
            val small = android.graphics.Bitmap.createScaledBitmap(arrow, n, n, true)
            val bg = small.getPixel(0, 0)
            fun content(c: Int): Boolean {
                val a = android.graphics.Color.alpha(c)
                if (android.graphics.Color.alpha(bg) < 64) return a > 96
                val d = Math.abs(android.graphics.Color.red(c) - android.graphics.Color.red(bg)) +
                    Math.abs(android.graphics.Color.green(c) - android.graphics.Color.green(bg)) +
                    Math.abs(android.graphics.Color.blue(c) - android.graphics.Color.blue(bg))
                return d > 120
            }
            val bits = StringBuilder()
            var count = 0
            var topX = 0.0; var topN = 0; var botX = 0.0; var botN = 0
            for (y in 0 until n) for (x in 0 until n) {
                val on = content(small.getPixel(x, y))
                bits.append(if (on) '1' else '0')
                if (on) {
                    count++
                    if (y < n / 3) { topX += x; topN++ } else if (y >= n * 2 / 3) { botX += x; botN++ }
                }
            }
            val sig = bits.toString().chunked(4).joinToString("") { Integer.toHexString(it.toInt(2)) }
            if (!sampled.add(sig)) return
            val guess = if (count < 8 || topN == 0 || botN == 0) "?" else {
                val diff = topX / topN - botX / botN
                if (diff > 1.5) "R" else if (diff < -1.5) "L" else "S"
            }
            Log.i("DirectNav", "icon sample ${n}x$n sig=$sig pixels=$count guess=$guess meters=${now.meters ?: -1}")
        }
    }

    private fun legacyEvent(type: T): NavigationNextTurnEvent.NextTurnEnum = when (type) {
        T.TURN_SLIGHT_LEFT, T.TURN_SLIGHT_RIGHT -> NavigationNextTurnEvent.NextTurnEnum.SLIGHT_TURN
        T.TURN_NORMAL_LEFT, T.TURN_NORMAL_RIGHT -> NavigationNextTurnEvent.NextTurnEnum.TURN
        T.TURN_SHARP_LEFT, T.TURN_SHARP_RIGHT -> NavigationNextTurnEvent.NextTurnEnum.SHARP_TURN
        T.U_TURN_LEFT, T.U_TURN_RIGHT -> NavigationNextTurnEvent.NextTurnEnum.U_TURN
        T.KEEP_LEFT, T.KEEP_RIGHT, T.FORK_LEFT, T.FORK_RIGHT -> NavigationNextTurnEvent.NextTurnEnum.FORK
        T.ROUNDABOUT_ENTER_AND_EXIT_CW -> NavigationNextTurnEvent.NextTurnEnum.ROUNDABOUT_ENTER_AND_EXIT
        T.STRAIGHT -> NavigationNextTurnEvent.NextTurnEnum.STRAIGHT
        T.DESTINATION, T.DESTINATION_LEFT, T.DESTINATION_RIGHT -> NavigationNextTurnEvent.NextTurnEnum.DESTINATION
        else -> NavigationNextTurnEvent.NextTurnEnum.UNKNOWN
    }
}
