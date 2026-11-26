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

/**
 * Lo schermo dell'auto: un display virtuale che disegna sulla superficie del codificatore, e sopra una `Presentation` con
 * quello che si vede (come fa la Wide, ma qui l'immagine va all'autoradio come video). Tutto dal thread principale.
 *
 * Nella prima tappa (M1) il contenuto è una pagina di prova con bersagli da toccare; la Main intera arriva con M2.
 */
internal class DirectProjection(private val context: Context) {
    private var display: VirtualDisplay? = null
    private var presentation: Presentation? = null
    private var webView: WebView? = null

    val isShown: Boolean get() = presentation != null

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
                window?.setType(WindowManager.LayoutParams.TYPE_PRIVATE_PRESENTATION)
                val page = WebView(context).also { webView = it }
                page.settings.javaScriptEnabled = true
                page.loadDataWithBaseURL(null, TEST_PAGE, "text/html", "utf-8", null)
                setContentView(FrameLayout(context).apply { addView(page, FrameLayout.LayoutParams(-1, -1)) })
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

    fun release() {
        try {
            presentation?.dismiss()
        } catch (_: Exception) {
        }
        presentation = null
        webView?.destroy()
        webView = null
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
body{margin:0;background:#101418;color:#e8eaed;font:20px sans-serif;user-select:none}
#top{padding:12px 16px;background:#1d2733}
#grid{display:grid;grid-template-columns:repeat(4,1fr);gap:10px;padding:12px}
.t{height:72px;border-radius:14px;background:#26364a;display:flex;align-items:center;justify-content:center;font-weight:700}
.t.on{background:#2e7d32}
#dot{position:fixed;width:34px;height:34px;margin:-17px 0 0 -17px;border-radius:50%;background:#ffb300;pointer-events:none;opacity:.0}
</style>
<div id="top">CarWeb · modalità diretta · prova: <span id="n">0</span> tocchi, <span id="f">0</span> dita</div>
<div id="grid"></div><div id="dot"></div>
<script>
var n=0,g=document.getElementById('grid');
for(var i=1;i<=16;i++){var d=document.createElement('div');d.className='t';d.textContent=i;
 d.addEventListener('click',function(){this.classList.toggle('on')});g.appendChild(d)}
function m(e){var t=e.touches||[];document.getElementById('f').textContent=t.length;
 var p=t[0]||e.changedTouches[0];var o=document.getElementById('dot');
 if(p){o.style.left=p.clientX+'px';o.style.top=p.clientY+'px';o.style.opacity=t.length?1:0}}
['touchstart','touchmove','touchend','touchcancel'].forEach(function(k){
 document.addEventListener(k,function(e){if(k=='touchstart'&&e.touches.length==1){n++;document.getElementById('n').textContent=n}m(e)},{passive:true})});
</script>"""
    }
}
