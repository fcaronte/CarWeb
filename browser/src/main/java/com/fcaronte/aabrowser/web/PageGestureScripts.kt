package com.fcaronte.aabrowser.web


/** Page-level gestures and helpers: long press on a link, centred QR, the Wide scroll, double-tap disabling. */
object PageGestureScripts {

    fun getLongPressLinkScript(): String {
        return """
        (function() {
            if (window.aabLongPressInitialized) return;
            window.aabLongPressInitialized = true;

            let pressTimer = null;
            let activePointerId = null;
            let startX = 0;
            let startY = 0;
            let targetUrl = null;
            let suppressNextClickUrl = null;
            let suppressClickUntil = 0;
            let lastOpenedUrl = null;
            let lastOpenedAt = 0;

            function getLinkUrl(event) {
                const path = typeof event.composedPath === 'function' ? event.composedPath() : [event.target];
                for (const node of path) {
                    if (!(node instanceof Element)) continue;
                    const link = node.closest('a[href], [data-href], [data-url]');
                    if (!link) continue;
                    const rawUrl = link.href || link.getAttribute('data-href') || link.getAttribute('data-url');
                    if (!rawUrl) continue;
                    try {
                        const url = new URL(rawUrl, document.baseURI);
                        if (url.protocol === 'http:' || url.protocol === 'https:') return url.href;
                    } catch (_) {}
                }
                return null;
            }

            function clearPress() {
                if (pressTimer !== null) clearTimeout(pressTimer);
                pressTimer = null;
                activePointerId = null;
                targetUrl = null;
            }

            function openLinkInNewTab(url) {
                if (url === lastOpenedUrl && Date.now() - lastOpenedAt < 1000) return;
                if (window.AndroidBridge && window.AndroidBridge.openLinkInNewTab) {
                    AndroidBridge.openLinkInNewTab(url);
                    lastOpenedUrl = url;
                    lastOpenedAt = Date.now();
                    suppressNextClickUrl = url;
                    suppressClickUntil = lastOpenedAt + 1000;
                }
            }

            window.addEventListener('pointerdown', function(event) {
                if (!event.isPrimary || (event.pointerType === 'mouse' && event.button !== 0)) return;
                clearPress();
                const url = getLinkUrl(event);
                if (!url) return;
                activePointerId = event.pointerId;
                startX = event.clientX;
                startY = event.clientY;
                targetUrl = url;
                pressTimer = setTimeout(function() {
                    const urlToOpen = targetUrl;
                    clearPress();
                    if (urlToOpen) openLinkInNewTab(urlToOpen);
                }, 600);
            }, true);

            window.addEventListener('pointermove', function(event) {
                if (event.pointerId !== activePointerId || pressTimer === null) return;
                if (Math.hypot(event.clientX - startX, event.clientY - startY) > 18) clearPress();
            }, true);

            window.addEventListener('pointerup', function(event) {
                if (event.pointerId === activePointerId) clearPress();
            }, true);
            window.addEventListener('pointercancel', function(event) {
                if (event.pointerId === activePointerId) clearPress();
            }, true);

            window.addEventListener('click', function(event) {
                const clickedUrl = getLinkUrl(event);
                if (!suppressNextClickUrl) return;
                if (Date.now() > suppressClickUntil) {
                    suppressNextClickUrl = null;
                    return;
                }
                if (clickedUrl !== suppressNextClickUrl) return;
                suppressNextClickUrl = null;
                event.preventDefault();
                event.stopImmediatePropagation();
            }, true);

            window.addEventListener('contextmenu', function(event) {
                const url = getLinkUrl(event);
                if (!url) return;
                event.preventDefault();
                clearPress();
                openLinkInNewTab(url);
            }, true);
        })();
        """.trimIndent()
    }

    fun getCenterQrScript(): String {
        return """
        (function() {
            if (window.aabCentered) return;
            window.aabCentered = true;
            setTimeout(() => {
                const maxScrollX = document.documentElement.scrollWidth - window.innerWidth;
                if (maxScrollX > 0) {
                    window.scrollTo(maxScrollX / 2, 0);
                }
            }, 1200);
        })();
        """.trimIndent()
    }

    // --- INTERNAL JAVASCRIPT BLOCKS ---

    /**
     * Scorrimento della Wide (una volta per fotogramma, distanze sommate; [smooth] per il fling). Android Auto non dice
     * dove sta il dito: scorrono la pagina e le colonne scorrevoli insieme. Sulla pagina di un video di YouTube invece
     * prima le colonne (correlati, playlist, pannelli) e la pagina resta ferma, così il video resta in alto: la pagina
     * scorre solo se nessuna colonna può farlo (la Wide lì non fa lo scorrimento nativo). Le colonne si cercano al
     * massimo ogni 1,5 s, perché cercarle legge lo stile di ogni elemento.
     */
    fun getWideScrollScript(dx: Int, dy: Int, smooth: Boolean = false): String = """
        (function(dx, dy, smooth) {
            const host = location.host;
            const pinPage = (host === 'youtube.com' || host.endsWith('.youtube.com')) && location.pathname === '/watch';
            const by = (target, x, y) => smooth ? target.scrollBy({ left: x, top: y, behavior: 'smooth' }) : target.scrollBy(x, y);
            // Una pagina può chiedere che si sposti solo un suo elemento (video ingrandito di CarWeb Media)
            const only = window.__aabScrollOnly;
            if (only && only.isConnected) {
                by(only, dx, dy);
                return;
            }
            if (!pinPage) by(window, dx, dy);
            const now = Date.now();
            if (!window.__aabScrollables || now - (window.__aabScrollablesAt || 0) > 1500) {
                const found = new Set();
                const canScroll = el => el.scrollHeight > el.clientHeight || el.scrollWidth > el.clientWidth;
                const selectors = [
                    '#secondary', '#related', '.watch-sidebar', 'ytd-watch-flexy',
                    '#panels', 'ytd-engagement-panel-section-list-renderer',
                    '#contents', 'ytd-rich-grid-renderer', '[role="main"]',
                    'div[id*="secondary"]', 'div[id*="related"]', 'div[class*="sidebar"]'
                ];
                selectors.forEach(sel => document.querySelectorAll(sel).forEach(el => {
                    if (canScroll(el)) found.add(el);
                }));
                const all = document.querySelectorAll('*');
                for (let i = 0; i < all.length; i++) {
                    const el = all[i];
                    if (found.has(el) || !canScroll(el)) continue;
                    const style = getComputedStyle(el);
                    const o = style.getPropertyValue('overflow');
                    const oy = style.getPropertyValue('overflow-y');
                    const ox = style.getPropertyValue('overflow-x');
                    if (oy === 'auto' || oy === 'scroll' || ox === 'auto' || ox === 'scroll' || o === 'auto' || o === 'scroll') {
                        found.add(el);
                    }
                }
                window.__aabScrollables = Array.from(found);
                window.__aabScrollablesAt = now;
            }
            let moved = false;
            window.__aabScrollables.forEach(el => {
                if (!el.isConnected) return;
                const canY = dy > 0 ? el.scrollTop + el.clientHeight < el.scrollHeight - 1 : dy < 0 && el.scrollTop > 0;
                const canX = dx > 0 ? el.scrollLeft + el.clientWidth < el.scrollWidth - 1 : dx < 0 && el.scrollLeft > 0;
                if (!canY && !canX) return;
                moved = true;
                by(el, canX ? dx : 0, canY ? dy : 0);
            });
            if (pinPage) {
                if (!moved) {
                    by(window, dx, dy);
                } else if (window.scrollY > 0 && window.scrollY < 200) {
                    // Poco sotto l'inizio (es. uno scorrimento di prima): il video torna tutto in vista
                    window.scrollTo(0, 0);
                }
            }
        })($dx, $dy, $smooth);
    """.trimIndent()

    fun getDisableDoubleTapScript(): String {
        return """
        (function() {
            var style = document.createElement('style');
            style.type = 'text/css';
            // textContent e non innerHTML: su YouTube (Trusted Types) innerHTML viene bloccato
            style.textContent = '* { touch-action: manipulation; }';
            if (document.head) {
                document.head.appendChild(style);
            } else {
                document.documentElement.appendChild(style);
            }
            document.addEventListener('dblclick', function(e) {
                e.preventDefault();
            }, { passive: false });
        })();
        """.trimIndent()
    }
}
