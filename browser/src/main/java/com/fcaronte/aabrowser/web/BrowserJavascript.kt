package com.fcaronte.aabrowser.web


/**
 * Central repository for all JavaScript snippets injected into the WebView.
 */
object BrowserJavascript {

    fun getViewportScript(scale: Float, isDesktop: Boolean): String {
        return if (isDesktop) {
            """
            (function() {
                var meta = document.querySelector('meta[name="viewport"]');
                if (!meta) { meta = document.createElement('meta'); meta.name = "viewport"; document.head.appendChild(meta); }
                meta.content = "width=device-width, initial-scale=$scale, user-scalable=yes";
                document.body.style.width = '100%';
                document.body.style.boxSizing = 'border-box';
            })();
            """.trimIndent()
        } else {
            """
            (function() {
                var meta = document.querySelector('meta[name="viewport"]');
                if (!meta) { meta = document.createElement('meta'); meta.name = "viewport"; document.head.appendChild(meta); }
                meta.content = "initial-scale=$scale, user-scalable=yes";
            })();
            """.trimIndent()
        }
    }

    fun getLifecycleAndMetadataScript(): String {
        return """
        (function() {
            ${PageHooksScripts.VISIBILITY_MOCK_JS}
            ${PageHooksScripts.DRM_L3_ENFORCER_JS}
            ${PageGestureScripts.getLongPressLinkScript()}
            ${PageHooksScripts.MEDIA_SESSION_TRACKS_JS}

            const host = window.location.hostname.toLowerCase();
            const isSpotify = host.includes('spotify.com');
            const needsMock = host.includes('youtube.com') || host.includes('youtubekids.com') || isSpotify || host.includes('twitch.tv') || host.includes('zappr.stream') || host.includes('zapps.stream');
            const needsAntiPause = host.includes('youtube.com') || host.includes('youtubekids.com') || isSpotify || host.includes('twitch.tv') || host.includes('zappr.stream') || host.includes('zapps.stream');

            if (needsMock) {
                mockVisibility();
                ${PageHooksScripts.VISIBILITY_BLOCK_JS}
            }
            if (needsAntiPause) {
                ${PageHooksScripts.MEDIA_PAUSE_BLOCK_JS}
            }

            ${PageHooksScripts.METADATA_SYNC_CORE_JS}
            
            // Mutually exclusive site-specific metadata extraction
            if (host.includes('youtube.com') || host.includes('youtubekids.com')) {
                ${YouTubeManager.getMetadataScript()}
            } else if (host.includes('spotify.com')) {
                ${PageHooksScripts.SPOTIFY_METADATA_JS}
            } else if (host.includes('zappr.stream') || host.includes('zapps.stream')) {
                ${ZapprManager.getMetadataScript()}
            }

            ${PageHooksScripts.METADATA_SYNC_FINISH_JS}

            ${PageHooksScripts.MEDIA_LISTENERS_JS}
            ${PageHooksScripts.INPUT_LISTENERS_JS}
            ${PageHooksScripts.SELECT_POLYFILL_JS}

            setInterval(() => {
                if (window.isMediaPlaying) {
                    syncMetadata();
                }
            }, 1500);

            document.addEventListener('touchstart', function(e) {
                if (e.touches && e.touches[0]) {
                    window.__lastScrollElement = document.elementFromPoint(e.touches[0].clientX, e.touches[0].clientY);
                }
            }, { passive: true });
            document.addEventListener('mousedown', function(e) {
                window.__lastScrollElement = document.elementFromPoint(e.clientX, e.clientY);
            }, { passive: true });
        })();
        """.trimIndent()
    }
}
