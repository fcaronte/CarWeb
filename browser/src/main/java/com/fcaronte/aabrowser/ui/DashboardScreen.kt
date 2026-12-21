package com.fcaronte.aabrowser.ui

import com.fcaronte.aabrowser.model.FavoritesRepository
import android.app.Application
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.compose.AsyncImage
import com.fcaronte.aabrowser.BuildConfig
import com.fcaronte.aabrowser.R
import com.fcaronte.aabrowser.model.FavoriteSite
import com.fcaronte.aabrowser.model.FavoritesViewModel
import com.fcaronte.aabrowser.model.TabManager
import com.fcaronte.aabrowser.settings.AppSettings
import com.fcaronte.aabrowser.smartphone.VirtualApps
import com.fcaronte.aabrowser.update.UpdateManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun DashboardScreen(
    viewModel: FavoritesViewModel = viewModel(
        factory = ViewModelProvider.AndroidViewModelFactory.getInstance(
            LocalContext.current.applicationContext as Application,
        ),
    ),
    currentWebView: android.webkit.WebView? = null,
    carInputManager: com.fcaronte.aabrowser.CarInputManager? = null,
    inputHostView: android.view.View? = null,
    onSiteSelected: (String, Boolean?, Float?, Float?) -> Unit,
    onOpenTabManager: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenSearch: () -> Unit = {},
    onVoiceCommand: () -> Unit = {},
    onShowFeedback: (String) -> Unit = {},
    onOpenWide: (() -> Unit)? = null,
    onVirtualAppSelected: (String) -> Unit = {},
    onOpenAndroidAuto: () -> Unit = {},
    /** Il tocco sulla barra «in riproduzione»: il pacchetto di chi suona (CarWeb stesso o un'app del telefono). */
    onOpenNowPlaying: (String) -> Unit = {},
    /** Lo schermo è quello del dispositivo (smartphone o stereo Android), non uno schermo dell'auto di Android Auto o della modalità diretta. */
    onDevice: Boolean = false,
) {
    val favorites = viewModel.favorites
    var isEditMode by remember { mutableStateOf(value = false) }
    var siteToEdit by remember { mutableStateOf<FavoriteSite?>(null) }
    var showAddDialog by remember { mutableStateOf(value = false) }
    val lastUrl by AppSettings.lastUrl
    val useThreeColumns by AppSettings.dashboardThreeColumns
    val context = LocalContext.current

    // Le app del telefono con la stella (pagina "Altre App"): si aprono qui con un tocco, in una scheda come una pagina web
    var favoriteApps by remember { mutableStateOf<List<VirtualApps.AppEntry>>(emptyList()) }

    LaunchedEffect(Unit) {
        favoriteApps = withContext(Dispatchers.IO) {
            try {
                VirtualApps.favorites(context)
            } catch (_: Exception) {
                emptyList()
            }
        }
    }

    val currentVersion = remember {
        try {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "1.0"
        } catch (_: Exception) {
            "1.0"
        }
    }

    var updateInfo by remember { mutableStateOf<UpdateManager.UpdateInfo?>(null) }
    var bannerDismissed by remember { mutableStateOf(UpdateManager.isBannerDismissed) }

    val isDarkTheme = MaterialTheme.colorScheme.background.red < 0.5f

    LaunchedEffect(Unit) {
        updateInfo = UpdateManager.checkForUpdates(context)
        updateInfo?.let {
            if (it.isAvailable) {
                UpdateManager.showUpdateNotification(context, it)
            }
        }
    }

    if (showAddDialog) {
        val feedbackMsg = stringResource(R.string.favorite_added)
        val notAllowedMsg = stringResource(R.string.favorite_not_allowed)
        EditFavoriteScreen(
            currentWebView = currentWebView,
            carInputManager = carInputManager,
            inputHostView = inputHostView,
            onBack = { showAddDialog = false },
            onConfirm = { name, url, color, favicon, isDesktop, mobileZoom, desktopZoom, hideUrl ->
                val added = viewModel.addFavorite(name, url, color, favicon, isDesktop, mobileZoom, desktopZoom, hideUrl)
                showAddDialog = false
                onShowFeedback(if (added) feedbackMsg else notAllowedMsg)
            }
        )
        return
    }

    siteToEdit?.let { site ->
        val feedbackMsg = stringResource(R.string.favorite_updated)
        val notAllowedMsg = stringResource(R.string.favorite_not_allowed)
        EditFavoriteScreen(
            site = site,
            currentWebView = currentWebView,
            carInputManager = carInputManager,
            inputHostView = inputHostView,
            onBack = { siteToEdit = null },
            urlLocked = viewModel.isFixed(site),
            onConfirm = { name, url, color, favicon, isDesktop, mobileZoom, desktopZoom, hideUrl ->
                val updated = viewModel.updateFavorite(site, name, url, color, favicon, isDesktop, mobileZoom, desktopZoom, hideUrl)
                siteToEdit = null
                onShowFeedback(if (updated) feedbackMsg else notAllowedMsg)
            }
        )
        return
    }

    PhoneBackHandler(enabled = isEditMode) { isEditMode = false }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
        // Mostra l'immagine di sfondo sfumata solo se il tema è scuro
        if (isDarkTheme) {
            AsyncImage(
                model = "https://images.unsplash.com/photo-1614850523296-d8c1af93d400?q=80&w=2070&auto=format&fit=crop",
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                alpha = 0.2f,
                contentScale = androidx.compose.ui.layout.ContentScale.Crop,
            )
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // Header
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp),
                horizontalAlignment = Alignment.Start,
            ) {
                // Box invece di Row+SpaceBetween: con SpaceBetween l'orologio si centra solo per coincidenza, quando
                // titolo e tasti a destra pesano uguale (05/12/2026, richiesta dell'utente dopo uno screenshot:
                // "il meteo... il testo non è al centro... tutto a destra con lo spazio vuoto a sinistra" — nella Main
                // il titolo "CarWeb" è più corto delle 4 icone a destra, nella Wide "CarWebWide" le pareggia quasi per
                // caso). Qui ogni blocco si ancora al proprio bordo (o al centro) dentro lo stesso Box, indipendentemente
                // da quanto sono larghi gli altri due.
                Box(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.align(Alignment.CenterStart)) {
                        // Il sottotitolo (dashboard_subtitle) è stato tolto (05/12/2026, richiesta dell'utente: "è una
                        // frase lunga e inutile ormai viene tagliata dalle altre funzioni più utili li vicino tipo ora
                        // e meteo"): non aggiunge niente che il titolo e le schede sotto non dicano già.
                        Row(verticalAlignment = Alignment.Bottom, modifier = Modifier.height(36.dp)) {
                            Text(
                                text = stringResource(R.string.app_name),
                                color = MaterialTheme.colorScheme.onBackground,
                                fontSize = 24.sp,
                                fontWeight = FontWeight.Bold,
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = "v$currentVersion",
                                color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.5f),
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.padding(bottom = 2.dp) // Piccolo offset per allineare meglio le baseline
                            )
                        }
                    }

                    // Ora, data e meteo grandi nella home (modalità diretta, o l'opzione): con poco spazio prima si toglie il meteo, poi tutto
                    if (com.fcaronte.aabrowser.direct.DirectState.active.value || com.fcaronte.aabrowser.settings.AppSettings.homeClock.value) {
                        // Soglie abbassate insieme al rimpicciolimento di HomeClock (05/12/2026, richiesta dell'utente:
                        // nella Main il meteo non compariva mai, "è da rimpicciolire un pelo").
                        val width = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp
                        if (width >= 440) HomeClock(showWeather = width >= 600, modifier = Modifier.align(Alignment.Center))
                    }
                    Row(
                        modifier = Modifier.align(Alignment.CenterEnd),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        // Solo in auto: apre CarWebWide, anche se nascosta dal menu di Android Auto. Solo l'icona, come
                        // nella home della Wide (il suo «↗» per tornare alla Main): il testo "CarWebWide" sotto il titolo
                        // allargava troppo quella colonna e spingeva l'orologio/meteo fuori dal centro (05/12/2026,
                        // richiesta dell'utente dopo averlo provato lì: "mi piace di più il vedere solo l'icona senza
                        // testo... allineiamo il comportamento" alla Wide).
                        if (onOpenWide != null) {
                            IconButton(onClick = onOpenWide) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                                    contentDescription = stringResource(R.string.wide_app_name),
                                    tint = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.7f),
                                )
                            }
                        }
                        IconButton(onClick = onVoiceCommand) {
                            Icon(
                                imageVector = Icons.Default.Mic,
                                contentDescription = stringResource(R.string.voice_command_button),
                                tint = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.7f),
                            )
                        }
                        IconButton(onClick = onOpenSearch) {
                            Icon(
                                imageVector = Icons.Default.Search,
                                contentDescription = stringResource(R.string.search_button),
                                tint = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.7f),
                            )
                        }
                        IconButton(onClick = { isEditMode = !isEditMode }) {
                            Icon(
                                imageVector = if (isEditMode) Icons.Default.Check else Icons.Default.Edit,
                                contentDescription = stringResource(R.string.edit_mode_toggle),
                                tint = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.7f),
                            )
                        }
                    }
                }
            }

            // Griglia dei preferiti
            LazyVerticalGrid(
                columns = GridCells.Fixed(if (useThreeColumns) 3 else 2),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.weight(1f),
            ) {
                // Il preferito "Altre App" spento non si mostra; l'indice delle frecce resta quello della lista intera
                // Solo build di prova, e non dentro Android Auto (onOpenWide c'è solo in auto): lì non può funzionare
                val showAndroidAuto = AppSettings.headUnitEnabled.value && onOpenWide == null
                val shown = favorites.filterNot { FavoritesRepository.isHidden(it) }
                // «Avvia Android Auto» (solo build di prova) subito dopo "Altre App"; senza quella tessera, in fondo
                val apps = shown.indexOfFirst { it.url.trimEnd('/').endsWith("player.local/apps") }
                val cut = if (showAndroidAuto && apps >= 0) apps + 1 else shown.size
                val favoriteItem: @Composable (FavoriteSite) -> Unit = { site ->
                    val index = favorites.indexOf(site)
                    FavoriteCard(
                        site = site,
                        isEditMode = isEditMode,
                        onEdit = { siteToEdit = site },
                        onDelete = { viewModel.removeFavorite(site) },
                        canDelete = !viewModel.isFixed(site),
                        onMoveLeft = { viewModel.moveLeft(index) },
                        onMoveRight = { viewModel.moveRight(index) },
                        onClick = {
                            if (!isEditMode) {
                                // Usa l'apertura intelligente: se esiste già fa lo switch, altrimenti apre/carica
                                TabManager.openOrSwitchTo(
                                    url = site.url,
                                    title = site.name,
                                    faviconUrl = site.faviconUrl,
                                    desktopModeOverride = site.isDesktopMode,
                                    mobileZoomOverride = site.mobileZoom,
                                    desktopZoomOverride = site.desktopZoom
                                )
                                onSiteSelected(
                                    site.url,
                                    site.isDesktopMode,
                                    site.mobileZoom,
                                    site.desktopZoom
                                )
                            }
                        },
                    )
                }
                items(shown.take(cut), key = { it.id }) { favoriteItem(it) }
                if (showAndroidAuto) {
                    item(key = "android-auto") { AndroidAutoCard(onClick = { if (!isEditMode) onOpenAndroidAuto() }) }
                }
                items(shown.drop(cut), key = { it.id }) { favoriteItem(it) }

                items(favoriteApps, key = { "app:${it.packageName}" }) { app ->
                    FavoriteAppCard(app = app, onClick = { if (!isEditMode) onVirtualAppSelected(app.packageName) })
                }

                if (isEditMode) {
                    item { AddFavoriteCard(onClick = { showAddDialog = true }) }
                }
            }

            CockpitBar()

            // Update Banner (Sopra i tasti in basso)
            updateInfo?.let { info ->
                if (info.isAvailable && !bannerDismissed) {
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 8.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Row(
                                modifier = Modifier
                                    .weight(1f)
                                    .clickable {
                                        UpdateManager.startDownload(context, info)
                                    },
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    Icons.Default.SystemUpdate,
                                    null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = stringResource(
                                        R.string.update_available,
                                        info.latestVersion
                                    ),
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                            }
                            // Tasto X piccolo e discreto
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = null,
                                modifier = Modifier
                                    .size(16.dp)
                                    .clickable {
                                        bannerDismissed = true
                                        UpdateManager.isBannerDismissed = true
                                    },
                                tint = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.5f)
                            )
                        }
                    }
                }
            }

            // In modalità diretta non c'è il cockpit di Android Auto con il brano in corso: la barra fa le sue veci. Sul dispositivo
            // stesso (smartphone, stereo Android) solo se l'utente lo sceglie; con Android Auto no, c'è il suo player
            val barMode = AppSettings.nowPlayingBar.value
            if (barMode != "off" && (com.fcaronte.aabrowser.direct.DirectState.active.value || (barMode == "device" && onDevice))) {
                NowPlayingBar(modifier = Modifier.padding(top = 4.dp), onOpen = { onOpenNowPlaying(it.pkg) })
            }

            // Bottom Actions
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Button(
                    onClick = {
                        if (lastUrl.isNotEmpty()) {
                            TabManager.openOrSwitchTo(lastUrl)
                            onSiteSelected(lastUrl, null, null, null)
                        }
                    },
                    modifier = Modifier
                        .weight(1f)
                        .height(46.dp),
                    enabled = lastUrl.isNotEmpty(),
                    shape = RoundedCornerShape(23.dp),
                    contentPadding = PaddingValues(horizontal = 8.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant,
                        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    ),
                ) {
                    Icon(Icons.AutoMirrored.Filled.ArrowForward, null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(stringResource(R.string.resume_button), fontSize = 11.sp, maxLines = 1)
                }

                Button(
                    onClick = onOpenTabManager,
                    modifier = Modifier
                        .weight(1f)
                        .height(46.dp),
                    shape = RoundedCornerShape(23.dp),
                    contentPadding = PaddingValues(horizontal = 4.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant,
                        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    ),
                ) {
                    Icon(Icons.Default.Layers, null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(stringResource(R.string.tabs_button), fontSize = 10.sp, maxLines = 1)
                }

                Button(
                    onClick = onOpenSettings,
                    modifier = Modifier
                        .weight(1f)
                        .height(46.dp),
                    shape = RoundedCornerShape(23.dp),
                    contentPadding = PaddingValues(horizontal = 4.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant,
                        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    ),
                ) {
                    Icon(Icons.Default.Settings, null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(stringResource(R.string.settings_button), fontSize = 10.sp, maxLines = 1)
                }
            }
        }
    }
}
