// SPDX-License-Identifier: GPL-3.0-or-later
package com.fcaronte.aabrowser.ui

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fcaronte.aabrowser.R
import com.fcaronte.aabrowser.phone.PhoneCalls

/**
 * La chiamata sullo schermo dell'auto (Main, anche in modalità diretta): chi chiama o chi si sta chiamando, lo stato e i tasti
 * Rispondi, Rifiuta o Chiudi. La schermata di sistema della chiamata e l'audio restano sul telefono (e sul Bluetooth dell'auto):
 * qui solo quello che serve per accorgersi della chiamata e chiuderla. Compare sopra a tutto, anche con la copertura della guida.
 */
@Composable
fun CallOverlay(context: Context, modifier: Modifier = Modifier) {
    val status = PhoneCalls.live.value
    if (status.state == PhoneCalls.State.IDLE) return
    val ringing = status.state == PhoneCalls.State.RINGING
    if (!ringing) {
        // Chiamata in corso: solo una piccola striscia (nome, durata, tasto per chiudere), poco invasiva
        val seconds = androidx.compose.runtime.produceState(0L, status.state) {
            while (true) {
                val since = PhoneCalls.offhookSince
                value = if (since == 0L) 0L else (android.os.SystemClock.elapsedRealtime() - since) / 1000
                kotlinx.coroutines.delay(1000)
            }
        }
        Box(modifier = modifier.fillMaxWidth().padding(8.dp), contentAlignment = Alignment.TopCenter) {
            Row(
                modifier = Modifier
                    .background(Color(0xE62E7D32), RoundedCornerShape(24.dp))
                    .padding(start = 16.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    "%s  %d:%02d".format(status.name.ifBlank { status.number }.ifBlank { context.getString(R.string.phone_calls_in_progress) }, seconds.value / 60, seconds.value % 60),
                    color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold, maxLines = 1
                )
                Button(
                    onClick = { PhoneCalls.hangUp(context) },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFC62828), contentColor = Color.White),
                    modifier = Modifier.heightIn(min = 44.dp)
                ) { Text(context.getString(R.string.phone_calls_hangup), fontSize = 14.sp) }
            }
        }
        return
    }
    Box(modifier = modifier.fillMaxWidth().padding(12.dp), contentAlignment = Alignment.TopCenter) {
        Column(
            modifier = Modifier
                .widthIn(max = 640.dp)
                .shadow(8.dp, RoundedCornerShape(20.dp))
                .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(20.dp))
                .padding(horizontal = 20.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                context.getString(if (ringing) R.string.phone_calls_incoming else R.string.phone_calls_in_progress),
                color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 16.sp
            )
            Text(
                status.name.ifBlank { status.number }.ifBlank { "…" },
                color = MaterialTheme.colorScheme.onSurface, fontSize = 26.sp, fontWeight = FontWeight.Bold, maxLines = 1
            )
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
                if (ringing) {
                    Button(
                        onClick = { PhoneCalls.answer(context) },
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2E7D32), contentColor = Color.White),
                        modifier = Modifier.heightIn(min = 56.dp).weight(1f)
                    ) { Text(context.getString(R.string.phone_calls_answer), fontSize = 18.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                }
                Button(
                    onClick = { PhoneCalls.hangUp(context) },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFC62828), contentColor = Color.White),
                    modifier = Modifier.heightIn(min = 56.dp).weight(1f)
                ) {
                    Text(
                        context.getString(if (ringing) R.string.phone_calls_decline else R.string.phone_calls_hangup),
                        fontSize = 18.sp, maxLines = 1, overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

/** La domanda di conferma di un comando vocale (chiamare, inviare un messaggio): si vede, e si risponde anche con un tocco. */
@Composable
fun VoiceDialogOverlay(context: Context, modifier: Modifier = Modifier) {
    val dialog = com.fcaronte.aabrowser.phone.PhoneVoice.dialog.value ?: return
    Box(modifier = modifier.fillMaxWidth().padding(12.dp), contentAlignment = Alignment.TopCenter) {
        Column(
            modifier = Modifier
                .widthIn(max = 640.dp)
                .shadow(8.dp, RoundedCornerShape(20.dp))
                .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(20.dp))
                .padding(horizontal = 20.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(dialog.question, color = MaterialTheme.colorScheme.onSurface, fontSize = 20.sp, fontWeight = FontWeight.Bold, maxLines = 4)
            Text(
                if (dialog.listening) context.getString(R.string.phone_dialog_listening) else "…",
                color = MaterialTheme.colorScheme.primary, fontSize = 16.sp
            )
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
                Button(
                    onClick = { com.fcaronte.aabrowser.phone.PhoneVoice.answerByTap(true) },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2E7D32), contentColor = Color.White),
                    modifier = Modifier.heightIn(min = 56.dp).weight(1f)
                ) { Text(context.getString(R.string.phone_dialog_yes), fontSize = 18.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                Button(
                    onClick = { com.fcaronte.aabrowser.phone.PhoneVoice.answerByTap(false) },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFC62828), contentColor = Color.White),
                    modifier = Modifier.heightIn(min = 56.dp).weight(1f)
                ) { Text(context.getString(R.string.phone_dialog_no), fontSize = 18.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            }
        }
    }
}

/** Un messaggio appena arrivato: nome e testo (se non è nascosto) per qualche secondo; un tocco apre i messaggi, 🔊 lo legge. */
@Composable
fun MessageBannerOverlay(context: Context, onOpen: () -> Unit, onRead: (String) -> Unit, modifier: Modifier = Modifier) {
    val banner = com.fcaronte.aabrowser.phone.MessageStore.banner.value ?: return
    androidx.compose.runtime.LaunchedEffect(banner.time) {
        kotlinx.coroutines.delay(9000)
        if (com.fcaronte.aabrowser.phone.MessageStore.banner.value?.time == banner.time) {
            com.fcaronte.aabrowser.phone.MessageStore.banner.value = null
        }
    }
    Box(modifier = modifier.fillMaxWidth().padding(12.dp), contentAlignment = Alignment.BottomCenter) {
        Row(
            modifier = Modifier
                .widthIn(max = 640.dp)
                .shadow(8.dp, RoundedCornerShape(20.dp))
                .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(20.dp))
                .clickable {
                    com.fcaronte.aabrowser.phone.MessageStore.banner.value = null
                    onOpen()
                }
                .padding(horizontal = 18.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(banner.title, color = MaterialTheme.colorScheme.onSurface, fontSize = 20.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                if (banner.text.isNotBlank()) Text(banner.text, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 16.sp, maxLines = 2)
            }
            Button(
                onClick = {
                    com.fcaronte.aabrowser.phone.MessageStore.banner.value = null
                    onRead(banner.title)
                },
                modifier = Modifier.heightIn(min = 48.dp)
            ) { Text(context.getString(R.string.phone_banner_read), fontSize = 16.sp) }
        }
    }
}

/**
 * La prossima svolta (da Google Maps, vedi [com.fcaronte.aabrowser.phone.NavCard]), in alto a sinistra e nello stile dei messaggi.
 * Non prende tocchi: non ruba quelli al video. Con l'orologio in alto a sinistra si mette sotto di lui.
 */
@Composable
fun NavCardOverlay(modifier: Modifier = Modifier) {
    val now = com.fcaronte.aabrowser.phone.NavCard.info.value
    val mode = com.fcaronte.aabrowser.settings.AppSettings.navCard.value
    val position = com.fcaronte.aabrowser.phone.NavCard.Position.from(
        com.fcaronte.aabrowser.settings.AppSettings.navCardPosition.value
    )
    val surface = if (com.fcaronte.aabrowser.direct.DirectState.active.value) com.fcaronte.aabrowser.phone.NavCard.DIRECT else com.fcaronte.aabrowser.phone.NavCard.MAIN
    val frontApp = com.fcaronte.aabrowser.smartphone.VirtualApps.packageOf(com.fcaronte.aabrowser.model.TabManager.activeTab?.url)
    if (!com.fcaronte.aabrowser.phone.NavCard.visible(mode, com.fcaronte.aabrowser.settings.AppSettings.navCardWhere.value, surface, now, frontApp) || now == null) return
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val alignment = when (position) {
        com.fcaronte.aabrowser.phone.NavCard.Position.TOP_LEFT -> if (isRtl) Alignment.TopEnd else Alignment.TopStart
        com.fcaronte.aabrowser.phone.NavCard.Position.TOP_CENTER -> Alignment.TopCenter
        com.fcaronte.aabrowser.phone.NavCard.Position.TOP_RIGHT -> if (isRtl) Alignment.TopStart else Alignment.TopEnd
        com.fcaronte.aabrowser.phone.NavCard.Position.BOTTOM_LEFT -> if (isRtl) Alignment.BottomEnd else Alignment.BottomStart
        com.fcaronte.aabrowser.phone.NavCard.Position.BOTTOM_CENTER -> Alignment.BottomCenter
        com.fcaronte.aabrowser.phone.NavCard.Position.BOTTOM_RIGHT -> if (isRtl) Alignment.BottomStart else Alignment.BottomEnd
    }
    val directClockPosition = if (com.fcaronte.aabrowser.direct.DirectState.active.value) {
        when (com.fcaronte.aabrowser.settings.AppSettings.directClock.value) {
            "top_start" -> if (isRtl) com.fcaronte.aabrowser.phone.NavCard.Position.TOP_RIGHT else com.fcaronte.aabrowser.phone.NavCard.Position.TOP_LEFT
            "top_center" -> com.fcaronte.aabrowser.phone.NavCard.Position.TOP_CENTER
            "top_end" -> if (isRtl) com.fcaronte.aabrowser.phone.NavCard.Position.TOP_LEFT else com.fcaronte.aabrowser.phone.NavCard.Position.TOP_RIGHT
            "bottom_start" -> if (isRtl) com.fcaronte.aabrowser.phone.NavCard.Position.BOTTOM_RIGHT else com.fcaronte.aabrowser.phone.NavCard.Position.BOTTOM_LEFT
            "bottom_center" -> com.fcaronte.aabrowser.phone.NavCard.Position.BOTTOM_CENTER
            "bottom_end" -> if (isRtl) com.fcaronte.aabrowser.phone.NavCard.Position.BOTTOM_LEFT else com.fcaronte.aabrowser.phone.NavCard.Position.BOTTOM_RIGHT
            else -> null
        }
    } else null
    val edgePadding = if (position == directClockPosition) 116.dp else 72.dp
    Box(
        modifier = modifier.fillMaxSize()
            .padding(horizontal = 24.dp)
            .padding(top = if (position.isTop) edgePadding else 0.dp, bottom = if (position.isTop) 0.dp else edgePadding),
        contentAlignment = alignment
    ) {
        Row(
            modifier = Modifier
                .widthIn(max = 640.dp)
                .shadow(8.dp, RoundedCornerShape(20.dp))
                .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(20.dp))
                .padding(horizontal = 18.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            now.arrow?.let {
                androidx.compose.foundation.Image(
                    bitmap = it.asImageBitmap(), contentDescription = null,
                    modifier = Modifier.size(44.dp).background(Color(0xFF3A3840), RoundedCornerShape(10.dp)).padding(4.dp)
                )
            }
            Column {
                if (now.distance.isNotBlank()) Text(now.distance, color = MaterialTheme.colorScheme.onSurface, fontSize = 20.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (now.street.isNotBlank()) {
                    Text(now.street, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

/** L'orologio: in modalità diretta non c'è la barra di Android Auto. Posizione dalle Impostazioni (o spento). */
@Composable
fun ClockOverlay(position: String, modifier: Modifier = Modifier) {
    if (position == "off") return
    val time = androidx.compose.runtime.produceState("") {
        val format = java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT)
        while (true) {
            value = format.format(java.util.Date())
            kotlinx.coroutines.delay(15_000)
        }
    }
    val alignment = when (position) {
        "top_start" -> Alignment.TopStart
        "top_center" -> Alignment.TopCenter
        "bottom_center" -> Alignment.BottomCenter
        "bottom_start" -> Alignment.BottomStart
        "bottom_end" -> Alignment.BottomEnd
        else -> Alignment.TopEnd
    }
    Box(modifier = modifier.fillMaxSize().padding(8.dp), contentAlignment = alignment) {
        Text(
            time.value, color = MaterialTheme.colorScheme.onSurface, fontSize = 18.sp, fontWeight = FontWeight.Bold,
            modifier = Modifier.background(MaterialTheme.colorScheme.surface.copy(alpha = 0.85f), RoundedCornerShape(12.dp))
                .padding(horizontal = 10.dp, vertical = 4.dp)
        )
    }
}

/**
 * L'orologio grande della home in modalità diretta (non c'è la barra di Android Auto): ora, giorno e data, e il meteo (aggiornato
 * ogni 15 minuti; la posizione è quella delle altre schede meteo dell'app). Compare sempre nella home, a prescindere
 * dall'impostazione dell'orologio d'angolo, che vale per le altre pagine.
 */
@Composable
fun HomeClock(modifier: Modifier = Modifier, showWeather: Boolean = true) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val now = androidx.compose.runtime.produceState(java.util.Date()) {
        while (true) {
            value = java.util.Date()
            kotlinx.coroutines.delay(15_000)
        }
    }
    val weather = androidx.compose.runtime.produceState<com.fcaronte.aabrowser.utils.WeatherData?>(null) {
        while (true) {
            // Cache condivisa con la Wide (`WeatherCache`, 05/12/2026): stesso dato, mai due numeri diversi.
            value = com.fcaronte.aabrowser.utils.WeatherCache.get(context) ?: value
            kotlinx.coroutines.delay(60_000L)
        }
    }
    val time = java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT).format(now.value)
    val date = java.text.SimpleDateFormat("EEEE d MMMM", androidx.compose.ui.text.intl.Locale.current.platformLocale).format(now.value)
        .replaceFirstChar { it.titlecase() }
    // Dimensioni ridotte rispetto alle prime versioni (05/12/2026, richiesta dell'utente dopo lo screenshot della Main
    // senza meteo: "forse è da rimpicciolire un pelo"): la soglia `showWeather` nella Main (DashboardScreen) è una
    // larghezza minima in dp, e un blocco più stretto ci sta con più margine agli stessi dp.
    Row(modifier = modifier, verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(time, color = MaterialTheme.colorScheme.onBackground, fontSize = 28.sp, fontWeight = FontWeight.Bold, lineHeight = 30.sp)
            Text(date, color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.7f), fontSize = 13.sp, lineHeight = 17.sp, maxLines = 1)
        }
        weather.value?.takeIf { showWeather }?.let { w ->
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    androidx.compose.material3.Icon(
                        imageVector = w.icon, contentDescription = null,
                        tint = MaterialTheme.colorScheme.onBackground,
                        modifier = Modifier.size(28.dp)
                    )
                    Text("%.0f°".format(w.temperature), color = MaterialTheme.colorScheme.onBackground, fontSize = 28.sp, fontWeight = FontWeight.Bold, lineHeight = 30.sp)
                }
                Text(w.description, color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.7f), fontSize = 13.sp, lineHeight = 17.sp, maxLines = 1)
            }
        }
    }
}
