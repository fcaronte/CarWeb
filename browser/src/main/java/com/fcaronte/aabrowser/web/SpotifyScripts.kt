package com.fcaronte.aabrowser.web

import org.json.JSONObject

/** Scripts for Spotify Web in the WebView: search field fill and first-result play, and their state read-back. */
object SpotifyScripts {

    /**
     * Scrive [query] nel campo di ricerca di un sito la cui pagina non lo prende dall'indirizzo (Spotify: /search/<testo> apre la
     * ricerca vuota). Aspetta il campo fino a ~10 s (il sito si disegna dopo il caricamento) e lo riempie come la tastiera: valore
     * dal setter nativo (React non vede un cambio diretto) e gli eventi input e change. Non prende il focus: niente tastiera.
     */
    fun getFillSearchScript(query: String, play: Boolean = false): String = """
        (function(q, play){
          // Lo stato si legge da fuori (window.__aabSpotify, sul registro dell'app): le console.log della pagina non arrivano nel log
          function st(m){ window.__aabSpotify = m; }
          window.__aabSpotifyNoTrack = false; window.__aabSpotifyRows = '';
          function inputs(){
            var list=document.querySelectorAll('input'), out=[];
            for(var i=0;i<list.length && i<4;i++){
              var e=list[i];
              out.push((e.type||'')+'|'+(e.getAttribute('data-testid')||'')+'|'+(e.getAttribute('aria-label')||'').slice(0,20)+'|'+(e.placeholder||'').slice(0,20));
            }
            return 'inputs='+list.length+' ['+out.join('; ')+']';
          }
          st('start '+location.pathname.slice(0,12));
          var tries=0;
          var t=setInterval(function(){
            tries++;
            var el=document.querySelector('input[data-testid="search-input"], input[type="search"], input[role="searchbox"], input[aria-label*="earch"], input[placeholder*="earch"], input[aria-label*="erca"], input[placeholder*="erca"]');
            if(el){
              clearInterval(t);
              st('field found after '+tries+' tries');
              if(el.value!==q){
                var setter=Object.getOwnPropertyDescriptor(HTMLInputElement.prototype,'value').set;
                setter.call(el,q);
                el.dispatchEvent(new Event('input',{bubbles:true}));
                el.dispatchEvent(new Event('change',{bubbles:true}));
              }
              st('field filled');
              // Invio dopo un attimo: nel layout per telefono (nel registro: campo scritto, zero risultati) la ricerca può partire solo così
              setTimeout(function(){
                try {
                  ['keydown','keypress','keyup'].forEach(function(type){
                    el.dispatchEvent(new KeyboardEvent(type,{key:'Enter',code:'Enter',keyCode:13,which:13,bubbles:true,cancelable:true}));
                  });
                  if(el.form && el.form.requestSubmit) el.form.requestSubmit();
                } catch(e) {}
              }, 1200);
              if(play) playTop(q);
            } else if(tries>40){ clearInterval(t); st('field NOT found: '+inputs()); }
            else if(tries%8===0){ st('waiting for the field, try '+tries+': '+inputs()); }
          },250);
          // Il primo risultato parte solo se somiglia abbastanza a quello chiesto (almeno il 60% delle parole): altrimenti
          // restano i risultati da scegliere. Si aspetta che il risultato si stabilizzi (la ricerca cambia mentre si scrive)
          function norm(s){ return (s||'').toLowerCase().normalize('NFD').replace(/[\u0300-\u036f]/g,'').replace(/[^a-z0-9 ]+/g,' '); }
          function playTop(query){
            var words=norm(query).split(' ').filter(function(w){ return w.length>1; });
            var need=Math.max(1, Math.ceil(words.length*0.6));
            var last='', stable=0, n=0;
            var p=setInterval(function(){
              n++;
              // Layout per computer: il riquadro del risultato principale o la prima riga; layout per telefono: la riga del primo link a una canzone
              var card=document.querySelector('[data-testid="top-result-card"]') || document.querySelector('[data-testid="tracklist-row"]');
              if(!card){
                var link=document.querySelector('a[href*="/track/"]');
                if(link) card=link.closest('[role="row"], [role="listitem"], li, [data-testid]') || link.parentElement;
              }
              if(!card && n>=6){
                // Layout per telefono: i risultati non hanno nomi riconoscibili (nel registro: nessun testid, nessun link a canzoni). Si cerca
                // l'elemento sotto il campo di ricerca che contiene le parole chieste, il più piccolo della prima riga
                var inp=document.querySelector('input[data-testid="search-input"], input[type="search"], input[role="searchbox"]');
                var below=inp ? inp.getBoundingClientRect().bottom : 0;
                var found=[];
                var els=document.querySelectorAll('div, li, a, button, [role="button"], [role="row"]');
                for(var k=0;k<els.length;k++){
                  var e=els[k], r=e.getBoundingClientRect();
                  if(r.height<36 || r.height>170 || r.width<120 || r.top<below || r.top>window.innerHeight || (inp && e.contains(inp))) continue;
                  var t=norm(e.innerText); if(!t) continue;
                  var h=words.filter(function(w){ return t.indexOf(w)>=0; }).length;
                  if(h>=need) found.push({e:e, top:r.top, height:r.height});
                }
                if(found.length){
                  // Ogni risultato è una riga (si sale dal testo trovato finché resta una riga, non più alta di 150): il tipo sta in un
                  // altro elemento della riga («Brano • Artista», «Album • Artista»). Un brano al tocco parte; un album apre la sua lista
                  var rows=[];
                  found.forEach(function(f){
                    var row=f.e;
                    while(row.parentElement && row.parentElement.getBoundingClientRect().height<=150 && !(inp && row.parentElement.contains(inp))) row=row.parentElement;
                    for(var q2=0;q2<rows.length;q2++){ if(rows[q2].row===row){ if(f.height<rows[q2].inner.getBoundingClientRect().height) rows[q2].inner=f.e; return; } }
                    rows.push({row:row, inner:f.e, top:row.getBoundingClientRect().top});
                  });
                  rows.sort(function(a,b){ return a.top-b.top; });
                  var trackRe=/(^| )(brano|song|track|cancion|titre|titel|musica|faixa|dal|zeneszam)( |$)/;
                  var otherRe=/(^| )(album|artista|artist|artiste|kunstler|playlist|podcast|episodio|episode|profilo|profile|genere|genre)( |$)/;
                  var typed=rows.map(function(r){
                    var rt=norm(r.row.innerText);
                    r.type = trackRe.test(rt) && !/(^| )album( |$)/.test(rt) ? 'track' : (otherRe.test(rt) ? 'other' : 'unknown');
                    return r;
                  });
                  var pick=null;
                  for(var q3=0;q3<typed.length && !pick;q3++){ if(typed[q3].type==='track') pick=typed[q3]; }
                  if(!pick && typed.every(function(r){ return r.type==='unknown'; })) pick=typed[0];
                  window.__aabSpotifyRows = typed.slice(0,4).map(function(r){ return r.type; }).join(',');
                  if(pick) card=pick.inner;
                  else if(typed.length){ stable=99; card=typed[0].inner; window.__aabSpotifyNoTrack=true; }
                }
              }
              if(card){
                var text=norm(card.innerText);
                stable = (text===last) ? stable+1 : 0;
                last=text;
                if(stable>=2){
                  clearInterval(p);
                  var hits=words.filter(function(w){ return text.indexOf(w)>=0; }).length;
                  var btn=card.querySelector('button[data-testid="play-button"], button[aria-label^="Play"], button[aria-label^="Riproduci"], button[aria-label*="Play "]');
                  var info='result testid='+card.getAttribute('data-testid')+' words='+words.length+' hits='+hits+' need='+need+' button='+(btn?'yes':'no');
                  if(window.__aabSpotifyNoTrack){ st(info+' rows='+window.__aabSpotifyRows+' -> only albums/artists, not clicked'); }
                  else if(hits>=need && window.__aabSpotifyPlayedFor!==query){
                    window.__aabSpotifyPlayedFor = query;
                    // Come un tocco sulla canzone (l'utente: toccandola parte): la riga cliccabile sopra il titolo, non il titolo
                    var target = null, cur = card;
                    for(var up=0; up<7 && cur && !target; up++){
                      var cs = window.getComputedStyle(cur);
                      if(cur.matches && (cur.matches('[role="row"], [role="button"], [data-testid="tracklist-row"], li') || cs.cursor==='pointer')) target = cur;
                      cur = cur.parentElement;
                    }
                    // Un click da script non fa partire l'audio (serve un tocco vero): si dà all'app il punto, e il tocco lo fa lei
                    function tapPoint(el){ var r=el.getBoundingClientRect(); el.scrollIntoView && r.top<0 && el.scrollIntoView({block:'center'}); r=el.getBoundingClientRect(); window.__aabSpotifyTap={x:r.left+Math.min(r.width/2,160), y:r.top+r.height/2}; }
                    if(btn){ tapPoint(btn); st(info+' -> tap on the play button'); }
                    else if(target){ tapPoint(target); st(info+' rows='+(window.__aabSpotifyRows||'-')+' -> tap on the row ('+(target.getAttribute('data-testid')||target.tagName)+')'); }
                    else { st(info+' -> no clickable row found'); }
                  } else { st(info+(hits>=need ? ' -> already played' : ' -> not precise enough')); }
                }
              } else if(n%10===0){
                var ids=[], all=document.querySelectorAll('[data-testid]');
                for(var i=0;i<all.length && ids.length<45;i++){ var v=all[i].getAttribute('data-testid'); if(v.indexOf('language-option')===0) continue; if(ids.indexOf(v)<0) ids.push(v); }
                st('field filled; waiting for a result card, try '+n+' links='+document.querySelectorAll('a[href*="/track/"]').length+' desktop='+(!document.querySelector('[data-testid="bottom-tab-navigation"]'))+': testids='+ids.join(','));
              }
              if(n>40){ clearInterval(p); if(!window.__aabSpotify || window.__aabSpotify.indexOf('->')<0) st('no result card found: '+window.__aabSpotify); }
            },500);
          }
        })(${JSONObject.quote(query)}, ${if (play) "true" else "false"});
    """.trimIndent()

    /** Legge lo stato dello script di sopra (per il registro). */
    /** Cosa ha fatto l'ultimo comando play/pausa su Spotify (per il registro). */
    const val SPOTIFY_COMMAND_STATE_SCRIPT = "(function(){var m=window.__aabCmd;window.__aabCmd=null;return m||'none';})()"

    const val SPOTIFY_STATE_SCRIPT = "(function(){return window.__aabSpotify||'no state (the page was reloaded or the script did not run)';})()"

    /**
     * Ripresa alla riconnessione: il lettore di Spotify, ricaricato, mostra l'ultimo brano in pausa nella barra in basso. Lo script
     * trova il suo tasto play (per nome o, nella barra compatta, dal disegno: un triangolo = pausa in corso da riprendere) e lascia
     * in `window.__aabSpotifyTap` il punto da toccare: l'audio parte solo con un tocco vero ([SpotifyTap]), non con un click da script.
     * Risponde con cosa ha trovato (per il registro).
     */
    const val RESUME_TAP_SCRIPT = """
        (function(){
          try {
            var bar = document.querySelector('[data-testid="floating-now-playing-bar"]') || document.querySelector('[data-testid="now-playing-bar"]');
            if (!bar) return 'no bar';
            var buttons = Array.prototype.slice.call(bar.querySelectorAll('button')).filter(function(b){ return b.querySelector('svg'); });
            var play = null, state = 'unknown';
            buttons.forEach(function(b){
              var label = (b.getAttribute('aria-label') || '').toLowerCase();
              if (/^(play|riproduci|reproducir|reproduzir|lire|abspielen|воспроизвести)/.test(label)) { play = b; state = 'paused (label)'; }
              else if (/^(pause|pausa|pausar|pauser|pausieren|пауза)/.test(label)) { state = 'playing (label)'; }
            });
            if (!play && state === 'unknown') {
              var icon = buttons.filter(function(b){ return !b.getAttribute('aria-label') && !b.getAttribute('data-testid'); }).pop();
              if (icon) {
                var d = Array.prototype.slice.call(icon.querySelectorAll('path')).map(function(p){ return p.getAttribute('d') || ''; }).join(' ');
                var pauseShape = icon.querySelectorAll('rect').length >= 2 || (d.match(/z/gi) || []).length >= 2;
                if (pauseShape) state = 'playing (icon)'; else { play = icon; state = 'paused (icon)'; }
              }
            }
            if (!play) return 'nothing to tap: ' + state;
            var r = play.getBoundingClientRect();
            window.__aabSpotifyTap = { x: r.left + r.width / 2, y: r.top + r.height / 2 };
            return 'tap on the play button: ' + state;
          } catch (e) { return 'error ' + e; }
        })()
    """

    /**
     * La stessa ricerca del tasto play di [RESUME_TAP_SCRIPT], ma lo preme da script (`click()`): con la schermata del telefono
     * dietro (la ripresa in sottofondo alla riconnessione) un tocco vero non arriva alla pagina, mentre il click del tasto play
     * della barra fa partire l'audio (visto nel log: «play: clicked [Play] in the bar», poi l'audio verso l'auto). Il tocco vero
     * resta la seconda prova, se la pagina è ancora in pausa.
     */
    val RESUME_CLICK_SCRIPT: String = RESUME_TAP_SCRIPT.replace(
        "window.__aabSpotifyTap = { x: r.left + r.width / 2, y: r.top + r.height / 2 };\n            return 'tap on the play button: ' + state;",
        "play.click();\n            return 'clicked the play button: ' + state;"
    )
}
