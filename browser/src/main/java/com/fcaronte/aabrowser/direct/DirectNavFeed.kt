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
class DirectNavFeed(private val context: android.content.Context, private val channel: NavigationStatusChannel) {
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
            val fromText = NavManeuver.of(now.instruction)
            // Waze non scrive la direzione: si legge dalla forma della freccia (verificata dall'utente su 5 icone, 23/12/2026)
            val fromIcon = if (fromText.type == T.UNKNOWN && now.pkg.contains("waze")) NavArrowSampler.read(now) else null
            val exit = if (fromIcon == T.ROUNDABOUT_ENTER_AND_EXIT_CW) NavArrowSampler.exitDigit(now) else null
            val maneuver = if (fromIcon != null) NavManeuver.Result(fromIcon, exit) else fromText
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
            // L'autoradio 1.3 rifiuta (0xff) l'evento senza la via: Waze non la scrive, e la freccia restava ferma sul «dritto»
            // (Ford via AAWireless, 23/12/2026: Maps con la via accettato, Waze senza via rifiutato a ogni invio). Senza via si manda
            // il nome dell'app: non è un dato personale e compare solo sul quadro
            // Waze scrive la via nel solo testo della notifica: per lui «via = istruzione» è la via vera (la scheda di CarWeb la mostrava, il
            // quadro dell'auto restava su «Waze»: utente, 25/12/2026). Non lo è se il testo si legge come un'istruzione di manovra
            val streetName = if (now.street.isBlank()) ""
            else if (now.street != now.instruction) now.street
            else if (now.pkg.contains("waze") && NavManeuver.of(now.street).type == T.UNKNOWN) now.street
            else ""
            // Alla rotonda con l'uscita letta (cifra) il posto della via, che Waze non dà, dice l'uscita (utente, 25/12/2026): il quadro
            // della Ford ha un solo simbolo di rotonda e il posto per la via restava con il nome dell'app
            // Senza la cifra (la rotonda semplice) il posto dice «Rotonda»
            val exitText = if (maneuver.type != T.ROUNDABOUT_ENTER_AND_EXIT_CW) null else runCatching {
                val n = maneuver.exitNumber
                if (n != null && n in 1..9) context.getString(com.fcaronte.aabrowser.R.string.direct_nav_exit, n)
                else context.getString(com.fcaronte.aabrowser.R.string.direct_nav_roundabout)
            }.getOrNull()
            // Rotonda con la via nota: «Uscita 3 · via…» sempre intera, senza limite nostro: se non ci sta, il quadro mette da solo
            // i puntini (prova del 26/12/2026 sulla Ford: il limite di 28 caratteri toglieva la via inutilmente)
            val road = if (exitText != null && streetName.isNotEmpty()) {
                "$exitText · $streetName"
            } else streetName.ifEmpty { exitText ?: if (now.pkg.contains("waze")) "Waze" else if (now.pkg.contains("maps")) "Maps" else "-" }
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
            // Il quadro della Ford (1.3) ha un solo simbolo di rotonda, quello per tornare indietro (utente, 23/12/2026): con le uscite
            // 1-3 si mostra la direzione (guida a destra: 1 = destra, 2 = dritto, 3 = sinistra), dalla 4 resta la rotonda
            val legacyType = if (maneuver.type == T.ROUNDABOUT_ENTER_AND_EXIT_CW) when (maneuver.exitNumber) {
                1 -> T.TURN_NORMAL_RIGHT
                2 -> T.STRAIGHT
                3 -> T.TURN_NORMAL_LEFT
                else -> maneuver.type
            } else maneuver.type
            // Le auto più vecchie leggono ancora i due eventi di una volta
            val turn = NavigationNextTurnEvent.newBuilder().also {
                // La via serve: con Android Auto il quadro strumenti della Ford mostra via, simbolo e metri (foto dell'utente, 22/12/2026)
                if (road.isNotEmpty()) it.road = road
                it.turnSide = when (legacyType) {
                    T.TURN_NORMAL_LEFT, T.TURN_SLIGHT_LEFT, T.TURN_SHARP_LEFT, T.KEEP_LEFT, T.FORK_LEFT, T.U_TURN_LEFT, T.DESTINATION_LEFT ->
                        NavigationNextTurnEvent.TurnSide.LEFT
                    T.UNKNOWN, T.STRAIGHT, T.DESTINATION, T.ROUNDABOUT_ENTER_AND_EXIT_CW -> NavigationNextTurnEvent.TurnSide.UNSPECIFIED
                    else -> NavigationNextTurnEvent.TurnSide.RIGHT
                }
                it.event = legacyEvent(legacyType)
                it.turnNumber = if (legacyType == maneuver.type) maneuver.exitNumber ?: 0 else 0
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
            // Anche solo la svolta, senza la distanza, viene rifiutata (0xff, registro del 23/12/2026): si manda la coppia, con 0 m
            channel.update(state, position, turn, legacyDistance)
            val log = "${maneuver.type.name}${if (legacyType != maneuver.type) " as ${legacyType.name} on the old messages" else ""} ${if (known == null) "no distance" else "${meters / 50 * 50} m"} (car asked: ${channel.active}, ${if (channel.usesModernMessages) "new" else "old"} messages)"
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
