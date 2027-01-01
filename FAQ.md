# CarWeb: FAQ / Domande frequenti

🇮🇹 [Vai alle domande in italiano](#domande-frequenti)

## Frequently asked questions

**Why is Netflix (or other protected video) black?**
Protected video (Netflix and the like, Widevine L1) cannot be drawn on a virtual screen: Android does not allow it. It is a limit of Android, not something CarWeb can turn on. The same goes for some banking apps and Poste, which hide their windows: they are shown only if the phone allows it, otherwise they stay black, and CarWeb tells you when an app stays black.

**Do I need Shizuku?**
Not for the browser. [Shizuku](https://shizuku.rikka.app) is needed to use the phone's apps on the car screen the nice way (touch, side bar, keyboard). Without it, "Other Apps" uses Android's own screen mirroring: see "Screen mirroring (without Shizuku)" in the [README](README.md).

**What can't I do without Shizuku in direct mode?**
Direct mode works without Shizuku, but with limits that come from Android, not from CarWeb:
* **Some apps play no sound in the car.** Without Shizuku the sound is taken through screen sharing, and Android lets each app refuse that: Spotify and some other music apps do, so they stay silent in the car (CarWeb shows a notice when it sees this). With Shizuku they are heard.
* **The voice of navigation apps** (Waze, Maps) cannot be taken to the car: it stays on the phone.
* **Some apps stay black** (protected content, banks): see the answer above; a limit of Android that Shizuku does not remove.
* **Spotify on the web works**: open it in CarWeb's browser (open.spotify.com) and it is heard in the car without Shizuku.
* The title and cover of what is playing reach the car's display in any case.
If Shizuku drops when you plug in the USB cable, start it again: Settings > Direct mode has an "Open Shizuku" button, and the audio comes back by itself when it is running.

**How do I use direct mode? Where do I start?**
Start with the **USB cable**: it is the simplest way to try it, and the wireless connection (Bluetooth pairing, then Wi-Fi) is easier to set up once the cable works.
1. In CarWeb, open Settings > Direct mode and turn on "Direct mode" (it is off by default).
2. Certificate: cars from the factory want Android Auto's own certificate. In "Phone certificate" tap "Download" (or "Import file" if you have one). Without it CarWeb uses its own, which only suits test head units.
3. Recommended: have [Shizuku](https://shizuku.rikka.app) running, so the sound reaches the car by itself. Without it the sound goes through Android's screen sharing and asks for a confirmation on the phone.
4. Plug the phone into the car with the cable. The first time, Android asks which app to use for the USB accessory: choose CarWeb and "Always". By then Android Auto has probably already started on its own: unplug the cable and plug it in again, and direct mode starts. From then on, CarWeb is chosen by itself.
5. If Android Auto still opens instead, see the next question.
Direct mode is still new and has not been tried in most cars: if something does not work, send the log from Settings.

**With the USB cable, Android Auto starts instead of CarWeb's direct mode (or nothing starts).**
Android Auto and CarWeb both want the same USB connection, and the first one to open it wins. If native Android Auto wins, unplug the cable and plug it in again. To make CarWeb take it: turn on Settings > Direct mode > "Free the connection from Android Auto" (needs Shizuku). If Android Auto holds the connection, CarWeb closes it and simulates unplugging and plugging the cable: the car screen goes off for a few seconds and then direct mode starts (some head units need you to replug the cable by hand). Android Auto then stays stopped until you open it yourself; open the Android Auto app once to get it back.

**The installation is "blocked" when I open the APK from Chrome.**
Don't open the APK from the browser. Open [KingInstaller](https://github.com/fcaronte/KingInstaller/releases), select the APK from inside it and install from there (unless you only use direct mode, which needs neither KingInstaller nor the Android Auto "unlocking").

**How do I install or update CarWeb?**
Always go through [KingInstaller](https://github.com/fcaronte/KingInstaller/releases), never by opening the APK from the browser or the file manager: open KingInstaller, select the APK from inside it and install from there. Use **the method that worked the first time on your phone** and keep using it for every update.
* **Updates:** CarWeb opens the update inside KingInstaller by itself. Install it there with the same method as before.
* **Which method:** first try the one **without Shizuku** (KingInstaller's own). If KingInstaller says the app will probably not work in the car, install it again with **KingInstaller + Shizuku**. Samsung and Pixel work directly without Shizuku; other phones usually need it (Xiaomi / POCO / Redmi: try both ways).
* **If the installation is blocked** (for example when the APK is opened from Chrome): see the next question and the steps below.

**What do I have to turn on in Android to install (Developer options and permission to install)?**
The names change with the brand and the Android version, but typically:
1. **Developer options:** Settings > About phone, then tap **Build number** seven times (on Samsung: Software information > Build number; on Xiaomi / POCO / Redmi: tap **OS version** or **MIUI version** seven times). Then open Settings > System > **Developer options** (on some phones it is in "Additional settings"). KingInstaller with Shizuku and Shizuku itself need "USB debugging" (or "Wireless debugging") turned on here.
2. **Allow installing the APK:** the first time, Android asks to allow KingInstaller to install apps: tap Settings in the message and turn on **Allow from this source** (or Settings > Apps > Special app access > **Install unknown apps** > KingInstaller). On very old Android versions it is Settings > Security > **Unknown sources**.

**The car does not show CarWeb (or any app that is not from the Play Store).**
Android Auto hides apps that are not installed from the Play Store until you turn on **"Unknown sources"** in its own developer settings (it is a different thing from the Android option above, and it is needed in every case):
1. Open **Android Auto** settings on the phone (Settings > Connected devices > Connection preferences > Android Auto, or search "Android Auto" in Settings).
2. Scroll down and tap **Version** (or "Version and permission info") about **ten times**, until a message says you are now a developer. Confirm with OK if asked.
3. Tap the three dots at the top right and choose **Developer settings**.
4. Turn on **Unknown sources**.
5. Disconnect and reconnect the phone to the car (or restart Android Auto): CarWeb and CarWebWide appear in the car's app list. If they are still missing, check that they are not hidden in Android Auto's "Customize launcher".

**Shizuku does not seem to work on my phone.**
Check first that Shizuku is running (the status is at the top of the "Other Apps" page; after a restart it has to be started again). If it still fails, some phones need extra options in Developer options. The names change with the brand and the Android version, but typically:
* **Xiaomi / POCO / Redmi:** turn on "USB debugging (Security settings)" (you may need to sign in to a Xiaomi account) and, if it is there, "Install via USB".
* **Realme / Oppo / OnePlus:** turn on "Disable permission monitoring" (and keep "USB debugging" on).
* **Others:** make sure "USB debugging" (or "Wireless debugging", which needs Wi-Fi) is on.

If Shizuku still does not start, its own guide for your brand is on [shizuku.rikka.app](https://shizuku.rikka.app).

**Android does not let me turn on Accessibility or Notification access for CarWeb ("restricted setting").**
Both are optional: accessibility is only used for screen mirroring without Shizuku, notification access only for messages. Android blocks them for apps installed outside the Play Store, until you allow them once:
1. Open Settings > Apps > CarWeb (or press and hold the CarWeb icon > App info).
2. Tap the three dots at the top right and choose **"Allow restricted settings"** (on some phones you must first try to turn the option on, so that the message appears, and then come back here).
3. Go back to Settings > Accessibility (or Notification access) and turn CarWeb on ("CarWeb mirroring" in Accessibility).

Android turns Accessibility off by itself every time the app is killed or updated: if touch in mirroring stops working, turn it on again. Here are the steps in pictures (from a Pixel in Italian; names and positions can differ on other phones), and the full list is in the [README](README.md#how-to-enable-accessibility):

<img src="assets/accessibility-setup.gif" alt="The ten steps to enable CarWeb's Accessibility service" width="320">

**Maps and Waze directions on the car's instrument cluster or in the turn card (direct mode).**
They come from the navigation notification of the app, so they depend on how it is started. **Maps:** start it from the phone as usual (CarWeb needs Notification access). **Waze:** it posts that notification only when it believes it is in Android Auto, so open it **inside Android Auto in CarWeb** (the "Android Auto" window); started from the phone alone it sends nothing. From Waze's icon CarWeb reads the turn direction and the roundabout exit number. What the cluster shows depends on the car: for example a Ford SYNC 3.2 shows arrows and distance, and a roundabout as right, straight or left by exit; some cars show nothing.

**When I open CarWebWide, the voice of Google Maps stops.**
It is Android Auto, not CarWeb: CarWebWide is a *navigation* app (that is how it gets the whole map area to draw on), and Android Auto allows only one navigation app at a time, so opening it takes the place of the one that is open. Maps, when it runs inside Android Auto, stops speaking at once; Waze keeps speaking. The same happens with any other full-screen navigation app, while apps that are not for navigation do not interrupt it. CarWeb does not ask for the audio focus or start a navigation in that moment, and it cannot change this. If you need Maps' voice, use CarWeb (the browser) instead of CarWebWide while you drive with Maps, or start Waze.

**CarWeb and CarWebWide open together (for example when I start Waze).**
It comes from the option **"Player tap opens CarWeb"**: when the Wide starts in a way the app takes for the voice command "open CarWeb", it brings the Main to the front too. If it bothers you, turn that option off in Settings (you lose "open CarWeb" by voice from the player card), or open CarWebWide yourself from Android Auto's app menu.

**Can I use it while driving?**
No. CarWeb works only when the car is parked: while moving the page is covered by a message. The optional "Passenger mode" and "Passenger keyboard" settings are meant for passengers only, never for the driver.

**The Android Auto button at the top right never disappears.**
It is not a CarWeb bug. With low DPI Android Auto sees a very large screen and stops hiding the button; raising the DPI makes it fade again. The app cannot hide it.

**After installing a new APK in the car, the player (or the weather) does not appear.**
After an installation Android Auto may not ask the player again. CarWeb now restarts itself after about 25 seconds to bring it back; if it does not, tap "Exit" and open CarWeb again.

**A phone app plays on top of Spotify or the car radio.**
CarWeb takes the audio focus on behalf of an app that does not ask for it, so the other audio stops. The reverse is not possible: if you then start Spotify, the app keeps playing, because Android lets no app silence or pause another one. Pause it in the app itself or close its tab. In screen mirroring use the "Stop the other audio" button of the side bar.

**Can I speak to Gemini or the assistant to drive CarWeb?**
Not completely: Gemini does not send CarWeb the voice searches. CarWeb has its own voice commands (microphone button) and understands "open CarWeb". See "Voice commands" in the [README](README.md).

**Why can't I drag, zoom with two fingers or use the docked keyboard in CarWebWide?**
They are limits set by Google for Android Auto apps: the host gives no finger position for drags and only its own full-screen keyboard is allowed (CarWeb offers the optional Passenger keyboard instead).

**My phone is not a Samsung or a Pixel. Will it work?**
Not every phone allows everything: the status of Shizuku and of the phone is at the top of the "Other Apps" page. Xiaomi / POCO / Redmi work too; whether KingInstaller needs Shizuku there is not certain, so try both ways.

**My car draws its own bar over the bottom of CarWeb (keyboard, round button or videos end up under it).**
Some cars (for example some vertical Renault screens) draw a bar of their own without telling the app. Turn on Settings > "Bottom margin" and raise the value until everything stays above the bar: 85-90 dp is a good start, steps of 5.

**Audio and video are out of sync (IPTV or YouTube).**
Use ExoPlayer: in Settings > TV choose the engine "ExoPlayer" (or "Automatic") and set the audio/video sync, from −1000 to +1000 ms: positive delays the sound, negative brings it forward. For YouTube turn on the beta "YouTube in ExoPlayer": the site stays as it is and only the fullscreen video switches to ExoPlayer. The audio boost from the settings also works there. It is a beta: if a video does not start it falls back to the normal fullscreen.

**Where do I find the latest version?**
On the [releases page](https://github.com/fcaronte/CarWeb/releases/latest). The app also checks for updates by itself.

---

## Domande frequenti

**Perché Netflix (o altri video protetti) resta nero?**
I video protetti (Netflix e simili, Widevine L1) non si possono disegnare su uno schermo virtuale: Android non lo permette. È un limite di Android, non qualcosa che CarWeb possa attivare. Lo stesso vale per alcune app di banche e Poste, che nascondono le finestre: si vedono solo se il telefono lo permette, altrimenti restano nere, e CarWeb avvisa quando un'app resta nera.

**Serve Shizuku?**
Per il browser no. [Shizuku](https://shizuku.rikka.app) serve a usare le app del telefono sullo schermo dell'auto nel modo migliore (tocco, barra laterale, tastiera). Senza, «Altre App» usa il mirroring di Android: vedi «Mirroring (senza Shizuku)» nel [README](README.md).

**Cosa non si può fare senza Shizuku in modalità diretta?**
La modalità diretta funziona anche senza Shizuku, ma con dei limiti che vengono da Android, non da CarWeb:
* **Alcune app non si sentono in auto.** Senza Shizuku il suono si prende con la condivisione dello schermo, e Android lascia a ogni app la scelta di rifiutarla: Spotify e altre app di musica lo fanno, quindi in auto restano mute (CarWeb mostra un avviso quando se ne accorge). Con Shizuku si sentono.
* **La voce delle app di navigazione** (Waze, Maps) non si può portare in auto: resta sul telefono.
* **Alcune app restano nere** (contenuti protetti, banche): vedi la risposta sopra; è un limite di Android che Shizuku non toglie.
* **Spotify sul web funziona**: aprilo nel browser di CarWeb (open.spotify.com) e si sente in auto anche senza Shizuku.
* Titolo e copertina di quello che suona arrivano comunque al display dell'auto.
Se Shizuku si chiude quando colleghi il cavo USB, riavvialo: in Impostazioni > Modalità diretta c'è il tasto «Apri Shizuku», e l'audio torna da solo quando è in esecuzione.

**Come si usa la modalità diretta? Da dove comincio?**
Comincia dal **cavo USB**: è il modo più semplice per provarla, e il collegamento senza fili (associazione Bluetooth, poi Wi-Fi) è più facile da impostare quando il cavo funziona già.
1. In CarWeb apri Impostazioni > Modalità diretta e accendi «Modalità diretta» (di serie è spenta).
2. Certificato: le auto di serie vogliono quello di Android Auto. In «Certificato del telefono» tocca «Scarica» (o «Importa file» se ne hai uno). Senza, CarWeb usa uno suo, buono solo per le autoradio di prova.
3. Consigliato: tieni acceso [Shizuku](https://shizuku.rikka.app), così l'audio arriva da solo all'auto. Senza, l'audio passa dalla condivisione dello schermo di Android e chiede una conferma sul telefono.
4. Collega il telefono all'auto con il cavo. La prima volta Android chiede quale app usare per l'accessorio USB: scegli CarWeb e «Sempre». Nel frattempo Android Auto sarà probabilmente già partito: stacca e riattacca il cavo e parte la modalità diretta. Dalle volte dopo CarWeb è scelta da sola.
5. Se continua ad aprirsi Android Auto, vedi la domanda qui sotto.
La modalità diretta è ancora nuova e non provata nella maggior parte delle auto: se qualcosa non va, manda il registro dalle Impostazioni.

**Con il cavo USB parte Android Auto invece della modalità diretta di CarWeb (o non parte niente).**
Android Auto e CarWeb vogliono lo stesso collegamento USB, e vince chi lo apre per primo. Se vince Android Auto nativo, scollega e ricollega il cavo. Per far prendere il collegamento a CarWeb: accendi Impostazioni > Modalità diretta > «Libera il collegamento da Android Auto» (serve Shizuku). Se Android Auto tiene il collegamento, CarWeb lo chiude e simula lo stacca e attacca del cavo: lo schermo dell'auto si spegne per qualche secondo e poi parte la modalità diretta (con alcune autoradio devi ricollegare il cavo a mano). Dopo, Android Auto resta fermo finché non lo apri tu: apri una volta l'app Android Auto per riaverlo.

**L'installazione è «bloccata» quando apro l'APK da Chrome.**
Non aprire l'APK dal browser. Apri [KingInstaller](https://github.com/fcaronte/KingInstaller/releases), seleziona l'APK da dentro e installa da lì (salvo che tu usi solo la modalità diretta, che non usa né KingInstaller né lo «sblocco» di Android Auto).

**Come installo o aggiorno CarWeb?**
Passa sempre da [KingInstaller](https://github.com/fcaronte/KingInstaller/releases), mai aprendo l'APK dal browser o dal gestore file: apri KingInstaller, seleziona l'APK da dentro e installa da lì. Usa **il metodo che ha funzionato la prima volta sul tuo telefono** e continua a usarlo a ogni aggiornamento.
* **Aggiornamenti:** CarWeb apre da sola l'aggiornamento dentro KingInstaller. Installalo lì con lo stesso metodo di prima.
* **Quale metodo:** prova prima quello **senza Shizuku** (di KingInstaller). Se KingInstaller dice che l'app probabilmente non funzionerà in auto, reinstalla con **KingInstaller + Shizuku**. Samsung e Pixel funzionano direttamente senza Shizuku; gli altri telefoni di solito ne hanno bisogno (Xiaomi / POCO / Redmi: prova entrambi i modi).
* **Se l'installazione è bloccata** (per esempio quando l'APK è aperto da Chrome): vedi la domanda dopo e i passaggi qui sotto.

**Cosa devo attivare in Android per installare (Opzioni sviluppatore e permesso di installare)?**
I nomi cambiano con la marca e la versione di Android, ma di solito:
1. **Opzioni sviluppatore:** Impostazioni > Info sul telefono, poi tocca sette volte **Numero build** (su Samsung: Informazioni sul software > Numero build; su Xiaomi / POCO / Redmi: tocca sette volte **Versione del sistema operativo** o **Versione MIUI**). Poi apri Impostazioni > Sistema > **Opzioni sviluppatore** (su alcuni telefoni sta in «Impostazioni aggiuntive»). KingInstaller con Shizuku e Shizuku stesso richiedono il «Debug USB» (o il «Debug wireless») acceso qui.
2. **Consentire l'installazione dell'APK:** la prima volta Android chiede di consentire a KingInstaller di installare app: tocca Impostazioni nel messaggio e attiva **Consenti da questa fonte** (oppure Impostazioni > App > Accesso speciale alle app > **Installa app sconosciute** > KingInstaller). Sulle versioni di Android molto vecchie è Impostazioni > Sicurezza > **Origini sconosciute**.

**L'auto non mostra CarWeb (o qualunque app che non viene dal Play Store).**
Android Auto nasconde le app non installate dal Play Store finché non attivi le **«Origini sconosciute»** nelle sue impostazioni sviluppatore (è una cosa diversa dall'opzione di Android qui sopra, e serve in ogni caso):
1. Apri le impostazioni di **Android Auto** sul telefono (Impostazioni > Dispositivi connessi > Preferenze di connessione > Android Auto, oppure cerca «Android Auto» nelle Impostazioni).
2. Scorri in fondo e tocca **Versione** (o «Informazioni su versione e autorizzazioni») circa **dieci volte**, finché un messaggio dice che ora sei uno sviluppatore. Conferma con OK se richiesto.
3. Tocca i tre puntini in alto a destra e scegli **Impostazioni sviluppatore**.
4. Attiva **Origini sconosciute**.
5. Scollega e ricollega il telefono all'auto (o riavvia Android Auto): CarWeb e CarWebWide compaiono nell'elenco delle app dell'auto. Se mancano ancora, controlla che non siano nascoste in «Personalizza il launcher» di Android Auto.

**Shizuku sul mio telefono sembra non funzionare.**
Controlla prima che Shizuku sia avviato (lo stato è in alto nella pagina «Altre App»; dopo un riavvio va avviato di nuovo). Se non va ancora, alcuni telefoni hanno bisogno di altre opzioni nelle Opzioni sviluppatore. I nomi cambiano con la marca e la versione di Android, ma di solito:
* **Xiaomi / POCO / Redmi:** attiva «Debug USB (Impostazioni di sicurezza)» (può servire l'accesso a un account Xiaomi) e, se c'è, «Installa via USB».
* **Realme / Oppo / OnePlus:** attiva «Disattiva il monitoraggio dei permessi» (e tieni acceso il «Debug USB»).
* **Altri:** controlla che il «Debug USB» (o il «Debug wireless», che richiede il Wi-Fi) sia acceso.

Se Shizuku non parte ancora, la sua guida per la tua marca è su [shizuku.rikka.app](https://shizuku.rikka.app).

**Android non mi lascia attivare Accessibilità o Accesso alle notifiche per CarWeb («impostazioni con restrizioni»).**
Sono entrambe facoltative: l'accessibilità serve solo al mirroring senza Shizuku, l'accesso alle notifiche solo ai messaggi. Android le blocca per le app installate fuori dal Play Store, finché non le consenti una volta:
1. Apri Impostazioni > App > CarWeb (oppure tieni premuta l'icona di CarWeb > Info app).
2. Tocca i tre puntini in alto a destra e scegli **«Consenti impostazioni con limitazioni»** (su alcuni telefoni devi prima provare ad attivare l'opzione, così compare il messaggio, e poi tornare qui).
3. Torna in Impostazioni > Accessibilità (o Accesso alle notifiche) e attiva CarWeb («Mirroring di CarWeb» in Accessibilità).

Android spegne da solo l'Accessibilità ogni volta che l'app viene chiusa del tutto o aggiornata: se il tocco nel mirroring smette di rispondere, riaccendila. Ecco i passaggi con le immagini (da un Pixel; su altri telefoni nomi e posizioni possono cambiare), e l'elenco completo è nel [README](README.md#come-attivare-laccessibilità):

<img src="assets/accessibility-setup.gif" alt="I dieci passaggi per attivare il servizio di Accessibilità di CarWeb" width="320">

**Indicazioni di Maps e Waze sul quadro strumenti dell'auto o nella scheda della svolta (modalità diretta).**
Arrivano dalla notifica di navigazione dell'app, quindi dipendono da come la si avvia. **Maps:** avviala dal telefono come al solito (a CarWeb serve l'Accesso alle notifiche). **Waze:** pubblica quella notifica solo se crede di essere in Android Auto, quindi aprilo **dentro Android Auto in CarWeb** (la finestra «Android Auto»); avviato solo dal telefono non manda niente. Dall'icona di Waze CarWeb legge la direzione della svolta e il numero dell'uscita delle rotonde. Cosa mostra il quadro dipende dall'auto: per esempio una Ford SYNC 3.2 mostra frecce e metri, e una rotonda come destra, dritto o sinistra secondo l'uscita; alcune auto non mostrano niente.

**Quando apro CarWebWide, la voce di Google Maps si interrompe.**
È Android Auto, non CarWeb: CarWebWide è un'app di *navigazione* (è così che ottiene tutta l'area della mappa su cui disegnare), e Android Auto ammette un solo navigatore alla volta, quindi aprirla prende il posto di quello aperto. Maps, quando gira dentro Android Auto, smette subito di parlare; Waze continua. Succede lo stesso con qualunque altra app di navigazione a schermo intero, mentre le app che non sono di navigazione non lo interrompono. CarWeb in quel momento non chiede il focus audio né avvia nessuna navigazione, e non può cambiare la cosa. Se ti serve la voce di Maps, mentre guidi con Maps usa CarWeb (il browser) al posto di CarWebWide, oppure avvia Waze.

**CarWeb e CarWebWide si aprono insieme (per esempio quando avvio Waze).**
Dipende dall'opzione **«Il tocco sul player apre CarWeb»**: quando la Wide parte in un modo che l'app scambia per il comando vocale «apri CarWeb», porta davanti anche la Main. Se ti dà fastidio, spegni quell'opzione nelle Impostazioni (perdi «apri CarWeb» dalla scheda del player), oppure apri CarWebWide a mano dal menu delle app di Android Auto.

**Posso usarlo mentre guido?**
No. CarWeb funziona solo con l'auto ferma: in movimento la pagina è coperta da un messaggio. Le opzioni «Modalità passeggero» e «Tastiera passeggero» sono pensate solo per i passeggeri, mai per chi guida.

**Il tasto di Android Auto in alto a destra non sparisce mai.**
Non è un errore di CarWeb. Con DPI bassi Android Auto vede uno schermo molto grande e smette di nasconderlo; alzando i DPI torna a sparire. L'app non può nasconderlo.

**Dopo aver installato un APK nuovo in auto il player (o il meteo) non compare.**
Dopo un'installazione Android Auto può non chiedere più il player. Ora CarWeb si riavvia da sola dopo circa 25 secondi per farlo tornare; se non succede, tocca «Esci» e riapri CarWeb.

**Un'app del telefono suona sopra Spotify o la radio dell'auto.**
CarWeb prende il focus audio al posto di un'app che non lo chiede, così l'altro audio si ferma. Il contrario non si può: se poi avvii Spotify, l'app continua a suonare, perché Android non permette a un'app di zittire o mettere in pausa un'altra. Mettila in pausa dall'app stessa o chiudi la sua scheda. Nel mirroring c'è il tasto «Ferma l'altro audio» nella barra laterale.

**Posso comandare CarWeb a voce con Gemini o con l'assistente?**
Non del tutto: Gemini non manda a CarWeb le ricerche vocali. CarWeb ha i suoi comandi vocali (tasto del microfono) e capisce «apri CarWeb». Vedi «Comandi vocali» nel [README](README.md).

**Perché nella CarWebWide non posso trascinare, ingrandire con due dita o usare la tastiera fissa?**
Sono limiti che Google impone alle app di Android Auto: l'host non dà la posizione del dito nei trascinamenti e ammette solo la sua tastiera a schermo intero (CarWeb offre in alternativa la tastiera passeggero, facoltativa).

**Il mio telefono non è un Samsung né un Pixel. Funzionerà?**
Non tutti i telefoni permettono tutto: lo stato di Shizuku e del telefono è in alto nella pagina «Altre App». Xiaomi / POCO / Redmi funzionano; se lì KingInstaller richieda Shizuku non è certo, quindi prova in entrambi i modi.

**Audio e video non sono sincronizzati (IPTV o YouTube).**
Usa ExoPlayer: in Impostazioni > TV scegli il motore «ExoPlayer» (o «Automatico») e regola il sync audio/video da −1000 a +1000 ms: positivo ritarda l'audio, negativo lo anticipa. Per YouTube attiva la beta «YouTube in ExoPlayer»: il sito resta com'è e solo il video a schermo intero passa a ExoPlayer. Il potenziamento audio delle impostazioni funziona anche lì. È una beta: se un video non parte si torna allo schermo intero normale.

**La mia auto disegna una barra sopra il fondo di CarWeb (tastiera, tasto rotondo o video finiscono sotto).**
Alcune auto (per esempio certi schermi verticali Renault) disegnano una barra propria senza dirlo all'app. Accendi «Margine in basso» nelle Impostazioni e alza il valore finché tutto resta sopra la barra: 85-90 dp è un buon punto di partenza, a passi di 5.

**Dove trovo l'ultima versione?**
Nella [pagina delle release](https://github.com/fcaronte/CarWeb/releases/latest). L'app controlla gli aggiornamenti anche da sola.
