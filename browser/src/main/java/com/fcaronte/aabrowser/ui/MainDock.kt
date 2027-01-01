package com.fcaronte.aabrowser.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.ExitToApp
import androidx.compose.material.icons.automirrored.filled.MenuOpen
import androidx.compose.material.icons.filled.DragIndicator
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.DesktopWindows
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.RemoveModerator
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Smartphone
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.VerticalSplit
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.fcaronte.aabrowser.R
import com.fcaronte.aabrowser.pages.LocalPlayer
import com.fcaronte.aabrowser.settings.DockOverflow
import com.fcaronte.aabrowser.settings.SidebarAction
import com.fcaronte.aabrowser.web.UrlUtils
import kotlinx.coroutines.delay

/** Larghezza del dock della Main: stretta, i tasti da 44 dp bastano e alla pagina resta più spazio. */
val MAIN_DOCK_WIDTH = 52.dp

private val DOCK_BUTTON = 44.dp
private val DOCK_GAP = 2.dp
private val DOCK_PADDING = 6.dp
private const val DOCK_MORE_CLOSE_MS = 7_000L

/**
 * Il dock della Main: la stessa sidebar della Wide (SidebarAction, scelta e ordine nelle Impostazioni), sul bordo di inizio.
 * Con il dock acceso il tasto rotondo non apre più il menu a ventaglio: apre e chiude il dock (NavigationOverlay). I tasti
 * che aspettano una pagina web (scudo, preferiti, condividi) sono spenti sulla home e sulle pagine dell'app. Se i tasti non
 * ci stanno in altezza, gli ultimi escono in una seconda colonna dal tasto ⋯ ([DockOverflow]); i tocchi sul dock non arrivano alla pagina sotto.
 */
@Composable
fun MainDock(
    actions: List<SidebarAction>,
    currentUrl: String,
    adBlockOff: Boolean?,
    desktopModeOn: Boolean?,
    onAction: (SidebarAction) -> Unit,
    modifier: Modifier = Modifier,
    // Ultimo tasto: spegne il dock e torna al menu rotondo (null = non c'è)
    onTurnOff: (() -> Unit)? = null,
) {
    val webPage = UrlUtils.isWebUrl(currentUrl) && !LocalPlayer.isPlayerUrl(currentUrl)
    var moreOpen by remember { mutableStateOf(false) }
    val colors = LocalSidebarColors.current
    // I tasti in ordine; null è il tasto che spegne il dock
    val items: List<SidebarAction?> = if (onTurnOff != null) actions + null else actions

    @Composable
    fun button(action: SidebarAction?) {
        val enabled = when (action) {
            SidebarAction.ADBLOCK -> adBlockOff != null
            SidebarAction.FAVORITE, SidebarAction.SHARE -> webPage
            SidebarAction.PAIR -> webPage || !currentUrl.startsWith("app://")
            else -> true
        }
        DockButton(
            icon = action?.dockIcon(adBlockOff, desktopModeOn) ?: Icons.AutoMirrored.Filled.MenuOpen,
            label = stringResource(action?.labelRes ?: R.string.dock_turn_off),
            enabled = enabled
        ) {
            moreOpen = false
            if (action == null) onTurnOff?.invoke() else onAction(action)
        }
    }

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val capacity = DockOverflow.capacity((maxHeight - DOCK_PADDING * 2).value, DOCK_BUTTON.value, DOCK_GAP.value)
        val inBar = DockOverflow.inBar(items.size, capacity)
        val rest = items.drop(inBar)
        val showMore = moreOpen && rest.isNotEmpty()

        // Un tocco fuori chiude la seconda colonna senza arrivare alla pagina
        if (showMore) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { moreOpen = false }
            )
            LaunchedEffect(Unit) {
                delay(DOCK_MORE_CLOSE_MS)
                moreOpen = false
            }
        }

        Column(
            modifier = Modifier
                .align(Alignment.CenterStart)
                .fillMaxHeight()
                .width(MAIN_DOCK_WIDTH)
                .background(Color(colors.background).copy(alpha = 0.9f))
                .pointerInput(Unit) {}
                .padding(vertical = DOCK_PADDING),
            verticalArrangement = Arrangement.spacedBy(DOCK_GAP, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            items.take(inBar).forEach { button(it) }
            if (rest.isNotEmpty()) {
                DockButton(Icons.Default.MoreHoriz, stringResource(R.string.dock_more)) { moreOpen = !moreOpen }
            }
        }

        // La seconda colonna, appoggiata sopra la pagina e sopra la barra dell'app del telefono: niente si sposta
        if (showMore) {
            Row(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(start = MAIN_DOCK_WIDTH, bottom = DOCK_PADDING)
                    .shadow(8.dp)
                    .background(Color(colors.overflow))
                    .pointerInput(Unit) {},
                verticalAlignment = Alignment.Bottom
            ) {
                rest.chunked(capacity).forEach { column ->
                    Column(
                        modifier = Modifier.width(MAIN_DOCK_WIDTH).padding(vertical = DOCK_PADDING),
                        verticalArrangement = Arrangement.spacedBy(DOCK_GAP),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        column.forEach { button(it) }
                    }
                }
            }
        }
    }
}

@Composable
private fun DockButton(icon: ImageVector, label: String, enabled: Boolean = true, onClick: () -> Unit) {
    val tint = Color(LocalSidebarColors.current.icon)
    IconButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.size(DOCK_BUTTON),
        colors = IconButtonDefaults.iconButtonColors(
            contentColor = tint,
            disabledContentColor = tint.copy(alpha = 0.35f)
        )
    ) {
        Icon(imageVector = icon, contentDescription = label, modifier = Modifier.size(24.dp))
    }
}

// Scudo barrato se il sito è escluso dall'AdBlock, telefono se il sito è già in desktop (come nel tasto a ventaglio)
internal fun SidebarAction.dockIcon(adBlockOff: Boolean?, desktopModeOn: Boolean?): ImageVector = when (this) {
    SidebarAction.ADBLOCK -> if (adBlockOff == true) Icons.Default.RemoveModerator else Icons.Default.VerifiedUser
    SidebarAction.DESKTOP -> if (desktopModeOn == true) Icons.Default.Smartphone else Icons.Default.DesktopWindows
    else -> icon()
}

// Le icone dei tasti della sidebar: le stesse nella Main e nella Wide (WideDockIcons le disegna su un bitmap)
private fun SidebarAction.icon(): ImageVector = when (this) {
    SidebarAction.HOME -> Icons.Default.Home
    SidebarAction.BACK -> Icons.AutoMirrored.Filled.ArrowBack
    SidebarAction.FORWARD -> Icons.AutoMirrored.Filled.ArrowForward
    SidebarAction.RELOAD -> Icons.Default.Refresh
    SidebarAction.TABS -> Icons.Default.Layers
    SidebarAction.SEARCH -> Icons.Default.Search
    SidebarAction.FAVORITE -> Icons.Default.Star
    SidebarAction.ADBLOCK -> Icons.Default.VerifiedUser
    SidebarAction.DESKTOP -> Icons.Default.DesktopWindows
    SidebarAction.VOICE -> Icons.Default.Mic
    SidebarAction.SHARE -> Icons.Default.Share
    SidebarAction.SETTINGS -> Icons.Default.Settings
    SidebarAction.EXIT -> Icons.AutoMirrored.Filled.ExitToApp
    SidebarAction.PAIR -> Icons.Default.VerticalSplit
    SidebarAction.SWAP -> Icons.Default.SwapHoriz
    SidebarAction.MOVE_FAB -> Icons.Default.Add
}
