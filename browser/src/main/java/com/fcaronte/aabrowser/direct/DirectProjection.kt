package com.fcaronte.aabrowser.direct

import android.app.Presentation
import android.content.Context
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.os.Bundle
import android.util.Log
import android.view.MotionEvent
import android.view.Surface
import android.view.View
import android.view.WindowManager
import android.webkit.WebView
import android.widget.FrameLayout
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ComposeView
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.fcaronte.aabrowser.settings.AppSettings
import com.fcaronte.aabrowser.ui.MainScreen

/**
 * Lo schermo dell'auto: un display virtuale che disegna sulla superficie del codificatore, e sopra una `Presentation` con
 * quello che si vede (come fa la Wide, ma qui l'immagine va all'autoradio come video). Tutto dal thread principale.
 *
 * Il contenuto è la Main di CarWeb (schede, dock, schermo diviso: M2), o con l'opzione «pagina di prova» una pagina con bersagli
 * da toccare, per separare i problemi del collegamento da quelli della Main.
 */
internal class DirectProjection(
    private val context: Context,
    // La finestra nascosta della ripresa automatica: la Main carica solo la scheda da riprendere
    private val resumeOnly: Boolean = false,
) {
    private var display: VirtualDisplay? = null
    private var presentation: Presentation? = null
    private var webView: WebView? = null
    private var owner: DirectOwner? = null
    private var frames: DirectFrames? = null

    val isShown: Boolean get() = presentation != null

    /** La radice della finestra sul display dell'auto, per il puntatore di [com.fcaronte.aabrowser.ui.KnobPointer]. */
    val window: View? get() = presentation?.window?.decorView

    /** Le fasce coperte dall'autoradio: sinistra, sopra, destra, sotto. */
    val covered: List<Int> get() = insets.toList()

    /** Il contenitore della Main: il suo margine tiene l'app fuori da quello che l'autoradio copre con i suoi tasti. */
    private var root: FrameLayout? = null
    private var insets = intArrayOf(0, 0, 0, 0) // sinistra, sopra, destra, sotto, in pixel del video

    /** Le fasce dello schermo coperte dall'autoradio (barre dei suoi tasti): la Main si impagina dentro il resto. */
    fun setInsets(left: Int, top: Int, right: Int, bottom: Int) {
        insets = intArrayOf(left, top, right, bottom)
        root?.post { root?.setPadding(left, top, right, bottom) }
    }

    /** Cambia la densità del display virtuale senza ricrearlo: la Main si impagina da capo, il flusso video resta com'è. */
    fun setDensity(width: Int, height: Int, dpi: Int) {
        runCatching { display?.resize(width, height, dpi) }
            .onFailure { Log.w(TAG, "resize failed: ${it.javaClass.simpleName}") }
    }

    fun show(surface: Surface, width: Int, height: Int, dpi: Int) {
        release()
        val manager = context.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
        val virtual = manager.createVirtualDisplay(
            "CarWebDirect", width, height, dpi, surface,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_PRESENTATION or DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY
        ) ?: run {
            Log.w(TAG, "createVirtualDisplay returned null")
            return
        }
        display = virtual
        val target = virtual.display ?: return
        presentation = object : Presentation(context, target) {
            override fun onCreate(savedInstanceState: Bundle?) {
                super.onCreate(savedInstanceState)
                DirectMic.uiContext = this.context
                window?.setType(WindowManager.LayoutParams.TYPE_PRIVATE_PRESENTATION)
                if (AppSettings.directTestPage.value) {
                    val page = WebView(context).also { webView = it }
                    page.settings.javaScriptEnabled = true
                    page.loadDataWithBaseURL(null, TEST_PAGE, "text/html", "utf-8", null)
                    // Le fasce coperte dall'autoradio valgono anche qui: senza, i bersagli di sopra finivano nascosti sotto i
                    // suoi tasti (segnalato dall'utente il 29/11/2026: «si vedeva dal 5 in poi», cioè la prima riga mancava)
                    val container = FrameLayout(context).also { root = it }
                    container.setPadding(insets[0], insets[1], insets[2], insets[3])
                    container.addView(page, FrameLayout.LayoutParams(-1, -1))
                    setContentView(container)
                } else {
                    // La Main così com'è, come in MainCarActivity ma con il nostro ciclo di vita invece di quello di Android Auto
                    val host = DirectOwner().also { owner = it }
                    window?.decorView?.let {
                        it.setViewTreeLifecycleOwner(host)
                        it.setViewTreeViewModelStoreOwner(host)
                        it.setViewTreeSavedStateRegistryOwner(host)
                    }
                    val compose = ComposeView(context).apply {
                        setViewTreeLifecycleOwner(host)
                        setViewTreeViewModelStoreOwner(host)
                        setViewTreeSavedStateRegistryOwner(host)
                        // Si aggiorna anche a telefono spento (vedi DirectFrames)
                        DirectFrames().also { frames = it }.attach(this)
                        // Senza la tastiera di Android Auto: il gestore vuoto fa usare la tastiera dell'app (passeggero)
                        setContent {
                            // «Android Auto a schermo intero»: al posto della Main, finché non si esce
                            var closed by remember { mutableStateOf(false) }
                            // Il mouse del telefono su questo schermo ha il suo puntatore: la CarWeb di dentro Android Auto non lo ridisegna
                            androidx.compose.runtime.CompositionLocalProvider(
                                com.fcaronte.aabrowser.ui.LocalBtCursor provides com.fcaronte.aabrowser.ui.BtCursor.direct
                            ) {
                                val kiosk = !resumeOnly && !closed && com.fcaronte.aabrowser.ui.HeadUnitState.directKioskWanted()
                                androidx.compose.runtime.LaunchedEffect(kiosk) {
                                    com.fcaronte.aabrowser.utils.DiagnosticLog.i(TAG, "car screen: " + if (kiosk) "Android Auto full screen" else
                                        "CarWeb (Android Auto inside: ${AppSettings.headUnitEnabled.value}, at start: ${AppSettings.headUnitAutostart.value})")
                                }
                                if (kiosk) {
                                    com.fcaronte.aabrowser.ui.HeadUnitKiosk(onClose = { closed = true })
                                } else {
                                    MainScreen(
                                        carInputManager = com.fcaronte.aabrowser.CarInputManager(null),
                                        isAutomotive = true,
                                        resumeOnly = resumeOnly,
                                        openHeadUnitFull = { closed = false }
                                    )
                                }
                            }
                        }
                    }
                    val container = FrameLayout(context).also { root = it }
                    container.setPadding(insets[0], insets[1], insets[2], insets[3])
                    container.addView(compose, FrameLayout.LayoutParams(-1, -1))
                    setContentView(container)
                    host.start()
                }
            }
        }.also { it.show() }
        Log.i(TAG, "display ${target.displayId} ${width}x$height@$dpi shown")
    }

    /** Un tocco dell'autoradio, già rifatto per questo display (vedi [DirectTouch]). */
    fun dispatch(event: MotionEvent) {
        val root: View? = presentation?.window?.decorView
        try {
            root?.dispatchTouchEvent(event)
        } finally {
            event.recycle()
        }
    }

    /** Un tasto dell'autoradio per la Main (Indietro, frecce, Invio). */
    fun dispatchKey(event: android.view.KeyEvent) {
        presentation?.window?.decorView?.dispatchKeyEvent(event)
    }

    fun release() {
        try {
            presentation?.dismiss()
        } catch (_: Exception) {
        }
        presentation = null
        DirectMic.uiContext = null
        root = null
        webView?.destroy()
        webView = null
        owner?.destroy()
        owner = null
        frames?.release()
        frames = null
        display?.release()
        display = null
    }

    companion object {
        private const val TAG = "DirectProjection"

        // Una griglia di bersagli e un contatore dei tocchi: serve a vedere sull'autoradio che l'immagine arriva e che i tocchi
        // finiscono dove si toccano (anche con più dita)
        private const val TEST_PAGE = """
<!doctype html><meta name="viewport" content="width=device-width,initial-scale=1">
<style>
html,body{height:100%}
body{margin:0;background:#101418;color:#e8eaed;font:20px sans-serif;user-select:none}
#top{padding:12px 16px;background:#1d2733}
#xy{opacity:.8;font-size:15px}
#grid{display:grid;grid-template-columns:repeat(4,1fr);gap:10px;padding:12px}
.t{height:72px;border-radius:14px;background:#26364a;display:flex;align-items:center;justify-content:center;font-weight:700}
.t.on{background:#2e7d32}
.corner{position:fixed;width:64px;height:64px;border-radius:14px;background:#4a2f1d;display:flex;align-items:center;justify-content:center;font-weight:700;font-size:28px}
.corner.on{background:#2e7d32}
#c-tl{top:8px;left:8px}#c-tr{top:8px;right:8px}#c-bl{bottom:8px;left:8px}#c-br{bottom:8px;right:8px}
#dot{position:fixed;width:34px;height:34px;margin:-17px 0 0 -17px;border-radius:50%;background:#ffb300;pointer-events:none;opacity:.0}
</style>
<div id="top">CarWeb · modalità diretta · prova: <span id="n">0</span> tocchi, <span id="f">0</span> dita
<div id="xy">ultimo tocco: <span id="xy2">—</span> · i quattro bersagli agli angoli sono i quattro angoli di quest'area (quella che l'autoradio lascia libera, già senza le sue fasce)</div></div>
<div id="grid"></div>
<div class="corner" id="c-tl">↖</div><div class="corner" id="c-tr">↗</div>
<div class="corner" id="c-bl">↙</div><div class="corner" id="c-br">↘</div>
<div id="dot"></div>
<script>
var n=0,g=document.getElementById('grid');
for(var i=1;i<=16;i++){var d=document.createElement('div');d.className='t';d.textContent=i;
 d.addEventListener('click',function(){this.classList.toggle('on')});g.appendChild(d)}
['c-tl','c-tr','c-bl','c-br'].forEach(function(id){
 document.getElementById(id).addEventListener('click',function(){this.classList.toggle('on')})});
function m(e){var t=e.touches||[];document.getElementById('f').textContent=t.length;
 var p=t[0]||e.changedTouches[0];var o=document.getElementById('dot');
 if(p){o.style.left=p.clientX+'px';o.style.top=p.clientY+'px';o.style.opacity=t.length?1:0;
  document.getElementById('xy2').textContent=Math.round(p.clientX)+','+Math.round(p.clientY)}}
['touchstart','touchmove','touchend','touchcancel'].forEach(function(k){
 document.addEventListener(k,function(e){if(k=='touchstart'&&e.touches.length==1){n++;document.getElementById('n').textContent=n}m(e)},{passive:true})});
</script>"""
    }
}
