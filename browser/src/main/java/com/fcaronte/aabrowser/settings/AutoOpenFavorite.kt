package com.fcaronte.aabrowser.settings

import android.content.Context
import com.fcaronte.aabrowser.model.FavoriteSite
import com.fcaronte.aabrowser.settings.AppSettings
import com.fcaronte.aabrowser.smartphone.FavoriteAppsManager
import com.fcaronte.aabrowser.smartphone.VirtualApps

/**
 * "Usa un preferito come pagina iniziale": si sceglie tra i siti preferiti e le app del telefono con la stella (Altre App,
 * sullo schermo virtuale). Il valore salvato è l'id del sito, oppure l'indirizzo `app://pacchetto` dell'app: un id di sito
 * (un UUID o un numero dei predefiniti) non assomiglia mai a un indirizzo di app.
 */
object AutoOpenFavorite {
    /**
     * Chiave e nome di ogni scelta: prima i siti, poi le app che si possono ancora aprire (installate, con un'icona nel
     * launcher). CarWeb stessa no: all'avvio aprirebbe CarWeb sul display virtuale, che all'avvio aprirebbe CarWeb… a catena.
     */
    fun options(context: Context, sites: List<FavoriteSite>): List<Pair<String, String>> {
        val apps = if (!AppSettings.virtualAppsEnabled.value) emptyList<Pair<String, String>>() else FavoriteAppsManager(context).loadFavoritePackageNames()
            .filter { it != context.packageName && VirtualApps.isAvailable(context, it) }
            .map { VirtualApps.urlFor(it) to VirtualApps.label(context, it) }
        return sites.map { it.id to it.name } + apps
    }

    /** Il pacchetto dell'app scelta; null se la scelta è un sito (o non è una scelta, o Altre App è spento). */
    fun appPackage(id: String?): String? = if (AppSettings.virtualAppsEnabled.value) VirtualApps.packageOf(id) else null

    /**
     * Il pacchetto da aprire all'avvio: [appPackage], ma mai CarWeb stessa (un valore salvato prima, o di un ripristino, non
     * deve far aprire CarWeb dentro CarWeb a ogni avvio).
     */
    fun appToOpenAtStart(context: Context, id: String?): String? = appPackage(id)?.takeIf { it != context.packageName }

    /**
     * L'indirizzo da aprire all'avvio per la scelta [id]: il sito preferito, oppure `app://pacchetto` dell'app se si può ancora
     * aprire. null senza scelta, o se il preferito non c'è più.
     */
    fun urlToOpenAtStart(context: Context, id: String?, sites: List<FavoriteSite>): String? {
        if (id == null) return null
        if (appPackage(id) != null) return appToOpenAtStart(context, id)?.takeIf { VirtualApps.isAvailable(context, it) }?.let { id }
        return sites.find { it.id == id }?.url
    }

    /** Le scelte di «schermo diviso all'avvio»: solo le app (indirizzo e nome), come [options] senza i siti. */
    fun splitOptions(context: Context): List<Pair<String, String>> = options(context, emptyList())

    /**
     * L'app da aprire in schermo diviso all'avvio sull'auto: la scelta salvata, se è ancora installata, non è CarWeb,
     * Shizuku è pronto (senza, la scheda dell'app resterebbe con un errore: meglio lasciare l'avvio normale) e, se la
     * scelta è «solo modalità diretta» (`split_start_scope`, di serie: la funzione è nata pensata per quella), una
     * sessione diretta è davvero attiva — con «anche Android Auto» (`both`) vale sempre, sull'auto.
     */
    fun splitAppToStart(context: Context): String? {
        val pkg = appToOpenAtStart(context, AppSettings.splitStartApp.value.ifEmpty { null }) ?: return null
        if (!VirtualApps.isAvailable(context, pkg)) return null
        if (com.fcaronte.aabrowser.smartphone.ShizukuManager.status(context) != com.fcaronte.aabrowser.smartphone.ShizukuManager.Status.READY) return null
        if (AppSettings.splitStartScope.value == "direct" && !com.fcaronte.aabrowser.direct.DirectState.active.value) return null
        return pkg
    }
}
