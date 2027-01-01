package com.fcaronte.aabrowser.car

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.graphics.toColorInt
import androidx.compose.ui.graphics.toArgb
import com.fcaronte.aabrowser.R
import com.fcaronte.aabrowser.ui.appColorScheme

// Le schede e le sovrapposizioni che la Wide disegna sopra la pagina (popup dei campi, ascolto vocale, copertura in movimento,
// codice QR, ricerca con la tastiera Bluetooth). Le costruisce la Presentation (createVirtualDisplayAndPresentation), che le
// mette nel riquadro nell'ordine giusto; ognuna salva i suoi riferimenti nella WideScreen e restituisce la vista.

/**
 * Il popup compatto dei campi di testo (tastiera e microfono). Misure in dp: in pixel fissi sugli schermi grandi e ad alta densità
 * (14") i tasti venivano piccoli. Un tocco fuori dalla scheda lo chiude subito.
 */
internal fun WideScreen.buildInputPopup(ctx: Context, dp: Float): FrameLayout {
    val popupOverlay = FrameLayout(ctx).apply {
        layoutParams = FrameLayout.LayoutParams(-1, -1)
        visibility = View.GONE
        setBackgroundColor("#CC000000".toColorInt()) // Sfondo più scuro per contrasto
        setOnClickListener {
            handler.removeCallbacks(hidePopupRunnable)
            visibility = View.GONE
            isInputPopupVisible = false
        }
    }
    popupOverlayReference = popupOverlay

    val inputCard = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        val pad = (12 * dp).toInt()
        setPadding(pad, pad, pad, pad)
        gravity = Gravity.CENTER
        background = GradientDrawable().apply {
            setColor("#202124".toColorInt())
            cornerRadius = 16 * dp
            setStroke(1, "#44464A".toColorInt())
        }
    }

    val btnStyle = { btn: Button, color: String ->
        btn.textSize = 22f
        btn.setTextColor(Color.WHITE)
        btn.background = GradientDrawable().apply {
            setColor(color.toColorInt())
            cornerRadius = 12 * dp
        }
        btn.minWidth = (72 * dp).toInt()
        btn.minHeight = (56 * dp).toInt()
        btn.setPadding((20 * dp).toInt(), (10 * dp).toInt(), (20 * dp).toInt(), (10 * dp).toInt())
    }

    val btnKeyboard = Button(ctx).apply {
        text = "⌨️"
        btnStyle(this, "#3B82F6") // Blue Material
        setOnClickListener {
            handler.removeCallbacks(hidePopupRunnable)
            popupOverlay.visibility = View.GONE
            isInputPopupVisible = false
            openFieldInput()
        }
    }

    val btnMic = Button(ctx).apply {
        text = "🎤"
        btnStyle(this, "#EF4444")
        setOnClickListener {
            handler.removeCallbacks(hidePopupRunnable)
            // Qui ora passi correttamente il riferimento al bottone
            startVoiceListening(ctx, webView, this)
        }
    }

    inputCard.addView(btnKeyboard, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = (16 * dp).toInt() })
    inputCard.addView(btnMic, LinearLayout.LayoutParams(-2, -2))

    val cardLp = FrameLayout.LayoutParams(-2, -2).apply {
        gravity = Gravity.CENTER
    }
    popupOverlay.addView(inputCard, cardLp)
    return popupOverlay
}

/**
 * Il comando vocale in ascolto: in alto nell'area libera, con quello che si sta capendo. Non riceve tocchi (vanno sempre alla
 * pagina); il microfono lo chiude di nuovo.
 */
internal fun WideScreen.buildVoiceCard(ctx: Context, dp: Float): LinearLayout {
    val voiceCard = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        visibility = View.GONE
        val pad = (12 * dp).toInt()
        setPadding(pad * 2, pad, pad * 2, pad)
        background = GradientDrawable().apply {
            setColor("#E6202124".toColorInt())
            cornerRadius = 16 * dp
            setStroke(1, "#44464A".toColorInt())
        }
    }
    val voiceTitle = TextView(ctx).apply {
        text = "🎤 ${strings.getString(R.string.voice_listening)}"
        textSize = 20f
        setTextColor(Color.WHITE)
        gravity = Gravity.CENTER
    }
    val voiceDetail = TextView(ctx).apply {
        textSize = 16f
        setTextColor("#BDC1C6".toColorInt())
        gravity = Gravity.CENTER
    }
    voiceCard.addView(voiceTitle, LinearLayout.LayoutParams(-1, -2))
    voiceCard.addView(voiceDetail, LinearLayout.LayoutParams(-1, -2).apply { topMargin = (4 * dp).toInt() })
    voiceCardReference = voiceCard
    voiceDetailReference = voiceDetail
    return voiceCard
}

/**
 * La scheda della prossima svolta (vedi [com.fcaronte.aabrowser.phone.NavCard]): in alto, a destra della sidebar, nello stile della
 * scheda dei comandi vocali. Non prende tocchi; si aggiorna da sola a ogni notifica di Maps e al cambio dell'impostazione.
 */
internal fun WideScreen.buildNavCard(ctx: Context, dp: Float): LinearLayout {
    val card = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        visibility = View.GONE
        isClickable = false
        isFocusable = false
        val pad = (12 * dp).toInt()
        setPadding(pad * 3 / 2, pad, pad * 3 / 2, pad)
        background = GradientDrawable().apply {
            setColor("#E6202124".toColorInt())
            cornerRadius = 20 * dp
            setStroke(1, "#44464A".toColorInt())
        }
    }
    val arrow = android.widget.ImageView(ctx)
    val texts = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
    val distance = TextView(ctx).apply {
        textSize = 20f
        setTextColor(Color.WHITE)
        setTypeface(typeface, android.graphics.Typeface.BOLD)
        maxLines = 1
        ellipsize = android.text.TextUtils.TruncateAt.END
    }
    val street = TextView(ctx).apply {
        textSize = 16f
        setTextColor("#BDC1C6".toColorInt())
        maxLines = 1
        ellipsize = android.text.TextUtils.TruncateAt.END
        maxWidth = (360 * dp).toInt()
    }
    texts.addView(distance)
    texts.addView(street)
    card.addView(arrow, LinearLayout.LayoutParams((44 * dp).toInt(), (44 * dp).toInt()).apply { rightMargin = (12 * dp).toInt() })
    card.addView(texts)
    val update: () -> Unit = {
        val colors = appColorScheme(ctx, carContext.isDarkMode)
        card.background = GradientDrawable().apply {
            setColor(colors.surfaceVariant.toArgb())
            cornerRadius = 20 * dp
            setStroke((dp).toInt().coerceAtLeast(1), colors.outlineVariant.toArgb())
        }
        distance.setTextColor(colors.onSurface.toArgb())
        street.setTextColor(colors.onSurfaceVariant.toArgb())
        arrow.setColorFilter(colors.onSurface.toArgb(), android.graphics.PorterDuff.Mode.SRC_IN)

        val now = com.fcaronte.aabrowser.phone.NavCard.info.value
        val show = com.fcaronte.aabrowser.phone.NavCard.visible(
            com.fcaronte.aabrowser.settings.AppSettings.navCard.value, com.fcaronte.aabrowser.settings.AppSettings.navCardWhere.value,
            com.fcaronte.aabrowser.phone.NavCard.WIDE, now, virtualApp.frontPackage ?: otherApp.frontPackage
        )
        if (show && now != null) {
            distance.text = now.distance
            distance.visibility = if (now.distance.isBlank()) View.GONE else View.VISIBLE
            street.text = now.street
            street.visibility = if (now.street.isBlank()) View.GONE else View.VISIBLE
            arrow.visibility = if (now.arrow == null) View.GONE else View.VISIBLE
            now.arrow?.let { arrow.setImageBitmap(it) }
            val position = com.fcaronte.aabrowser.phone.NavCard.Position.from(
                com.fcaronte.aabrowser.settings.AppSettings.navCardPosition.value
            )
            (card.layoutParams as? FrameLayout.LayoutParams)?.let {
                val edge = (24 * dp).toInt()
                val leftInset = navCardArea.left
                val rightInset = surfaceWidth - navCardArea.right
                val rightReservation = if (position.isTop) (96 * dp).toInt() else edge
                val centerOffset = com.fcaronte.aabrowser.phone.NavCard.Position.centerOffset(leftInset, rightInset)
                val horizontalMargins = when {
                    position.isLeft -> (leftInset + edge) to (rightInset + edge)
                    position.isRight -> (leftInset + edge) to (rightInset + rightReservation)
                    centerOffset >= 0 -> centerOffset to 0
                    else -> 0 to -centerOffset
                }
                it.gravity = position.gravity
                it.leftMargin = horizontalMargins.first
                it.rightMargin = horizontalMargins.second
                it.topMargin = navCardArea.top + if (position.isTop) (64 * dp).toInt() else 0
                it.bottomMargin = surfaceHeight - navCardArea.bottom +
                    if (position.isTop) 0 else (64 * dp).toInt()
                val arrowLayout = arrow.layoutParams as LinearLayout.LayoutParams
                val horizontalSafeSpace = edge + if (position.isRight) rightReservation else edge
                val maxTextWidth = (
                    navCardArea.width() - horizontalSafeSpace - card.paddingLeft - card.paddingRight -
                        arrowLayout.width - arrowLayout.rightMargin
                    ).coerceAtLeast(1)
                distance.maxWidth = maxTextWidth
                street.maxWidth = minOf((360 * dp).toInt(), maxTextWidth)
                card.layoutParams = it
            }
            card.visibility = View.VISIBLE
        } else {
            card.visibility = View.GONE
        }
    }
    navCardListener = update
    navCardReference = card
    com.fcaronte.aabrowser.phone.NavCard.listen(update)
    // Al primo giro la scheda non è ancora nella schermata e non ha parametri di layout dove scrivere i margini: li si applica quando viene aggiunta.
    card.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(v: View) { update() }
        override fun onViewDetachedFromWindow(v: View) {}
    })
    update()
    return card
}

/** Auto in movimento senza la Modalità passeggero: copre pagina e sidebar, spiega come sbloccare. */
internal fun WideScreen.buildDriveLock(ctx: Context, dp: Float): FrameLayout {
    val driveLock = FrameLayout(ctx).apply {
        visibility = View.GONE
        setBackgroundColor("#101010".toColorInt())
        isClickable = true
    }
    val driveLockCard = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
    }
    driveLockCard.addView(TextView(ctx).apply {
        text = "🚗 ${strings.getString(R.string.drive_lock_title)}"
        textSize = 24f
        setTextColor(Color.WHITE)
        gravity = Gravity.CENTER
    }, LinearLayout.LayoutParams(-1, -2))
    driveLockCard.addView(TextView(ctx).apply {
        text = strings.getString(R.string.drive_lock_message)
        textSize = 18f
        setTextColor("#BDC1C6".toColorInt())
        gravity = Gravity.CENTER
    }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = (12 * dp).toInt() })
    driveLock.addView(driveLockCard, FrameLayout.LayoutParams(-2, -2))
    driveLockReference = driveLock
    driveLockCardReference = driveLockCard
    return driveLock
}

/** Il codice QR della pagina (tasto Condividi): una scheda al centro; un tocco o Indietro la chiudono. */
internal fun WideScreen.buildQrOverlay(ctx: Context, dp: Float): FrameLayout {
    val qrOverlay = FrameLayout(ctx).apply {
        visibility = View.GONE
        setBackgroundColor("#99000000".toColorInt())
        isClickable = true
        setOnClickListener { hideShareCode() }
    }
    val qrCard = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        val pad = (20 * dp).toInt()
        setPadding(pad, pad, pad, pad)
        background = GradientDrawable().apply {
            setColor("#202124".toColorInt())
            cornerRadius = 20 * dp
            setStroke(1, "#44464A".toColorInt())
        }
    }
    qrCard.addView(TextView(ctx).apply {
        text = strings.getString(R.string.qr_code_title)
        textSize = 20f
        setTextColor(Color.WHITE)
        gravity = Gravity.CENTER
    }, LinearLayout.LayoutParams(-2, -2))
    val qrImage = ImageView(ctx).apply {
        setBackgroundColor(Color.WHITE)
        scaleType = ImageView.ScaleType.FIT_CENTER
        contentDescription = strings.getString(R.string.qr_code_label)
    }
    qrCard.addView(qrImage, LinearLayout.LayoutParams(160, 160).apply { topMargin = (14 * dp).toInt() })
    val qrUrl = TextView(ctx).apply {
        textSize = 14f
        setTextColor("#BDC1C6".toColorInt())
        gravity = Gravity.CENTER
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.MIDDLE
    }
    qrCard.addView(qrUrl, LinearLayout.LayoutParams(-1, -2).apply { topMargin = (10 * dp).toInt() })
    qrOverlay.addView(qrCard, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
    qrOverlayReference = qrOverlay
    qrImageReference = qrImage
    qrUrlReference = qrUrl
    return qrOverlay
}

/** La scheda della ricerca scritta con la tastiera Bluetooth ([showBtSearch]). */
internal fun WideScreen.buildBtSearch(ctx: Context, dp: Float): LinearLayout {
    val btSearch = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        visibility = View.GONE
        val pad = (16 * dp).toInt()
        setPadding(pad * 2, pad, pad * 2, pad)
        minimumWidth = (360 * dp).toInt()
        background = GradientDrawable().apply {
            setColor("#F0202124".toColorInt())
            cornerRadius = 16 * dp
            setStroke(1, "#44464A".toColorInt())
        }
    }
    val btSearchTitle = TextView(ctx).apply {
        textSize = 16f
        setTextColor("#BDC1C6".toColorInt())
        gravity = Gravity.CENTER
    }
    val btSearchLine = TextView(ctx).apply {
        textSize = 26f
        setTextColor(Color.WHITE)
        gravity = Gravity.CENTER
        setPadding(0, (8 * dp).toInt(), 0, (4 * dp).toInt())
    }
    btSearch.addView(btSearchTitle, LinearLayout.LayoutParams(-1, -2))
    btSearch.addView(btSearchLine, LinearLayout.LayoutParams(-1, -2))
    btSearchCard = btSearch
    btSearchTitleView = btSearchTitle
    btSearchLineView = btSearchLine
    return btSearch
}
