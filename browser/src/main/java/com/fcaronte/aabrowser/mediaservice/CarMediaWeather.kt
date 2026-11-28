package com.fcaronte.aabrowser.mediaservice
import com.fcaronte.aabrowser.mediaservice.CarMediaService.Companion.WEATHER_ACTIONS
import com.fcaronte.aabrowser.mediaservice.CarMediaService.Companion.VOICE_CUSTOM_ACTION
import com.fcaronte.aabrowser.mediaservice.CarMediaService.Companion.TAG
import android.content.Context
import android.support.v4.media.MediaMetadataCompat
import android.support.v4.media.session.PlaybackStateCompat
import com.fcaronte.aabrowser.R
import com.fcaronte.aabrowser.utils.AppLog
import com.fcaronte.aabrowser.utils.fetchWeather
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.time.Duration.Companion.milliseconds

/** The weather card shown on the Android Auto player when nothing plays. */

internal fun CarMediaService.isWeatherEnabled(): Boolean = settingsPreferences.getBoolean("weather_widget_enabled", false)

// Player col meteo: in pausa (Android Auto mostra la scheda senza far partire audio), col ▶ che lo aggiorna e il
// tasto 🎤 dei comandi vocali. ⏮ ⏭ non servono: i tasti al volante non arrivano alla scheda mostrata ma all'ultima
// app che ha riprodotto audio, e il meteo apposta non ne riproduce (toglierebbe l'audio alla radio). I tocchi sulla
// scheda invece arrivano sempre, quindi il 🎤 funziona anche quando in AABrowser non ha ancora suonato niente.
// Solo sul meteo: con una pagina Android Auto lo metterebbe al posto dei suoi ±10 s, e lì va il doppio tocco
internal fun CarMediaService.weatherPlaybackState(): PlaybackStateCompat = PlaybackStateCompat.Builder()
    .setState(PlaybackStateCompat.STATE_PAUSED, 0, 1.0f)
    .setActions(WEATHER_ACTIONS)
    .addCustomAction(
        PlaybackStateCompat.CustomAction.Builder(
            VOICE_CUSTOM_ACTION,
            getString(R.string.voice_command_button),
            R.drawable.ic_voice_command
        ).build()
    )
    .build()

internal fun CarMediaService.checkAndUpdateWeatherMetadata() {
    val prefs = getSharedPreferences("aa_browser_settings", Context.MODE_PRIVATE)
    val weatherEnabled = prefs.getBoolean("weather_widget_enabled", false)
    val currentState = mMediacontrollercompat?.playbackState?.state ?: PlaybackStateCompat.STATE_NONE
    val inCar = isInCar()
    val isWeatherMode = weatherEnabled && inCar && (showingWeather || currentState == PlaybackStateCompat.STATE_NONE) && !isUserPaused

    AppLog.d(TAG, "checkAndUpdateWeatherMetadata: weatherEnabled=$weatherEnabled, inCar=$inCar, showingWeather=$showingWeather, isUserPaused=$isUserPaused, isWeatherMode=$isWeatherMode")

    if (isWeatherMode) {
        // Il player ora mostra il meteo: il caricamento qui sotto lo mette in pausa (non più "nessuno"), e il meteo
        // arrivato si mostra solo se showingWeather è vero
        showingWeather = true
        // Mostra subito uno stato di caricamento per dare feedback all'utente
        val loadingTitle = getString(R.string.weather_loading)
        val loadingMetadata = MediaMetadataCompat.Builder()
            .putString(MediaMetadataCompat.METADATA_KEY_TITLE, loadingTitle)
            .putString(MediaMetadataCompat.METADATA_KEY_ARTIST, getString(R.string.app_name))
            .build()
        setSessionMetadata(loadingMetadata)
        // Già coi tasti mentre carica: se la posizione tarda il player restava senza ⏮ (niente doppio tocco)
        publishPlaybackState(weatherPlaybackState())

        weatherCheckJob?.cancel()
        weatherCheckJob = serviceScope.launch {
            var weather: com.fcaronte.aabrowser.utils.WeatherData? = null
            val delays = listOf(0L, 3000L, 6000L, 10000L, 15000L, 20000L)
            for (delayTime in delays) {
                if (delayTime > 0) {
                    delay(delayTime.milliseconds)
                }
                AppLog.d(TAG, "Starting background weather fetch for CarMediaService (attempt delay ${delayTime}ms)...")
                weather = fetchWeather(applicationContext)
                if (weather != null) break
            }

            if (weather != null && mMediasessioncompat != null) {
                val currentPlayState = mMediacontrollercompat?.playbackState?.state ?: PlaybackStateCompat.STATE_NONE
                val stillWeatherNode = (showingWeather || currentPlayState == PlaybackStateCompat.STATE_NONE) &&
                        !isUserPaused && isInCar() && isWeatherEnabled()

                if (stillWeatherNode) {
                    showingWeather = true
                    val titleStr = "${weather.temperature.toInt()}°C • ${weather.description}"
                    val artistStr = weather.locationName

                    val metadata = MediaMetadataCompat.Builder()
                        .putString(MediaMetadataCompat.METADATA_KEY_TITLE, titleStr)
                        .putString(MediaMetadataCompat.METADATA_KEY_ARTIST, artistStr)
                        .putString(MediaMetadataCompat.METADATA_KEY_DISPLAY_TITLE, titleStr)
                        .putString(MediaMetadataCompat.METADATA_KEY_DISPLAY_SUBTITLE, artistStr)
                        .putBitmap(MediaMetadataCompat.METADATA_KEY_ALBUM_ART, weather.bitmap)
                        .putBitmap(MediaMetadataCompat.METADATA_KEY_DISPLAY_ICON, weather.bitmap)
                        .build()
                    setSessionMetadata(metadata)

                    publishPlaybackState(weatherPlaybackState())

                    updateNotification()
                    AppLog.d(TAG, "CarMediaService metadata & state updated with weather: $titleStr at $artistStr (STATE_PAUSED)")
                }
            }
        }
    } else if ((showingWeather || currentState == PlaybackStateCompat.STATE_NONE) && !isPlayingState(currentState)) {
        // Meteo spento o fuori dall'auto: player vuoto e niente notifica. Prima la notifica restava (staccata
        // dal servizio ma visibile)
        weatherCheckJob?.cancel()
        clearPlayer()
        removeNotification()
    }
}
