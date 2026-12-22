// Servizio che gira nel processo avviato da Shizuku con i diritti dell'utente shell (uid 2000), gli stessi di
// "adb shell": possiede i display virtuali delle app del telefono, ci avvia le app e ci inietta i tocchi.
package com.fcaronte.aabrowser.smartphone;

import android.content.ComponentName;
import android.view.MotionEvent;
import android.os.ParcelFileDescriptor;
import android.view.Surface;
import com.fcaronte.aabrowser.smartphone.IWideTouchCallback;

interface IVirtualDisplayService {
    // Convenzione di Shizuku: destroy() ha questo numero di transazione, così lo scollegamento può fermare il processo.
    void destroy() = 16777114;

    // Crea un display virtuale fidato che disegna in [surface] (anche null: le app girano, non si disegna niente).
    // [keyboardOnDisplay]: la tastiera si apre sul display (l'auto) o sullo schermo del telefono.
    // [secure]: prova un display "sicuro", che disegna anche le finestre FLAG_SECURE invece di lasciarle nere (se il
    // sistema lo rifiuta si crea senza).
    // Risponde "OK:<id del display>;<dettagli>" o "ERROR:<motivo>".
    String createDisplay(in Surface surface, int width, int height, int dpi, boolean keyboardOnDisplay, boolean secure) = 1;

    // Nuova superficie (null: in pausa) e nuove misure. "OK" o "ERROR:<motivo>".
    String updateDisplay(int displayId, in Surface surface, int width, int height, int dpi) = 2;

    // Rilascia il display: le sue attività tornano sullo schermo del telefono. "OK" o "ERROR:<motivo>".
    String releaseDisplay(int displayId) = 3;

    // Avvia l'attività sul display (displayId 0 o meno: lo schermo del telefono), o ci porta il suo task.
    String launch(int displayId, in ComponentName component) = 4;

    // Un tocco in pixel del display: il servizio imposta il display dell'evento e lo inietta.
    oneway void touch(int displayId, in MotionEvent event) = 5;

    // Pressione di un tasto (giù e su) sul display, per esempio KEYCODE_BACK.
    oneway void key(int displayId, int keyCode) = 6;

    // Chiude l'app del display, come toglierla dalle recenti: "ok", "none" (non c'era niente) o l'errore.
    String closeApp(int displayId) = 7;

    // Il tasto della tastiera: se è aperta la chiude (Indietro), altrimenti la apre per il campo di testo che ha il
    // focus (un tocco sul campo). "shown", "hidden", "no field", "old android" o "error: ...".
    String toggleKeyboard(int displayId) = 8;

    // Gruppo del display: 1 = quello del telefono (il telefono deve restare acceso, altrimenti il display si ferma),
    // 0 = un gruppo suo (il telefono si può spegnere), -1 = non si sa.
    int phoneGroup(int displayId) = 9;

    // Tiene sveglio il telefono (lo accende subito) con un blocco dello schermo preso dalla shell; false lo lascia.
    // Risponde "OK held interactive=<true|false>", "OK released" o "ERROR:<motivo>" (finisce nel registro dell'app).
    String keepPhoneAwake(boolean on) = 10;

    // Riaccende il telefono spento o bloccato (il tasto di blocco): prende di nuovo il blocco dello schermo e chiama
    // PowerManager.wakeUp. Risponde "OK interactive=<true|false> was=<true|false>" o "ERROR:<motivo>".
    String wakePhone() = 12;

    // Sonda dei tocchi veri dello schermo dell'auto (Wide): trova il display di proiezione di Android Auto (o usa [displayId], se
    // non è negativo) e ci apre un monitor di input (solo lettura: i tocchi continuano ad andare dove andavano). Gli eventi vanno
    // a [callback]. Non tiene sveglio il telefono. La prima riga è "OK:display=..." o "ERROR:<motivo>", le righe dopo sono tutti
    // i display trovati.
    String startTouchMonitor(IWideTouchCallback callback, int displayId) = 13;

    // Chiude il monitor. "OK" o "OK: non era aperto".
    String stopTouchMonitor() = 14;

    // Stato del monitor e display trovati, per il rapporto della pagina di prova.
    String touchMonitorInfo() = 15;

    // Riga di diagnosi: versione di Android, uid, display aperti.
    /** Il prossimo display si crea con le decorazioni di sistema (serve alla schermata Home: senza, Android la porta sul telefono). */
    String setNextDisplayHome(boolean on) = 17;

    /** Avvia la schermata Home (il launcher) sul display, che deve avere le decorazioni di sistema. */
    String launchHome(int displayId) = 18;

    /** Disattiva (false) o riattiva (true) Android Auto per l'utente 0: `pm disable-user` / `pm enable`, mai disinstallarlo. */
    String setAndroidAutoEnabled(boolean enabled) = 19;

    /**
     * Ridà ad Android Auto l'accesso alle notifiche (si perde quando l'app viene disattivata): `cmd notification allow_listener`,
     * solo per un componente del pacchetto di Android Auto. Risponde "OK" o "ERROR:...".
     */
    String allowNotificationListener(String component) = 24;

    /**
     * Cattura l'audio delle app con una politica audio di sistema (la shell ha MODIFY_AUDIO_ROUTING): [kind] 0 = musica e video,
     * 1 = voce del navigatore. L'audio sparisce dall'altoparlante del telefono e arriva qui come PCM a 16 bit: il valore è
     * l'estremo di lettura di un tubo (null se il sistema rifiuta), da cui l'app legge finché non lo chiude o chiama
     * stopAudioCapture.
     */
    ParcelFileDescriptor startAudioCapture(int kind, int sampleRate, int channels) = 20;

    String stopAudioCapture(int kind) = 21;

    /**
     * Apre in sola lettura il vocale WhatsApp più recente (cartelle "WhatsApp Voice Notes" di WhatsApp o Business)
     * modificato dopo sinceMs; null se non c'è o non si legge. L'app non può leggere quelle cartelle, la shell sì.
     */
    ParcelFileDescriptor openVoiceNote(String appPackage, long sinceMs) = 22;

    /** Perché l'ultima startAudioCapture è stata rifiutata (classe e messaggio dell'errore, o il codice della politica). */
    String audioError() = 23;

    String info() = 11;

    /** Apre in Google Maps sul display una navigazione o un indirizzo di Maps (VirtualApps.isMapsLink), nient'altro. */
    String openMapsLink(int displayId, String link) = 30;

    /**
     * «Chiedi a <app> …»: avvia sul display l'app [packageName] con la domanda, nel modo che accetta: testo condiviso
     * (ACTION_SEND), poi ricerca (ACTION_SEARCH); se non ne accetta nessuno la apre soltanto. "OK (sent|search|opened)".
     */
    String askApp(int displayId, String packageName, String text) = 36;

    /**
     * Riconnette i profili vivavoce e musica di un dispositivo Bluetooth già accoppiato (indirizzo MAC): usato dopo
     * che la modalità diretta libera il Bluetooth dell'autoradio aftermarket, per ridare subito le chiamate al
     * Bluetooth vero dell'auto. BluetoothHeadset.connect()/BluetoothA2dp.connect() sono nascosti e chiedono
     * BLUETOOTH_PRIVILEGED: la shell ce l'ha già, un'app normale no. "OK:<dettagli>" o "ERROR:<motivo>".
     */
    String connectBluetoothDevice(String address) = 25;

    /**
     * Accende o spegne il server dell'head unit di Android Auto (porta 5277), che l'app non può avviare (servizio non esportato).
     * Accendere: apre le sue impostazioni su un display virtuale invisibile, tocca i tre puntini e la terza voce (per posizione,
     * non per testo: vale in ogni lingua) e chiude. Spegnere: lo stesso tocco sulla stessa voce. "OK:<dettagli>" o "ERROR:<motivo>".
     */
    String headUnitServer(boolean on) = 26;

    /**
     * Ferma il server chiudendo Android Auto (`am force-stop`): immediato, ma chiude anche una sessione vera di Android Auto.
     * Serve all'uscita da CarWeb, dove il tocco di menu (una decina di secondi) non farebbe in tempo. "OK:<dettagli>" o "ERROR:<motivo>".
     */
    String forceStopHeadUnitServer() = 27;

    /**
     * Dà a CarWeb (e solo a lei) i due permessi per la modalità diretta senza Shizuku: PROJECT_MEDIA e SYSTEM_ALERT_WINDOW con
     * `appops set`. "OK" o "ERROR:<motivo>".
     */
    String allowAutoScreenShare() = 28;

    /**
     * Vero se sul display non c'è più nessun task e quello di [packageName] è sullo schermo del telefono: l'utente l'ha aperta
     * lì (un'app sta in un posto solo) e sul display resta il nero.
     */
    boolean movedToPhone(int displayId, String packageName) = 29;

    /** Sospende o riattiva Android Auto (`pm suspend`): solo il suo pacchetto. Meno invasivo di disattivarlo. */
    String setAndroidAutoSuspended(boolean suspended) = 31;

    /**
     * CarWeb come app predefinita per l'accessorio USB di Android Auto (o, con [set] falso, nessuna predefinita).
     * "OK:…" con la preferenza riletta da Android, o "ERROR:<motivo>".
     */
    String setUsbAccessoryDefault(boolean set) = 32;

    /** Spegne e riaccende il Wi-Fi del telefono. "OK" o "ERROR:<motivo>". */
    String restartWifi() = 33;

    /** L'indirizzo Bluetooth del telefono, nascosto alle app. "OK:<indirizzo>" o "ERROR:<motivo>". */
    String bluetoothAddress() = 34;

    /** Una di queste app suona senza aver chiesto il focus audio. "OK:true", "OK:false" o "ERROR:<motivo>". */
    String playsWithoutFocus(in String[] packages) = 35;

    /** Simula lo stacca e attacca del cavo USB (svc usb resetUsbGadget): l'autoradio rifà il collegamento da capo. "OK" o "ERROR:<motivo>". */
    String replugUsb() = 37;

    /**
     * Chiude Android Auto (force-stop) e dopo un secondo simula lo stacca e attacca del cavo, in un processo staccato: il
     * force-stop può uccidere anche l'app e con lei questo servizio. "OK" appena parte, o "ERROR:<motivo>".
     */
    String restartUsbFromAndroidAuto() = 38;
}
