package com.fcaronte.aabrowser.ui

import android.webkit.WebView
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.automirrored.filled.ViewSidebar
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.ExitToApp
import androidx.compose.material.icons.automirrored.filled.MenuOpen
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DesktopWindows
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Mic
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
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.fcaronte.aabrowser.CarInputManager
import com.fcaronte.aabrowser.R
import com.fcaronte.aabrowser.settings.AppSettings
import com.fcaronte.aabrowser.settings.FABLocation
import com.fcaronte.aabrowser.settings.FanMenu
import com.fcaronte.aabrowser.settings.SidebarAction
import com.fcaronte.aabrowser.settings.SidebarHost
import com.fcaronte.aabrowser.settings.TabBarMode
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

data class MenuItem(
    val icon: ImageVector,
    val labelRes: Int,
    val onClick: () -> Unit,
)

@Composable
fun NavigationOverlay(
    currentUrl: String,
    onGoBack: () -> Unit,
    onGoForward: () -> Unit,
    onGoHome: () -> Unit,
    onReload: () -> Unit,
    adBlockOff: Boolean? = null, // null: niente sito (pagina locale), true: sito nella whitelist dell'AdBlock
    onToggleAdBlock: () -> Unit = {},
    desktopModeOn: Boolean? = null,
    onToggleDesktopMode: () -> Unit = {},
    onOpenSettings: () -> Unit,
    onOpenTabManager: () -> Unit,
    onSearch: (String) -> Unit,
    onVoiceCommand: () -> Unit = {},
    onExit: () -> Unit,
    onAddToFavorites: () -> Unit = {},
    carInputManager: CarInputManager? = null,
    webView: WebView? = null,
    isVisible: Boolean = true,
    showMenu: Boolean = false,
    onShowMenuChange: (Boolean) -> Unit = {},
    onInteraction: () -> Unit = {},
    // Con il dock nella Main (Impostazioni) il tasto rotondo non apre il menu a ventaglio: apre e chiude il dock, la sidebar
    // con gli stessi tasti della Wide
    dockMode: Boolean = false,
    dockOpen: Boolean = true,
    onDockToggle: () -> Unit = {},
    // Una tastiera Bluetooth (Ctrl+L): ogni numero nuovo apre la ricerca
    searchRequest: Int = 0,
    // Con un'app del telefono davanti: la sua barra è in vista (null = nessuna app). Nel menu a ventaglio il tasto sta al centro
    // del primo anello; con il dock acceso il tasto rotondo apre e chiude dock e barra dell'app insieme (lo decide la Main)
    appBarVisible: Boolean? = null,
    onToggleAppBar: () -> Unit = {},
    // Fuori dalle app del telefono il tasto al centro del primo anello accende il dock della Main
    onEnableDock: () -> Unit = {},
    // Con il dock acceso: ultimo tasto del dock, torna al menu rotondo
    onDisableDock: (() -> Unit)? = null,
    // Due pagine affiancate: la pagina aperta resta e a fianco si apre la home per il secondo sito (di nuovo = si chiude)
    onPairPages: () -> Unit = {},
    // Con due pagine web affiancate: le scambia di posto; null quando non ci sono
    onSwapPages: (() -> Unit)? = null,
) {
    var showQRCode by remember { mutableStateOf(false) }
    var showSearchDialog by remember { mutableStateOf(false) }
    LaunchedEffect(searchRequest) {
        if (searchRequest > 0) showSearchDialog = true
    }

    // Cosa fa ogni tasto del dock: gli stessi gesti del menu a ventaglio
    val sidebarActions by AppSettings.sidebarActions
    val performDockAction: (SidebarAction) -> Unit = { action ->
        onInteraction()
        when (action) {
            SidebarAction.HOME -> onGoHome()
            SidebarAction.BACK -> onGoBack()
            SidebarAction.FORWARD -> onGoForward()
            SidebarAction.RELOAD -> onReload()
            SidebarAction.TABS -> onOpenTabManager()
            SidebarAction.SEARCH -> showSearchDialog = true
            SidebarAction.FAVORITE -> onAddToFavorites()
            SidebarAction.ADBLOCK -> onToggleAdBlock()
            SidebarAction.DESKTOP -> onToggleDesktopMode()
            SidebarAction.VOICE -> onVoiceCommand()
            SidebarAction.SHARE -> showQRCode = true
            SidebarAction.SETTINGS -> onOpenSettings()
            SidebarAction.EXIT -> onExit()
            SidebarAction.PAIR -> onPairPages()
            SidebarAction.SWAP -> onSwapPages?.invoke()
        }
    }

    PhoneBackHandler(enabled = showMenu) {
        onInteraction()
        onShowMenuChange(false)
    }

    val fabLocation by AppSettings.fabLocation
    val appContext = androidx.compose.ui.platform.LocalContext.current.applicationContext
    val tabBarMode by AppSettings.tabBarMode

    val baseAlignment = when (fabLocation) {
        FABLocation.BOTTOM_RIGHT -> Alignment.BottomEnd
        FABLocation.BOTTOM_LEFT -> Alignment.BottomStart
        FABLocation.TOP_RIGHT -> Alignment.TopEnd
        FABLocation.TOP_LEFT -> Alignment.TopStart
    }

    // In basso parte un centimetro sopra l'angolo, per non coprire i tasti in basso dei player (utente, 10/11/2026);
    // trascinandolo si porta anche più giù. Cambiando l'angolo nelle Impostazioni si riparte da lì
    val bottomLiftPx = with(LocalDensity.current) { FAB_BOTTOM_LIFT.toPx() }
    val startsAtBottom = baseAlignment == Alignment.BottomEnd || baseAlignment == Alignment.BottomStart
    var offsetX by remember(baseAlignment) { mutableFloatStateOf(0f) }
    var offsetY by remember(baseAlignment) { mutableFloatStateOf(if (startsAtBottom) -bottomLiftPx else 0f) }

    // Transizione fluida basata esclusivamente sulla visibilità fornita dall'InactivityTracker
    val animatedFabAlpha by animateFloatAsState(
        targetValue = if (isVisible || showMenu) 1f else 0f,
        animationSpec = tween(durationMillis = 350),
        label = "fabAlpha"
    )

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val screenWidth = constraints.maxWidth.toFloat()
        val screenHeight = constraints.maxHeight.toFloat()

        val startX = when (baseAlignment) {
            Alignment.BottomEnd, Alignment.TopEnd -> screenWidth - 16.dp.value
            else -> 16.dp.value
        }
        val topOffset = when (tabBarMode) {
            TabBarMode.OFF -> 0f
            TabBarMode.ALWAYS_ON -> 48.dp.value
            TabBarMode.AUTO_HIDE -> if (isVisible) 48.dp.value else 0f
        }

        val startY = when (baseAlignment) {
            Alignment.BottomEnd, Alignment.BottomStart -> screenHeight - 16.dp.value
            else -> 16.dp.value + topOffset
        }

        // La posizione lasciata dall'utente (si ricorda): vale solo con lo stesso angolo e la stessa misura dello schermo, altrimenti
        // (un altro schermo, una finestra ridimensionata) si riparte da quella di serie
        val savedFab by AppSettings.fabPosition
        androidx.compose.runtime.LaunchedEffect(screenWidth, screenHeight, baseAlignment) {
            val parts = savedFab.split('|')
            if (parts.size == 5 && parts[0] == screenWidth.roundToInt().toString() && parts[1] == screenHeight.roundToInt().toString() &&
                parts[2] == fabLocation.name
            ) {
                parts[3].toFloatOrNull()?.let { offsetX = it }
                parts[4].toFloatOrNull()?.let { offsetY = it }
            }
        }

        // La finestra cambia misura (DeX e finestre libere, split screen): il tasto trascinato altrove non deve restare fuori
        androidx.compose.runtime.LaunchedEffect(screenWidth, screenHeight, baseAlignment) {
            val fabSize = 58f
            val padding = 32f
            val (minX, maxX, minY, maxY) = when (baseAlignment) {
                Alignment.BottomEnd -> arrayOf(-startX + fabSize + padding, 0f, -startY + fabSize + padding, 0f)
                Alignment.BottomStart -> arrayOf(0f, screenWidth - startX - fabSize - padding, -startY + fabSize + padding, 0f)
                Alignment.TopEnd -> arrayOf(-startX + fabSize + padding, 0f, 0f, screenHeight - startY - fabSize - padding)
                else -> arrayOf(0f, screenWidth - startX - fabSize - padding, 0f, screenHeight - startY - fabSize - padding)
            }
            if (minX <= maxX) offsetX = offsetX.coerceIn(minX, maxX)
            if (minY <= maxY) offsetY = offsetY.coerceIn(minY, maxY)
        }

        // La forma e la direzione del ventaglio dipendono da dove sta il centro del tasto (16 dp di margine più metà dei suoi 58)
        val density = LocalDensity.current.density
        val fabCenter = (16f + 29f) * density
        val fanX = if (baseAlignment == Alignment.BottomEnd || baseAlignment == Alignment.TopEnd) {
            screenWidth - fabCenter + offsetX
        } else fabCenter + offsetX
        val fanY = if (startsAtBottom) screenHeight - fabCenter + offsetY else fabCenter + offsetY
        val fan = FanMenu.fan(fanX / density, fanY / density, screenWidth / density, screenHeight / density)
        // Con le lingue da destra a sinistra gli spostamenti sono specchiati: lo è anche il dito che trascina
        val dragDirection = if (LocalLayoutDirection.current == LayoutDirection.Rtl) -1f else 1f

        // Sfondo per chiusura al tocco esterno quando il menu è aperto
        if (showMenu) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.3f))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) {
                        onInteraction()
                        onShowMenuChange(false)
                    }
            )
        }

        // Il dock della Main: la sidebar della Wide, sul bordo di inizio e sotto la barra delle schede
        if (dockMode && dockOpen) {
            val dockTop = when (tabBarMode) {
                TabBarMode.OFF -> 0.dp
                TabBarMode.ALWAYS_ON -> 48.dp
                TabBarMode.AUTO_HIDE -> if (isVisible) 48.dp else 0.dp
            }
            MainDock(
                actions = SidebarAction.inDock(SidebarAction.forHost(sidebarActions, SidebarHost.MAIN), onSwapPages != null),
                currentUrl = currentUrl,
                adBlockOff = adBlockOff,
                desktopModeOn = desktopModeOn,
                onAction = performDockAction,
                onTurnOff = onDisableDock,
                modifier = Modifier.padding(top = dockTop)
            )
        }

        Box(modifier = Modifier.fillMaxSize()) {
            Box(
                modifier = Modifier
                    .align(baseAlignment)
                    .offset { IntOffset(x = offsetX.roundToInt(), y = offsetY.roundToInt()) }
                    .padding(16.dp)
            ) {
                Box {
                    val menuItems = remember(currentUrl, adBlockOff, desktopModeOn, appBarVisible, onSwapPages) {
                        listOf(
                            // Inner Ring (2 items: AdBlock, Desktop Mode)
                            MenuItem(
                                if (adBlockOff == true) Icons.Default.RemoveModerator else Icons.Default.VerifiedUser,
                                R.string.adblock_this_site
                            ) { onInteraction(); onToggleAdBlock(); onShowMenuChange(false) },
                            MenuItem(
                                if (desktopModeOn == true) Icons.Default.Smartphone else Icons.Default.DesktopWindows,
                                when (desktopModeOn) {
                                    true -> R.string.desktop_mode_switch_to_mobile
                                    false -> R.string.desktop_mode_switch_to_desktop
                                    null -> R.string.desktop_mode_this_site
                                }
                            ) { onInteraction(); onToggleDesktopMode(); onShowMenuChange(false) },

                            // Middle Ring (5 items: Back, Forward, Home, Tabs, Refresh)
                            MenuItem(Icons.AutoMirrored.Filled.ArrowBack, R.string.back_button) { onInteraction(); onGoBack(); onShowMenuChange(false) },
                            MenuItem(Icons.AutoMirrored.Filled.ArrowForward, R.string.forward_button) { onInteraction(); onGoForward(); onShowMenuChange(false) },
                            MenuItem(Icons.Default.Home, R.string.home_button) { onInteraction(); onGoHome(); onShowMenuChange(false) },
                            MenuItem(Icons.Default.Layers, R.string.tabs_button) { onInteraction(); onOpenTabManager(); onShowMenuChange(false) },
                            MenuItem(Icons.Default.Refresh, R.string.reload_button) { onInteraction(); onReload(); onShowMenuChange(false) },

                            // Outer Ring (6 items)
                            MenuItem(Icons.Default.Search, R.string.search_button) { onInteraction(); showSearchDialog = true; onShowMenuChange(false) },
                            MenuItem(Icons.Default.Star, R.string.add_to_favorites) { onInteraction(); onAddToFavorites(); onShowMenuChange(false) },
                            MenuItem(Icons.Default.Mic, R.string.voice_command_button) { onInteraction(); onVoiceCommand(); onShowMenuChange(false) },
                            MenuItem(Icons.Default.Share, R.string.share_button) { onInteraction(); showQRCode = true; onShowMenuChange(false) },
                            MenuItem(Icons.Default.VerticalSplit, R.string.pair_button) { onInteraction(); onPairPages(); onShowMenuChange(false) },
                            MenuItem(Icons.Default.Settings, R.string.settings_button) { onInteraction(); onOpenSettings(); onShowMenuChange(false) },
                            MenuItem(Icons.AutoMirrored.Filled.ExitToApp, R.string.exit_button) {
                                onInteraction()
                                onShowMenuChange(false)
                                onExit()
                            },
                        ).toMutableList().also { items ->
                            // Al centro del primo anello (tra AdBlock e desktop), sempre in vista: con un'app del telefono davanti mostra e
                            // nasconde la sua barra; fuori dalle app accende il dock della Main, e da lì il tasto rotondo apre e chiude il dock.
                            // Con un'app davanti (o a fianco) il tasto del dock sta a parte, accanto alle Impostazioni
                            if (appBarVisible != null) {
                                items.add(
                                    items.size - 1,
                                    MenuItem(Icons.AutoMirrored.Filled.ViewSidebar, R.string.main_dock_label) {
                                        onInteraction()
                                        onEnableDock()
                                        onShowMenuChange(false)
                                    }
                                )
                            }
                            if (onSwapPages != null) {
                                items.add(
                                    items.size - 1,
                                    MenuItem(Icons.Default.SwapHoriz, R.string.pair_swap) { onInteraction(); onSwapPages(); onShowMenuChange(false) }
                                )
                            }
                            val visible = appBarVisible ?: false
                            items.add(
                                1,
                                MenuItem(
                                    when {
                                        appBarVisible == null -> Icons.AutoMirrored.Filled.ViewSidebar
                                        visible -> Icons.AutoMirrored.Filled.MenuOpen
                                        else -> Icons.Default.Menu
                                    },
                                    when {
                                        appBarVisible == null -> R.string.main_dock_label
                                        visible -> R.string.vapp_sidebar_hide
                                        else -> R.string.vapp_sidebar_show
                                    }
                                ) {
                                    onInteraction()
                                    if (appBarVisible != null) onToggleAppBar() else onEnableDock()
                                    onShowMenuChange(false)
                                }
                            )
                        }
                    }

                    val ringSizes = fan.rings(menuItems.size)

                    // Con il dock acceso non c'è il menu a ventaglio: i suoi tasti stanno nel dock
                    if (!dockMode) menuItems.forEachIndexed { index, item ->
                        // In quale anello sta il tasto e a che posto
                        var ring = 0
                        var arcIndex = index
                        while (ring < ringSizes.lastIndex && arcIndex >= ringSizes[ring]) {
                            arcIndex -= ringSizes[ring]
                            ring++
                        }
                        val radius = fan.radii[ring].dp

                        val angle = fan.angle(arcIndex, ringSizes[ring])
                        val angleRad = Math.toRadians(angle.toDouble())

                        val targetX = if (showMenu) (cos(angleRad) * radius.value).dp else 0.dp
                        val targetY = if (showMenu) (sin(angleRad) * radius.value).dp else 0.dp

                        val animatedOffsetX by animateDpAsState(
                            targetValue = targetX,
                            animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy),
                            label = "offsetX",
                        )
                        val animatedOffsetY by animateDpAsState(
                            targetValue = targetY,
                            animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy),
                            label = "offsetY",
                        )
                        val alpha by animateFloatAsState(
                            targetValue = if (showMenu) 1f else 0f,
                            label = "alpha"
                        )

                        if (alpha > 0f) {
                            FloatingActionButton(
                                onClick = {
                                    onInteraction()
                                    item.onClick()
                                },
                                containerColor = MaterialTheme.colorScheme.surfaceVariant,
                                contentColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = alpha),
                                shape = CircleShape,
                                modifier = Modifier
                                    .align(Alignment.Center)
                                    .size(46.dp)
                                    .graphicsLayer(alpha = alpha)
                                    .offset {
                                        IntOffset(
                                            x = animatedOffsetX.roundToPx(),
                                            y = animatedOffsetY.roundToPx()
                                        )
                                    },
                            ) {
                                Icon(
                                    imageVector = item.icon,
                                    contentDescription = stringResource(id = item.labelRes),
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                        }
                    }

                    // FAB Principale
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        shadowElevation = if (animatedFabAlpha > 0.1f) 6.dp else 0.dp,
                        modifier = Modifier
                            .size(58.dp)
                            .graphicsLayer(alpha = animatedFabAlpha)
                            .then(
                                if (!showMenu) {
                                    Modifier
                                        // Sostituiamo detectTapGestures con un .clickable diretto,
                                        // che è molto più reattivo sui sistemi automotive touch
                                        .clickable(
                                            interactionSource = remember { MutableInteractionSource() },
                                            indication = null
                                        ) {
                                            onInteraction()
                                            if (dockMode) onDockToggle() else onShowMenuChange(true)
                                        }
                                        .pointerInput(baseAlignment, screenWidth, screenHeight, dragDirection) {
                                            detectDragGestures(onDragEnd = {
                                                // Lasciato: la posizione si ricorda
                                                AppSettings.setFabPosition(
                                                    appContext,
                                                    "${screenWidth.roundToInt()}|${screenHeight.roundToInt()}|${fabLocation.name}|$offsetX|$offsetY"
                                                )
                                            }) { change, dragAmount ->
                                                change.consume()
                                                onInteraction()

                                                val newX = offsetX + dragAmount.x * dragDirection
                                                val newY = offsetY + dragAmount.y

                                                val fabSize = 58f
                                                val padding = 32f

                                                val (minX, maxX, minY, maxY) = when (baseAlignment) {
                                                    Alignment.BottomEnd -> arrayOf(-startX + fabSize + padding, 0f, -startY + fabSize + padding, 0f)
                                                    Alignment.BottomStart -> arrayOf(0f, screenWidth - startX - fabSize - padding, -startY + fabSize + padding, 0f)
                                                    Alignment.TopEnd -> arrayOf(-startX + fabSize + padding, 0f, 0f, screenHeight - startY - fabSize - padding)
                                                    else -> arrayOf(0f, screenWidth - startX - fabSize - padding, 0f, screenHeight - startY - fabSize - padding)
                                                }

                                                offsetX = newX.coerceIn(minX, maxX)
                                                offsetY = newY.coerceIn(minY, maxY)
                                            }
                                        }
                                } else {
                                    Modifier.clickable(
                                        interactionSource = remember { MutableInteractionSource() },
                                        indication = null
                                    ) {
                                        onInteraction()
                                        onShowMenuChange(false)
                                    }
                                }
                            )
                    ) {
                        Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
                            Icon(
                                imageVector = when {
                                    dockMode -> if (dockOpen) Icons.AutoMirrored.Filled.MenuOpen else Icons.Default.Menu
                                    showMenu -> Icons.Default.Close
                                    else -> Icons.Default.Menu
                                },
                                contentDescription = stringResource(R.string.menu_button),
                                modifier = Modifier.size(26.dp),
                            )
                        }
                    }
                }
            }
        }

        // Overlay QR Code
        if (showQRCode) {
            QRCodeOverlay(
                currentUrl = currentUrl,
                onDismiss = { showQRCode = false }
            )
        }

        // Overlay Ricerca
        if (showSearchDialog) {
            SearchOverlay(
                onSearch = { query ->
                    onSearch(query)
                    showSearchDialog = false
                },
                onDismiss = { showSearchDialog = false },
                carInputManager = carInputManager,
                inputView = webView,
            )
        }
    }
}

// Quanto sale dall'angolo in basso la posizione di partenza del tasto di navigazione: circa un centimetro e mezzo (con uno finiva
// sul tasto play di Spotify, con due era troppo alto: utente, 28/11/2026). Dove lo si lascia trascinandolo l'app lo ricorda
private val FAB_BOTTOM_LIFT = 96.dp
