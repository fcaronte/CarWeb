package com.fcaronte.aabrowser.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import com.fcaronte.aabrowser.BtInputActivity
import com.fcaronte.aabrowser.R
import com.fcaronte.aabrowser.direct.DirectAndroidAuto
import com.fcaronte.aabrowser.direct.DirectCertificate
import com.fcaronte.aabrowser.settings.AdBlockSettings
import com.fcaronte.aabrowser.settings.AppSettings
import com.fcaronte.aabrowser.adblock.AdBlockLists
import com.fcaronte.aabrowser.settings.BackupRestoreUtils
import com.fcaronte.aabrowser.player.IptvSources
import com.fcaronte.aabrowser.player.PodcastApi
import com.fcaronte.aabrowser.pages.SettingsApi
import com.fcaronte.aabrowser.saver.SaverFiles
import com.fcaronte.aabrowser.saver.SaverSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private sealed interface PhoneDialog {
    class Iptv(val type: IptvSources.Type, val section: IptvSources.Section) : PhoneDialog
    object Rss : PhoneDialog
    class Country(val section: IptvSources.Section) : PhoneDialog
    object AdBlock : PhoneDialog
    object SaverUrl : PhoneDialog
    class SaverName(val file: String) : PhoneDialog
}

/** Le liste M3U: il tipo di un file di playlist non è sempre quello giusto, dipende da chi l'ha salvato. */
private val M3U_TYPES = arrayOf(
    "application/x-mpegurl",
    "application/vnd.apple.mpegurl",
    "audio/mpegurl",
    "audio/x-mpegurl",
    "text/plain",
    "application/octet-stream",
)

/**
 * Quello che si fa solo sul telefono per la pagina delle impostazioni (SettingsNative.phone): i selettori di file di Android,
 * le finestre per scrivere indirizzi e password, i link, la lingua dell'app, i permessi, il log da condividere. Indirizzi e
 * password restano in queste finestre e vanno dritti all'app: la pagina non li vede. Va composta solo dove c'è
 * l'ActivityResultRegistryOwner (la Main sul telefono; in auto non c'è).
 */
@Composable
internal fun SettingsPhoneActions(native: SettingsNative, onFeedback: (String) -> Unit, refresh: () -> Unit) {
    val resources = LocalResources.current
    val context = LocalContext.current
    val activity = LocalActivity.current
    val scope = rememberCoroutineScope()
    var dialog by remember { mutableStateOf<PhoneDialog?>(null) }
    var fileSection by remember { mutableStateOf(IptvSources.Section.TV) }

    val exportFile = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val saved = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openOutputStream(uri, "wt")?.use { BackupRestoreUtils.export(context, it) } == true
                }.getOrDefault(false)
            }
            Toast.makeText(context, if (saved) R.string.backup_success else R.string.backup_error, Toast.LENGTH_LONG).show()
        }
    }

    // Un file .json non ha un tipo su cui contare: dipende da chi l'ha salvato
    val importFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val restored = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openInputStream(uri)?.use { BackupRestoreUtils.import(context, it) } == true
                }.getOrDefault(false)
            }
            Toast.makeText(context, if (restored) R.string.import_success else R.string.import_error, Toast.LENGTH_LONG).show()
            // Il ripristino sostituisce tutto: l'app riparte per rileggerlo
            if (restored) restartApp(context, activity)
        }
    }

    // Salvaschermo: le foto e i video scelti vengono copiati nell'app, in coda a quelli che ci sono
    val saverFiles = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        Toast.makeText(context, R.string.saver_files_copying, Toast.LENGTH_SHORT).show()
        scope.launch {
            val added = withContext(Dispatchers.IO) { SaverFiles.add(context, uris) }
            val skipped = uris.size - added
            val message = resources.getString(R.string.saver_files_added, added) +
                    if (skipped > 0) "\n" + resources.getString(R.string.saver_files_skipped, skipped, SaverFiles.MAX_FILES) else ""
            Toast.makeText(context, message, Toast.LENGTH_LONG).show()
            refresh()
            // Uno solo: si può dargli subito un nome, come a un indirizzo (tanti si rinominano dall'elenco)
            if (added == 1) SaverFiles.list(context).lastOrNull()?.let { dialog = PhoneDialog.SaverName(it.name) }
        }
    }

    // Modalità diretta: il certificato e la chiave (PEM), due file scelti insieme
    val certDoneText = stringResource(R.string.direct_cert_done)
    val certBadText = stringResource(R.string.direct_cert_bad)
    // Due volte lo stesso selettore: il certificato del telefono e quello da autoradio di «Android Auto dentro CarWeb»
    @Composable
    fun certificatePicker(import: (List<String>) -> Unit) = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        scope.launch {
            val message = withContext(Dispatchers.IO) {
                runCatching {
                    import(uris.take(4).map { uri -> context.contentResolver.openInputStream(uri)?.use { it.bufferedReader().readText() }.orEmpty() })
                    certDoneText
                }.getOrElse { certBadText }
            }
            Toast.makeText(context, message, Toast.LENGTH_LONG).show()
            refresh()
        }
    }
    val certificateFiles = certificatePicker { DirectCertificate.importFiles(context, it) }
    val headUnitCertificateFiles = certificatePicker { com.fcaronte.aabrowser.direct.HeadUnitCertificate.importFiles(context, it) }

    val playlistFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        try {
            IptvSources.addFile(context, fileSection, uri)
            refresh()
        } catch (_: Exception) {
            Toast.makeText(context, R.string.iptv_file_error, Toast.LENGTH_LONG).show()
        }
    }

    // I file OPML non hanno un tipo su cui contare: dipende da chi li ha salvati
    val opmlFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val feeds = withContext(Dispatchers.IO) {
                runCatching { PodcastApi.readOpml(context, uri) }.getOrDefault(emptyList())
            }
            if (feeds.isNotEmpty()) IptvSources.addFeeds(context, feeds)
            else Toast.makeText(context, R.string.podcast_opml_error, Toast.LENGTH_LONG).show()
            refresh()
        }
    }

    SideEffect {
        native.phone = { action ->
            val name = action.substringBefore(':')
            val arg = action.substringAfter(':', "")
            // La lista a cui si riferisce l'azione, se è una di quelle ammesse: le liste M3U vanno alla TV e alla Radio, Xtream
            // solo alla TV, i Paesi alla Radio e ai Podcast, RSS e OPML ai Podcast
            fun sectionAmong(vararg allowed: IptvSources.Section): IptvSources.Section? =
                IptvSources.Section.entries.firstOrNull { it.name.equals(arg, ignoreCase = true) }?.takeIf { it in allowed }
            when (name) {
                "open_link" -> openLink(context, arg, onFeedback)
                "share_logs" -> exportAndShareLogs(context, scope)
                "change_language" -> changeLanguage(context)
                "weather_permission" -> activity?.requestPermissions(arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION), 1001)
                "backup_export" -> {
                    val day = SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).format(Date())
                    exportFile.launch("carweb_backup_$day.json")
                }
                "backup_import" -> importFile.launch(arrayOf("*/*"))
                "direct_cert_import" -> certificateFiles.launch(arrayOf("*/*"))
                "headunit_cert_import" -> headUnitCertificateFiles.launch(arrayOf("*/*"))
                "direct_aa_settings" -> DirectAndroidAuto.openSystemSettings(context)
                "phone_calls_permissions" -> {
                    val missing = com.fcaronte.aabrowser.phone.PhoneCalls.missing(context)
                    if (missing.isEmpty()) Toast.makeText(context, R.string.direct_aa_done, Toast.LENGTH_SHORT).show()
                    else activity?.requestPermissions(missing.toTypedArray(), 1007)
                }
                "phone_notification_access" -> runCatching {
                    context.startActivity(android.content.Intent(android.provider.Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
                }
                "accessibility_settings" -> runCatching { com.fcaronte.aabrowser.smartphone.ScreenMirror.openAccessibilitySettings(context) }
                "write_settings_permission" -> runCatching { com.fcaronte.aabrowser.smartphone.ScreenMirror.openWriteSettingsPermission(context) }
                "overlay_permission" -> runCatching { com.fcaronte.aabrowser.smartphone.ScreenMirrorDimOverlay.openOverlayPermission(context) }
                "direct_add_tile" -> addQuickTile(
                    context, com.fcaronte.aabrowser.direct.ConnectTileService::class.java,
                    R.string.direct_connect_shortcut, R.drawable.ic_notification_car,
                )
                "trackpad_add_tile" -> addQuickTile(
                    context, com.fcaronte.aabrowser.TrackpadTileService::class.java,
                    R.string.bt_input_shortcut, R.drawable.ic_tile_trackpad,
                )
                "direct_wireless_permissions" -> {
                    val missing = com.fcaronte.aabrowser.direct.wireless.WirelessConnector(context, com.fcaronte.aabrowser.direct.DirectLog).missingPermissions()
                    if (missing.isEmpty()) Toast.makeText(context, R.string.direct_aa_done, Toast.LENGTH_SHORT).show()
                    else activity?.requestPermissions(missing.toTypedArray(), 1006)
                }
                "iptv_m3u" -> sectionAmong(IptvSources.Section.TV, IptvSources.Section.RADIO)?.let {
                    dialog = PhoneDialog.Iptv(IptvSources.Type.M3U, it)
                }
                "iptv_xtream" -> sectionAmong(IptvSources.Section.TV)?.let {
                    dialog = PhoneDialog.Iptv(IptvSources.Type.XTREAM, it)
                }
                "iptv_file" -> sectionAmong(IptvSources.Section.TV, IptvSources.Section.RADIO)?.let {
                    fileSection = it
                    playlistFile.launch(M3U_TYPES)
                }
                "iptv_country" -> sectionAmong(IptvSources.Section.RADIO, IptvSources.Section.PODCAST)?.let {
                    dialog = PhoneDialog.Country(it)
                }
                "iptv_rss" -> sectionAmong(IptvSources.Section.PODCAST)?.let { dialog = PhoneDialog.Rss }
                "iptv_opml" -> sectionAmong(IptvSources.Section.PODCAST)?.let { opmlFile.launch(arrayOf("*/*")) }
                "adblock_custom" -> dialog = PhoneDialog.AdBlock
                "saver_files" -> saverFiles.launch(arrayOf("image/*", "video/*"))
                "saver_url" -> dialog = PhoneDialog.SaverUrl
                "saver_file_rename" -> dialog = PhoneDialog.SaverName(arg)
                // Mouse e tastiera Bluetooth del telefono per lo schermo dell'auto: una schermata da lasciare aperta
                // (dall'Activity: il contesto di MainScreen non lo è, e senza una nuova attività non può avviarne altre)
                // Apre l'app di Shizuku perché si avvii da lì (CarWeb non può avviarlo: Shizuku non ha un comando per farlo)
                "open_shizuku" -> if (!com.fcaronte.aabrowser.smartphone.ShizukuManager.openApp(context)) {
                    android.widget.Toast.makeText(context, com.fcaronte.aabrowser.R.string.apps_shizuku_missing, android.widget.Toast.LENGTH_SHORT).show()
                }
                "bt_input" -> activity?.startActivity(Intent(activity, BtInputActivity::class.java))
            }
        }
    }
    DisposableEffect(native) {
        onDispose { native.phone = null }
    }

    when (val shown = dialog) {
        is PhoneDialog.Iptv -> IptvSourceDialog(
            shown.type, withGuide = shown.section == IptvSources.Section.TV, onDismiss = { dialog = null }
        ) { name, url, username, password, epg ->
            IptvSources.add(context, shown.section, shown.type, name, url, username, password, epg)
            dialog = null
            refresh()
        }

        is PhoneDialog.Country -> RadioCountryDialog(onDismiss = { dialog = null }) { code ->
            IptvSources.addCountry(context, shown.section, code)
            dialog = null
            refresh()
        }

        PhoneDialog.Rss -> PodcastFeedDialog(onDismiss = { dialog = null }, onAdded = {
            dialog = null
            refresh()
        })

        PhoneDialog.SaverUrl -> SaverLinkDialog(onDismiss = { dialog = null }) { name, address ->
            dialog = null
            SaverSettings.addLink(context, name, address)
            refresh()
        }

        is PhoneDialog.SaverName -> SaverNameDialog(
            initial = SaverFiles.labels(context).firstOrNull { it.first == shown.file }?.second.orEmpty(),
            onDismiss = { dialog = null }
        ) { name ->
            dialog = null
            SaverFiles.rename(context, shown.file, name)
            refresh()
        }

        PhoneDialog.AdBlock -> AdBlockListDialog(
            initial = AdBlockSettings.customListUrl.value,
            onDismiss = { dialog = null },
            onConfirm = { address ->
                dialog = null
                AdBlockSettings.setCustomListUrl(context, address)
                AdBlockLists.choose(context, AdBlockLists.CUSTOM_KEY)
                refresh()
            }
        )

        null -> Unit
    }
}

/** Un link dell'app (README, GitHub, PayPal, caffè) nel browser del telefono; se non c'è, l'indirizzo come messaggio. */
private fun openLink(context: Context, id: String, onFeedback: (String) -> Unit) {
    val url = SettingsApi.linkUrl(context, id) ?: return
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, url.toUri()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (_: Exception) {
        onFeedback(url)
    }
}

/** La scelta della lingua dell'app di Android (13+); prima "Forza inglese" si spegne, altrimenti vincerebbe lui. */
private fun changeLanguage(context: Context) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        if (AppSettings.forceEnglish.value) AppSettings.setForceEnglish(context, false)
        val intent = Intent(Settings.ACTION_APP_LOCALE_SETTINGS).apply {
            data = "package:${context.packageName}".toUri()
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    } else {
        Toast.makeText(context, R.string.language_settings_android_13, Toast.LENGTH_LONG).show()
    }
}

/**
 * Log dell'app in un file da condividere: prima [com.fcaronte.aabrowser.utils.DiagnosticLog] (scritto solo da noi,
 * mai toccato dal rumore di altre app o del sistema: con quello condiviso di `logcat` le righe utili venivano quasi
 * sempre spinte fuori prima della condivisione, segnalato più volte il 05-06/12/2026 con log che non contenevano mai
 * il momento del problema), poi il `logcat` salvato da [com.fcaronte.aabrowser.utils.LogRecorder] o, se manca, quello di sistema (filtrato per UID, non per PID: un servizio che fa ripartire il
 * processo tra la prova e la condivisione — es. una riconnessione della modalità diretta — con `--pid` avrebbe
 * tagliato fuori tutto quello di prima, segnalato dall'utente il 29/11/2026) per il contesto di sistema intorno.
 * La lettura di logcat può durare qualche secondo: fuori dal thread principale, poi la scelta dell'app sul principale.
 */
private fun exportAndShareLogs(context: Context, scope: CoroutineScope) {
    scope.launch {
        val result = withContext(Dispatchers.IO) {
            runCatching {
                val logFile = File(context.cacheDir, "CarWeb_logs.txt")
                fun dump(vararg extra: String): String {
                    val process = Runtime.getRuntime().exec(arrayOf("logcat", "-d", "--uid=${android.os.Process.myUid()}", *extra))
                    return process.inputStream.bufferedReader().use { it.readText() }
                }
                // La nostra copia senza il rumore di sistema, più lunga; il logcat del telefono solo se quella manca.
                // Gli arresti anomali del processo di prima stanno nel loro buffer
                val recorded = com.fcaronte.aabrowser.utils.LogRecorder.read(context)
                val logText = if (recorded.isBlank()) dump() else recorded + "\n----- arresti anomali -----\n" + dump("-b", "crash")
                val diagnostic = com.fcaronte.aabrowser.utils.DiagnosticLog.readAll()
                val combined = "----- DiagnosticLog (solo CarWeb, mai perso) -----\n" +
                    diagnostic.ifBlank { "(vuoto)" } +
                    "\n\n----- logcat di CarWeb (senza gli avvisi di sistema ripetuti) -----\n" +
                    logText.ifBlank { "No logs captured." }
                logFile.writeText(combined)
                FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", logFile)
            }
        }
        result.onSuccess { uri ->
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val chooser = Intent.createChooser(intent, context.getString(R.string.share_logs_title)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(chooser)
        }.onFailure { e ->
            Toast.makeText(context, context.getString(R.string.share_logs_failed, e.message.orEmpty()), Toast.LENGTH_SHORT).show()
        }
    }
}

/** Mette un riquadro di CarWeb nei pannelli rapidi; prima di Android 13 il sistema non lo fa fare all'app e si dice come. */
private fun addQuickTile(context: android.content.Context, tile: Class<*>, label: Int, icon: Int) {
    val manual = { Toast.makeText(context, context.getString(R.string.direct_tile_manual, context.getString(label)), Toast.LENGTH_LONG).show() }
    if (android.os.Build.VERSION.SDK_INT < 33) {
        manual()
        return
    }
    val statusBar = context.getSystemService(android.app.StatusBarManager::class.java) ?: return manual()
    runCatching {
        statusBar.requestAddTileService(
            android.content.ComponentName(context, tile),
            context.getString(label),
            android.graphics.drawable.Icon.createWithResource(context, icon),
            context.mainExecutor,
        ) { result ->
            if (result == android.app.StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED) {
                Toast.makeText(context, R.string.direct_tile_present, Toast.LENGTH_SHORT).show()
            }
        }
    }.onFailure { manual() }
}
