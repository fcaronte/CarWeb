// SPDX-License-Identifier: GPL-3.0-or-later
package com.fcaronte.aabrowser.ui

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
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
    Box(modifier = modifier.fillMaxWidth().padding(12.dp), contentAlignment = Alignment.TopCenter) {
        Column(
            modifier = Modifier
                .widthIn(max = 640.dp)
                .background(Color(0xE6202124), RoundedCornerShape(20.dp))
                .padding(horizontal = 20.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                context.getString(if (ringing) R.string.phone_calls_incoming else R.string.phone_calls_in_progress),
                color = Color(0xFFBDC1C6), fontSize = 16.sp
            )
            Text(
                status.name.ifBlank { status.number }.ifBlank { "…" },
                color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.Bold, maxLines = 1
            )
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
                if (ringing) {
                    Button(
                        onClick = { PhoneCalls.answer(context) },
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2E7D32)),
                        modifier = Modifier.heightIn(min = 56.dp).weight(1f)
                    ) { Text(context.getString(R.string.phone_calls_answer), fontSize = 18.sp) }
                }
                Button(
                    onClick = { PhoneCalls.hangUp(context) },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFC62828)),
                    modifier = Modifier.heightIn(min = 56.dp).weight(1f)
                ) {
                    Text(
                        context.getString(if (ringing) R.string.phone_calls_decline else R.string.phone_calls_hangup),
                        fontSize = 18.sp
                    )
                }
            }
        }
    }
}
