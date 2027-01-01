# CarWeb: A Modern Revival of the "Old School" Trick

🇮🇹 [Vai alla versione italiana](#aa-browser-una-rinascita-moderna)

**[⬇️ Download the latest release (APK)](https://github.com/fcaronte/CarWeb/releases/latest)** · **[❓ FAQ](FAQ.md)**

## Overview

This project is my personal take on an Android Auto browser. It was born after discovering two
different worlds:

* The modern and sleek [AABrowser by kododake](https://github.com/kododake/AABrowser).
* The ancient but functional [AABrowser by slashmax](https://github.com/slashmax/AABrowser), which
  relies on "old-school" Android Auto tricks to actually work while the car is in motion.

I loved the interface of the new one, but I needed the functionality of the old one. So, I took the
old, ugly, and obsolete base and forced it to become a modern app, blending the best of both worlds.

![CarWeb Demo](assets/demo.gif)

## ⚠️ SAFETY WARNING

**DO NOT USE THIS APP WHILE DRIVING.**
This application is intended for use by passengers only or for testing purposes while the vehicle is
stationary. Using a web browser while operating a vehicle is extremely dangerous and illegal in most
jurisdictions. The developer is not responsible for any accidents, injuries, or damages resulting
from the misuse of this application. Use at your own risk.

## Main features

* **Two apps on Android Auto:** **CarWeb**, the full browser with tabs, and **CarWebWide
  (Widescreen)**, which uses the whole map area, in full screen or in split view next to the player
  or the app menu, with a side menu (the dock: back, forward, home, reload, search, AdBlock, desktop, voice, favorite, share,
  settings, exit; you choose which buttons and in what order in Settings, Home is always there) that the button at the top right
  shows or hides, together with the side bar of a phone app when one is open (new in 2.8). CarWeb can show the same side menu too (Settings),
  and its round menu button then opens and closes it. The exit button restarts the app: handy when, for example, the CarWeb player has not started. *Limits set by Android Auto for this kind of app:* only the
  full-screen Android Auto keyboard (or the app's Passenger keyboard), no double-tap zoom, no drag gestures
  (you seek by tapping the progress bar). Each app opens the other: **CarWebWide** at the top of the CarWeb
  dashboard, **↗ CarWeb** on the CarWebWide home. Keep both apps in the Android Auto menu: CarWebWide hidden
  there does not open from CarWeb.
* **Android Auto player connected to the page:** title, artist, cover and controls of what is playing. With both apps
  in the Android Auto menu, tapping the player opens CarWebWide: an option in Settings opens CarWeb instead.
  With several tabs the last started playback takes the player. Skip buttons on Spotify, YouTube Music,
  YouTube playlists and on every site that declares its tracks (Media Session).
* **Screen saver** (new in 3.2) for CarWeb and CarWebWide: your photos and videos, a web address or a dark background,
  with time, date and weather; the first tap closes it. Since 3.2.1: optional sound, all saved addresses in turn, a
  "Try" button in Settings (also from the phone), "only on the home screen", and the start of direct videos kept in the
  app cache.
* **CarWeb Media:** player for the audio and video files of a folder on the phone, with separate
  Audio and Video queues, search, shuffle, repeat, resume, crossfade between songs, animated visual effects (bars,
  wave, circle), lyrics from LRCLIB for local audio, and colors that follow the app theme (light, dark with
  the phone colors, AMOLED). Videos, here and in the TV: a tap on the video shows a bar with zoom − 1× + up to 6× (the
  enlarged picture moves by dragging, or with the Android Auto scroll in the Widescreen), the picture mode Fit, Fill
  (cropped) or Stretch, and fullscreen. In the TV, in fullscreen, the same tap also shows a small panel to change
  channel (new in 2.8). A video whose sound the phone cannot decode (AC-3, DTS...) says so and suggests opening the file with the app you
  normally use on your phone, from Other Apps (new in 2.8).
* **Videos of the sites in fullscreen (YouTube and the others):** a tap shows at the top the picture mode Fit, Fill
  (cropped) or Stretch, remembered for each site. Not shown when a site puts only the bare video in fullscreen (the
  browser's standard controls). In the Widescreen every fullscreen video goes under Android Auto's buttons, centred
  (Back leaves fullscreen even when a site's button sits under them), and with the sidebar showing the video stops at
  its edge (hide the sidebar with the top-right button to give the video the whole area).
* **Radio in CarWeb Media:** browse and play stations from Radio-Browser.info at `/radio`. The country
  is chosen from the app language and, when available, its region (for example, English (UK) selects
  the UK); other countries and your own M3U lists (URL or file) can be added in Settings > TV, Radio and Podcasts and picked
  from the menu at the top of the page. Search and favorites are available; when stream metadata reports a song title, lyrics are
  fetched automatically from LRCLIB and shown from the Lyrics button. The text sent by the station is cleaned first
  ("Now playing: A - B, next: C - D", its own name, ads and phone numbers), and artist and title are tried in both
  orders. Radio lyrics are not time-synchronized because a live stream can join midway through a song. Playback
  controls are also sent to the Android Auto player. The animated visual effects of the music player (bars, wave, circle) are
  available here too, from the button next to the controls (new in 2.8).
* **Podcasts in CarWeb Media:** the most popular shows of your country (Apple's charts) at `/podcast`, search by name, and
  your own feeds by RSS address or OPML file in Settings > TV, Radio and Podcasts. Episodes resume where you stopped, and
  at the end the next one starts; voice commands can find shows and play their latest unfinished episodes. The audio
  comes straight from each publisher: no catalog or content ships with the app.
* **TV in CarWeb Media:** an IPTV-org playlist is added automatically for the app language
  (the general playlist is used for unsupported languages), alongside your own M3U lists (URL or M3U/M3U8
  file selected on the phone) and Xtream accounts (added in Settings > TV, Radio and Podcasts, which also opens from the
  "Add a list" entry of the menu at the top of the page; in the car a message says to do it on the phone; for Xtream the
  full link with username and password is enough; the page can open the relevant Settings card on the phone). Groups,
  search and favorites, which gather channels from all your lists without switching list; HLS
  (also with separate audio tracks), MPEG-TS and FLV
  streams, with the user agent and referrer asked by the list, channel name and logo on the Android Auto player, ⏮ ⏭
  to change channel. Addresses and passwords stay on the phone: out of Google's backup, only in the backup file you export from Settings. Channels with AC3/E-AC3 audio may
  play without sound (WebView limit); DASH (.mpd), RTMP and UDP channels are not supported.
* **AdBlock:** blocks ads on the pages; the shield turns it off for the site you are on (in the tab bar
  and the navigation menu of CarWeb, at the top right of the Widescreen). It also stops the ads that open
  at every tap on streaming sites (a page opened by a script goes through only toward the same site, the link you
  tapped or a sign-in) and removes the invisible links laid over video players, so the tap reaches the player. If a
  button of a site does nothing, turn the shield off for that site. The list of ad sites is downloaded by the app and renewed every three days: [HaGeZi Multi PRO](https://github.com/hagezi/dns-blocklists)
  by default (about 225,000 domains), and in Settings you can choose PRO++, NORMAL, the
  [AdGuard DNS filter](https://github.com/AdguardTeam/AdGuardSDNSFilter) or the address of any list you like.
* **YouTube:** ad skipping, video quality of your choice from 480p to 4K, remembered playback
  speed (ads and music excluded), tap on the progress bar to seek. **SponsorBlock:** sponsors and the other parts
  marked by [SponsorBlock](https://sponsor.ajay.app) users are skipped by themselves, also on YouTube Music (choose
  how much in Settings; only the first characters of a fingerprint of the video are sent, never which video).
  SponsorBlock data is CC BY-NC-SA 4.0.
* **Voice commands:** a microphone button in both apps (and on the Android Auto player while it
  shows the weather), or a double tap on ⏮ at the steering wheel, to play songs, videos, radio stations and TV
  channels, podcasts, search, open favorites and sites and control the player. On Spotify, "play … on Spotify" searches
  and starts playing it by itself when the first result is a close enough match (new in 3.0). See [Voice commands](#voice-commands).
* **Steering wheel keys on YouTube:** on a single video ⏮ ⏭ jump 10 seconds, like the buttons Android Auto shows. In
  Settings you can choose previous/next video instead (⏭ opens the first suggested video), and the keys follow the choice.
  Saying "next" opens the suggested video in both cases.
* **Share to CarWeb:** the phone's Share menu has "CarWeb": links, photos, videos and audio files shared from
  other apps open in a tab of CarWeb in the car (or in CarWebWide when that is the app in front); YouTube videos start
  by themselves. With no app open in the car, it waits a minute for the one you open. In Settings the entry can be off, shown only with the car
  connected (the default) or always: away from the car it then opens CarWeb on the phone.
* **Backup and restore:** export and import bookmarks, settings, site permissions, ad-block settings and lists,
  and the saved state of TV, Radio and Podcasts, using a file you can keep or move to another phone. Certificates and
  device-specific file access are not included.
* **Phone Back:** Back closes open overlays and moves through the current tab's history, then returns home;
  a second Back on the home screen exits to Android without stopping playback in the car.
* **Other Apps (new in 2.8):** with [Shizuku](https://shizuku.rikka.app) running on the phone, the "Other Apps" page (next to Media, TV, Radio and
  Podcasts) lists the apps of the phone: tap one to use it on the car screen, in a tab of CarWeb or in CarWebWide, with touch, a
  side bar (back, apps, keyboard, close; over the app or beside it, shown or hidden by the button at the top right, which takes the
  place of the AdBlock shield in the Widescreen, where the app also goes under Android Auto's buttons) and the phone's keyboard.
  Starred apps become tiles on the home page. While an app is on the car screen the
  phone stays awake behind a black "CarWeb attivo" screen (swipe to get the phone back). Protected video (Netflix and the like,
  Widevine L1) stays black: Android does not allow it on a virtual screen. Apps that hide their windows (Poste, banks) are shown when the
  phone allows it (CarWeb always asks) and otherwise stay black, as in AnyAuto: CarWeb tells you when an app stays black. The size of the apps is a choice in Settings. Portrait-only apps are shown with side bands. The idea comes
  from [AnyAuto](https://github.com/GitMag/AnyAuto); the code is ours. Not every phone allows it: see the status at the top of the page. Split view (Settings > Other Apps) puts the browser and the app side by side, 65/35 by default; in CarWebWide Android Auto gives no finger position for drags, so scrolling and Back go to the panel you touched last.
  **Without Shizuku (new in 3.0):** apps show through Android's own screen mirroring instead: see [Screen mirroring](#screen-mirroring-without-shizuku).
  **Sound of the apps:** an app that plays without asking for the audio focus would play on top of the music or the car radio, so CarWeb asks for it on its behalf (with Shizuku, automatically; in screen mirroring with the "Stop the other audio" button of the side bar) and shows the app's name and icon on the Android Auto player. The reverse is not possible: if you then start Spotify, the app keeps playing, because Android lets no app silence or pause another one: pause it in the app itself or close its tab.
* **Tab bar buttons (new in 2.8):** in Settings you choose which buttons show at the right of the tab bar, in what order and how many are
  visible together; the others are one swipe away.
* **Audio boost (new in 2.8):** Settings > Audio boost raises the volume of pages and compatible media from 0 to +15 dB (it may not work on
  protected content; high levels can distort the sound).
* **Bluetooth mouse and keyboard (new in 2.8):** connect a Bluetooth mouse or keyboard to the phone, open Settings > Bluetooth mouse and keyboard >
  "Open" (or long-press the CarWeb icon and choose "Bluetooth") and leave that screen open on the phone: the mouse moves a pointer on the car screen (left click = tap, right click or
  the side button = back, wheel = scroll, drag = scroll like a finger) and the keyboard types into pages, with the shortcuts of a
  computer browser (Esc or Alt+← back, F5 reload, Ctrl+L search, Ctrl+T, Ctrl+W and Ctrl+Tab for tabs). It works in CarWeb and CarWebWide,
  and, like everything else on the car screen, only while the car is parked (or with Passenger mode). The pointer speed is a choice in Settings.

  <img src="assets/shortcut-menu.png" alt="Long-press the CarWeb icon for quick actions" width="280">

* **Quick settings tiles:** CarWeb adds two tiles you can put in the phone's quick settings panel (swipe down, pencil icon, drag them in):
  **Connect to car** (the globe in the picture) starts the direct-mode connection right away, and **Trackpad** (the mouse) opens the phone-as-trackpad screen. Settings > Direct mode
  has an "Add to quick settings" button for the first one.

  <img src="assets/quick-settings-tiles.png" alt="CarWeb tiles in the phone's quick settings" width="280">

* **Direct mode (new in 3.0, beta; much easier and more stable since 3.1):** CarWeb can take Android Auto's place on the phone and talk to the car's head unit
  itself, over USB or over Wi-Fi after pairing the car's Bluetooth once, with real touches and none of the Android Auto limits
  listed above (full keyboard, drag gestures, double-tap zoom). A paired car that offers wireless Android Auto can be
  recognised and connected automatically from then on (Settings > Direct mode > "Recognise cars by itself"), or chosen by
  hand; a dropped wireless connection is retried by itself for a few minutes while the car is still in range. Sound reaches
  the car automatically with [Shizuku](https://shizuku.rikka.app) running; without it, through Android's own screen sharing
  (confirmed on the phone once). Off by default, with its own section in Settings; tried so far on a Ford SYNC 3.2, an Opel
  and a Skoda, but still new and not tried in most cars — the driver should not rely on it yet. It can also be tried without
  a real car: turn on the development server in Settings > Direct mode, run `adb forward tcp:5277 localabstract:carweb_hu`
  from a computer, then connect Google's Desktop Head Unit (or the open-source Open Head Unit) to `localhost:5277`.
* **Directions on the car (new in 3.4, direct mode):** the next turn of Maps or Waze is drawn in a turn card (arrow and distance, top
  centre of CarWeb, CarWebWide and the instrument cluster) and sent to the car's own navigation display or instrument cluster when it
  offers one (tried on a Ford SYNC 3.2: street, symbol and distance; a roundabout becomes right, straight or left by exit where the
  car has a single roundabout symbol). Maps: start it from the phone (CarWeb needs Notification access). Waze posts its notification
  only inside Android Auto, so open it in the "Android Auto" window of CarWeb: the turn direction and the roundabout exit number are
  read from its icon. What the cluster shows depends on the car.
* **ExoPlayer (new in 3.5):** in Settings > TV you can pick the engine for IPTV channels: Automatic (ExoPlayer when the page cannot
  handle the format), WebView or ExoPlayer. With ExoPlayer there is an audio/video sync from −1000 to +1000 ms (audio late or early)
  and the audio boost from the settings stays on. YouTube in ExoPlayer (beta): in fullscreen the video switches to ExoPlayer, using
  streams from NewPipeExtractor (GPL-3.0, credits in `NOTICE.md`); it keeps the speed and audio language chosen on the site and the
  sound continues in the background.
* **Phone and messages in the car (new in 3.0):** two pages, reachable like any favorite from the home screen, show the
  notifications of your messaging apps (WhatsApp, Signal, SMS…) with reading aloud and replies by voice or by keyboard, and
  let you answer, decline, hang up or place calls, search your contacts and see recent calls. Nothing is saved or sent
  anywhere beyond your own reply, the text of messages never reaches the log, and it can be hidden entirely for passengers'
  privacy. Needs notification access (and, for calls, the phone permissions), granted on the phone in Settings > Phone and
  messages.
* **Clock and weather on the home (new in 3.0):** Settings > "Clock and weather on the home" shows the time, date and
  weather on the CarWeb and CarWebWide home screens (always shown in Direct mode).
* **Android Auto inside CarWeb (new in 3.1, experimental, off by default):** in direct mode CarWeb can open the real Android Auto and act as its
  head unit, so third-party apps made for the car show up without installing them with KingInstaller (Android Auto's "Unknown sources" on, as
  usual). Turn it on in Settings > Direct mode, start Android Auto's head unit server and open the Android Auto tile on the home.
  <p>
    <img src="assets/direct-home.jpg" alt="The CarWeb home in direct mode, next to the Android Auto sidebar and map" width="99%">
    <img src="assets/direct-android-auto.jpg" alt="Android Auto open in a CarWeb tab" width="49%">
    <img src="assets/direct-apps.jpg" alt="YouTube next to the phone's Google Maps app" width="49%">
    <img src="assets/direct-screensaver.jpg" alt="CarWeb screensaver: aquarium with clock and weather" width="49%">
    <img src="assets/direct-screensaver-2.jpg" alt="CarWeb screensaver: Christmas house with clock and weather" width="49%">
    <img src="assets/direct-home-music.jpg" alt="The CarWeb home with the now-playing bar (title, artist, app and controls) above the bottom buttons" width="49%">
    <img src="assets/direct-screensaver-music.jpg" alt="CarWeb screensaver with clock, date, the song playing on the phone and weather" width="49%">
    <br><em>Direct mode: the CarWeb home, Android Auto in a CarWeb tab, a page next to a phone app, the screensaver, and the now-playing bar (any phone app, with controls) that the screensaver can show too (optional).</em>
  </p>
* **Also new in 3.1:** picture-in-picture on the phone (on YouTube also straight from the player); SponsorBlock parts colored on YouTube's
  progress bar; a TV guide with what is on now and next (data from free-epg.de or from your list's own guide); message notifications over any
  app in Android Auto, with voice replies; "Send to cockpit" for videos, in cars that offer the instrument cluster (experimental, Passenger
  mode only: the cluster is in front of the driver, do not use it while moving); a sidebar fitted to the new Android Auto look; playback that
  resumes when the car reconnects; knob, arrows and touchpad for cars without a touch screen, and the phone as a trackpad.
  <p>
    <img src="assets/cockpit-1.jpg" alt="A video on the instrument cluster between the two gauges" width="49%">
    <img src="assets/cockpit-2.jpg" alt="A video filling the instrument cluster of a parked car" width="49%">
    <img src="assets/cockpit-3.jpg" alt="CarWebWide on the car screen with the bar that controls the video on the cluster" width="99%">
    <br><em>“Send to cockpit”: a video on the instrument cluster, controlled from the bar on the car screen.</em>
  </p>
* **What's new (new in 2.8):** the first time you open the app after an update a box lists what changed; Settings > What's new shows it again.
* **One settings page for CarWeb and CarWebWide (new in 2.8):** the same page, with sections you can open and close, on the phone, in the car
  and on CarWebWide (gear in the side menu, or the button on the home). What only the phone can do (files, addresses and passwords, backup)
  says so in the car. Desktop or mobile is chosen for each site (the icon in the dock, in the tab bar and in the menu), and the zoom
  of a site is in its favorite; the general "Desktop mode" switch is gone (if you had it on, your favorites keep it).
* **The CarWebWide home looks like CarWeb's (new in 2.8):** same colors as the app (automatic or forced theme, phone colors), same
  layout (title, microphone, search and pencil at the top, Resume and Settings at the bottom), and the pencil lets you add, change, move
  and delete favorites from the car: the changes are the same list as CarWeb's.
* **Typing and voice:** keyboard or microphone for text fields, voice search also on YouTube.
* **Home network sites:** sites with a self-signed or invalid certificate (Home Assistant,
  Proxmox, home proxy) open after "Continue anyway", and the choice is remembered for that site and
  certificate; local network permission on Android 17.
* **Files for web pages:** file and folder picker without storage permissions.
* **Location for websites (optional):** Google Maps and the other sites in the browser can see where you are.
* **Site permissions:** microphone, location and, in the car, the files picked on the phone go to a
  site only after it asks: "Always allow", "Only this time" or "Don't allow". The choices are listed in
  Settings > Web Pages, where you can remove them one by one or all together (Clear data).
* **Passenger mode:** on the car screen the app works only when the car is parked (Android Auto
  tells when it moves); audio, the Android Auto player and voice commands keep working. With *Passenger mode*
  (its own section in Settings, on the phone or in the car while parked) it works while moving too, and with *Passenger keyboard*, a keyboard of the app (QWERTY, and with
  🌐 AZERTY, QWERTZ, Russian or Arabic for those languages; numbers and symbols, accented letters), you can type
  while moving, in both apps. For passengers only: the
  driver must not use them. The disclaimer is shown as an in-settings overlay, and the driving lock explains
  where to enable the passenger options.
* **And more:** weather on the Android Auto player when nothing plays (only in the car),
  pause on reverse gear, 11 languages, log sharing from Settings (long press on the GitHub logo), updates
  through KingInstaller.

## Screen mirroring (without Shizuku)

New in 3.0. Without Shizuku, "Other Apps" shows the phone's own screen on the car screen: a tapped app really opens on the phone
and the car mirrors it. Android asks once for permission to share the screen, which covers every app opened afterwards. A side bar
offers recents, back, home, rotate and dim the phone screen, and a video played full screen on the phone follows.

To touch the phone from the car (and for recents, back and home) enable the **Accessibility** service **CarWeb mirroring**;
without it, mirroring is view-only. It taps and swipes for you and does not read what is on screen.

### How to enable Accessibility

Because CarWeb is installed from an APK, Android may show the entry greyed out ("restricted setting"). The pictures come from a
Pixel in Italian; names and positions can differ on other phones.

1. In the phone's **Settings > Accessibility**, tap **CarWeb mirroring** (greyed out).
2. Android says access was denied: tap **Close**.
3. On the home screen, long-press the CarWeb icon and tap **ⓘ** (App info).
4. Tap the **⋮** menu at the top right.
5. Choose **Allow restricted settings** (Android may ask for your PIN or fingerprint).
6. A message confirms that restricted settings are allowed.
7. Go back to **Accessibility** and tap **CarWeb mirroring**.
8. Turn on **Use CarWeb mirroring**.
9. Tap **Allow**.
10. Done: the switch is on.

If the entry is not greyed out, start from step 7. Android turns this permission off by itself every time the app is killed or
updated: if touch or the side bar stop working, turn it on again.

<img src="assets/accessibility-setup.gif" alt="The ten steps to enable CarWeb's Accessibility service" width="320">

## Voice commands

Say what you want instead of typing it.

**How to start listening**

* **CarWeb:** the 🎤 button in the tab bar (left of the shield), in the round navigation menu and next to
  search on the home page.
* **CarWebWide (Widescreen):** the 🎤 button in the side menu (turn it on in Settings > Sidebar buttons if you hid it).
* **Android Auto player:** in the car, while the "CarWeb Media" player shows the weather, it has a 🎤 button, which
  works even when nothing has played yet (with a page playing, the player keeps its own buttons: use the double
  tap). With "Player tap opens CarWeb" on, this 🎤 and the double tap use CarWeb (CarWebWide while it is the one
  playing), like a tap on the player.
* **Steering wheel:** a quick double tap on ⏮ (previous) opens the microphone of the open app (CarWeb or
  Widescreen, also in the background). It needs the Android Auto player enabled in Settings, and it works
  once something has played in CarWeb (also if paused afterwards): Android sends the media keys to the app
  that last played audio, not to the card shown by Android Auto, and the weather card plays nothing on
  purpose so it does not take the car audio away from the radio. When the car radio or another app is
  playing, the keys go to them (for example the radio changes station). A single press still means
  "previous", after a short wait.
* While listening, the Android Auto player shows "🎤 Listening…" with the words understood so far.
* Commands work with the app behind too: the player ones ("pause", "next"…) stay in the background, the others
  bring the app back to the front to show and play what you asked.

The first time, allow the microphone on the phone: the car screen cannot show the permission request.

**What you can say** (examples: the commands are understood in all 11 app languages, whatever language the
app is set to)

| Say | What happens |
|---|---|
| "play *song* on YouTube", "play *song* on YouTube Music" | searches and plays the first result |
| "play *song*" | the same, on YouTube Music if it is open, otherwise on YouTube |
| "search *something* on YouTube" | YouTube results |
| "search *shoes* on Amazon", "search Google Maps for *pizzeria*" | the site's own search: Amazon and eBay of your country, Wikipedia in your language, Reddit, IMDb, Twitch, Netflix, Google Maps, Google News, Booking, Tripadvisor, Subito, GitHub, X, Facebook, TikTok, Pinterest, or one of your favorites |
| "search *something*" | search on the open site (YouTube, YouTube Music) or with your search engine |
| "search *something* on Google" | search with your search engine |
| "open *favorite*", "open repubblica dot it" | opens a favorite (by name or site) or a spoken address |
| "back", "reload", "home" | page navigation |
| "pause", "resume", "next", "previous", "next channel", "next station" | the Android Auto player |
| "play *station* on the radio", "tune to *station*", "play radio *name*" | plays the station in CarWeb Media Radio, also outside your country's list; "play the radio" resumes the last one |
| "watch *channel* on TV", "put on channel *name*", "watch *channel*" | plays the channel in CarWeb Media TV, looking in all your lists; "watch the TV" resumes the last one |
| "play *song* from my music", "play *song* on Media" | your files, by title, artist or folder: an artist or a folder plays all its tracks in order |
| "play the podcast *name*", "play the latest episode of *name*" | plays the newest unfinished episode in CarWeb Media Podcasts (the first unfinished one for serial shows); "next episode" moves on |
| "search *something* on the radio", "… on TV", "… on Media", "search for the podcast *name*" | shows the results on that page without starting anything |
| "open the radio", "open the TV", "open my music", "open the podcasts" | opens the page |

With Radio, TV or Media open, "play …" and "search …" act on that page, and saying just a name plays it. Names are
understood as they are spoken: "rai uno" finds "Rai 1 HD", "la sette" finds "La7". A favorite channel or station
comes first. If "play radio …" or "watch …" finds nothing, the phrase goes to YouTube as usual.

Anything else is searched on the open site or with your search engine.

**Google Assistant and Gemini:** the app accepts the standard Android media voice search ("Ok Google, play
*song* on CarWeb"), the one the classic Google Assistant used. Gemini, which replaced it in the car too, does not
send these requests to CarWeb (tested in the car: neither Android Auto nor the app receive them, also with CarWeb
listed among the Android Auto media apps): use the 🎤 button or the double tap on ⏮. "Ok Google, open CarWeb"
opens CarWebWide, or CarWeb when "Player tap opens CarWeb" is on (CarWebWide stays open in the map area: Gemini
always opens it first).

## The "Gemini-Powered" Development

I want to be completely honest: my programming knowledge is... let's say "basic." This entire
project exists thanks to my endless arguments with Gemini. We spent hours in a cycle of:

1. Fixing one thing.
2. Breaking three others.
3. Arguing about why it broke.
4. Finally getting it to work.

Since version 2.3 **Claude** (Anthropic), through Claude Code, has joined the arguments too: the Android
Auto player with multiple tabs, CarWeb Media, the Widescreen layout fixes and a lot of bug hunting came out
of those sessions.

## Disclaimer & Compatibility

* **It’s a bit buggy:** Expect some "surprises" here and there. It's a work in progress!
* **Protected content (DRM):** the Android WebView only offers Widevine L3, the software protection level. Sites that require the hardware level (Widevine L1) for their content, as live sports and paid movie and TV services often do, cannot work: it is a technical limit of the Android WebView, not of the app. Content protected at L3, like Spotify's music, plays normally.
* **Visibility on Android Auto:** The app is currently only visible if you use an "unlocking device" like **AAWireless**, an open-source solution like [aa-proxy-rs](https://github.com/aa-proxy/aa-proxy-rs) (which can be installed on a Raspberry Pi and includes app unlocking among its features), or if it's installed via [KingInstaller](https://github.com/fcaronte/KingInstaller/releases) (to bypass Play Store restrictions).
* **Always install and update with KingInstaller:** open KingInstaller and select the APK from there, for updates too (the in-app update already goes through it). Opened from the browser or a file manager, the app does not show up in Android Auto and Play Protect may block it. The only exception is using **direct mode alone**, where a normal installation is enough (if Play Protect blocks it, use KingInstaller).
* **"Blocked" installation from Chrome or other apps:** Google has started blocking the installation of APKs opened from Chrome or other apps when they declare sensitive permissions, such as accessibility. In CarWeb these permissions are **optional** (accessibility only serves screen mirroring without Shizuku, notification access only messages): nothing is turned on unless you do it. To get past the block, don't open the APK from the browser: open KingInstaller, **select the APK from inside it** and install from there. It then works normally.
* **Compatibility & Installation via KingInstaller:**
  * **Samsung & Pixel:** Works directly without requiring Shizuku.
  * **Other devices:** Works using Shizuku integration in KingInstaller.
  * **Xiaomi / POCO / Redmi:** Works fine. It is not certain whether it needs Shizuku in KingInstaller or not: try both ways.
  * **Vivo:** Reports say it does not work. Not tested by the author.
  * **Direct mode (beta):** it does not use KingInstaller or the Android Auto "unlocking", because it takes the place of Android Auto and talks to the car's head unit itself, so it should work on any phone, Vivo included (not yet tried on those brands), with the app installed the normal way. **Shizuku** makes the sound and the phone apps on the car screen work automatically; **without Shizuku** the sound still reaches the car through Android's own screen sharing (confirmed on the phone at each connection) — meant mainly for whoever has trouble with KingInstaller or Shizuku itself. Phone apps on the car screen still need Shizuku either way.
* **Android 8.1 (Android car stereos), experimental:** from 3.2 the app installs on Android 8.1 too. It is offered as it
  is: not everything works (on old WebViews, pop-up blocking, SponsorBlock and Fit / Fill / Stretch on sites are
  missing), and the app will not be reshaped around it. Update **Android System WebView** first; a normal installation
  is enough on a stereo.
* **Important:** Remember to enable **"Unknown sources"** in the Android Auto developer options on your phone.
* **Testing:** Primarily tested on a **Samsung S24 Ultra**.

## Support the project

If you like the project, you can buy me a coffee to support the hours of sleep lost writing this code and arguing with Gemini and Claude 😂:
* **[Donate via PayPal](https://www.paypal.com/paypalme/FCaronte/4)**
* **[Buy Me a Coffee](http://buymeacoffee.com/fcaronte)**

## Credits and third-party licenses

* **[AARE](https://github.com/prototux/AARE)** by prototux (GPL-3.0-or-later): the "direct mode" of CarWeb is inspired by it
  and uses its work. The `aap/` module (the phone side of the Android Auto protocol) is copied from AARE (commit
  `04030d190b28b90d130eeb1f62296289e3654ca1`, see [aap/NOTICE.md](aap/NOTICE.md)), and the wireless link, the USB accessory
  transport and the certificate checks in `browser/src/main/java/com/fcaronte/aabrowser/direct/` are adapted from AARE's app,
  with the credit in each file. Thank you to its author and contributors.
* **[aasdk](https://github.com/opencardev/aasdk)** by f1x.studio and the OpenCarDev community (GPL-3.0-or-later): the protocol
  message definitions used by the `aap/` module.
* **[iscle/android-auto-certificates](https://github.com/iscle/android-auto-certificates)**: the public repository the app
  downloads Android Auto's phone certificate from, when direct mode is turned on without a certificate (and renews it from).
  If the repository ever goes away, the certificate and key can be imported by hand (Settings > Direct mode > "Advanced and
  tests"). Nothing from it is included in the app.
* **[aasdk](https://github.com/opencardev/aasdk), `cert/` folder**: "Android Auto inside CarWeb" (off by default) downloads
  from there the certificate and private key of a car maker's head unit (JVC Kenwood), only after the user accepts the
  warning. They can also be imported by hand. They are not CarWeb's and nothing of them is in the app or in this repository.
* Ideas from **AnyAuto** (GPL-3.0) for phone apps on a virtual display: the code was rewritten, not copied.
* Idea and approach from **[yt-auto](https://github.com/begati/yt-auto)** by Evandro Begati (GPL-3.0) for the turn card: reading the ongoing navigation notification of Maps and Waze (title, text, large icon) to show the next turn in the corner. The code was written from scratch, not copied (checked against its source on 22/12/2026).
* [Shizuku](https://github.com/RikkaApps/Shizuku-API), [hls.js](https://github.com/video-dev/hls.js) and
  [mpegts.js](https://github.com/xqq/mpegts.js) (Apache 2.0, licenses in the app's assets).

CarWeb is not affiliated with or endorsed by Google. Android Auto is a trademark of Google LLC.

## License

This project is licensed under the **GNU General Public License v3.0 or later** (GPL-3.0-or-later) - see the [LICENSE](LICENSE) file for details. Versions up to 2.9 were released under the MIT License; that grant stays valid for those versions.

---

<a id="aa-browser-una-rinascita-moderna"></a>

# CarWeb: Una rinascita moderna del "vecchio trucco"

🇬🇧 [Go to the English version](#carweb-a-modern-revival-of-the-old-school-trick)

**[⬇️ Scarica l'ultima versione (APK)](https://github.com/fcaronte/CarWeb/releases/latest)** · **[❓ Domande frequenti](FAQ.md#domande-frequenti)**

## Panoramica

Questo progetto è la mia personale reinterpretazione di un browser per Android Auto. È nato dopo
aver scoperto due mondi diversi:

* Il moderno ed esteticamente curato [AABrowser di kododake](https://github.com/kododake/AABrowser).
* Il vecchio [AABrowser di slashmax](https://github.com/slashmax/AABrowser), che utilizza i "vecchi
  trucchi" di Android Auto per funzionare anche con l'auto in movimento.

Mi piaceva l'interfaccia di quello nuovo, ma avevo bisogno della funzionalità di quello vecchio.
Così, ho preso la base vecchia, brutta e obsoleta e l'ho trasformata in un'app moderna, unendo il
meglio dei due mondi.

![CarWeb Demo](assets/demo.gif)

## ⚠️ AVVERTENZA DI SICUREZZA

**NON USARE QUESTA APP DURANTE LA GUIDA.**
Questa applicazione è destinata esclusivamente all'uso da parte dei passeggeri o per scopi di test a
veicolo fermo. L'utilizzo di un browser web durante la guida di un veicolo è estremamente pericoloso
e illegale nella maggior parte delle giurisdizioni. Lo sviluppatore non è responsabile per eventuali
incidenti, lesioni o danni derivanti dall'uso improprio di questa applicazione. L'utilizzo è a
proprio rischio e pericolo.

## Funzioni principali

* **Due app su Android Auto:** **CarWeb**, il browser completo con le schede, e **CarWebWide
  (Widescreen)**, che usa tutta l'area della mappa, a schermo intero o in split accanto al player
  o al menu delle app, con un menu laterale (il dock: indietro, avanti, home, ricarica, cerca, AdBlock, desktop, voce, preferiti,
  condividi, impostazioni, esci; scegli quali tasti e in che ordine nelle Impostazioni, Home c'è sempre) che il tasto in alto a destra
  mostra o nasconde, insieme alla barra laterale di un'app del telefono se ce n'è una aperta (novità 2.8). Anche CarWeb può mostrare lo stesso
  menu laterale (Impostazioni), e il suo tasto rotondo del menu lo apre e lo chiude. Il tasto esci riavvia l'app: utile, per esempio, quando il player di CarWeb non si è avviato. *Limiti imposti da Android Auto a questo tipo di app:*
  solo la tastiera a schermo intero di Android Auto (o la Tastiera passeggero dell'app), niente zoom col doppio
  tocco, niente trascinamenti (nel video ci si sposta toccando la barra di avanzamento). Ogni app apre l'altra:
  **CarWebWide** in alto nella dashboard di CarWeb, **↗ CarWeb** nella home di CarWebWide. Tieni entrambe le app
  nel menu di Android Auto: CarWebWide nascosta lì non si apre da CarWeb.
* **Player di Android Auto collegato alla pagina:** titolo, artista, copertina e comandi di quello che
  suona. Con più schede il player va all'ultima riproduzione avviata. Tasti avanti/indietro su Spotify,
  YouTube Music, playlist di YouTube e su ogni sito che dichiara i suoi brani (Media Session). Con le due app nel
  menu di Android Auto il tocco sul player apre CarWebWide: un'opzione nelle Impostazioni apre invece CarWeb.
* **Salvaschermo** (novità 3.2) per CarWeb e CarWebWide: le tue foto e i tuoi video, un indirizzo web o uno sfondo
  scuro, con ora, data e meteo; il primo tocco lo chiude. Dalla 3.2.1: audio facoltativo, tutti gli indirizzi salvati a
  rotazione, tasto «Prova» nelle Impostazioni (anche dal telefono), «solo nella home» e l'inizio dei video diretti
  tenuto nella cache dell'app.
* **CarWeb Media:** lettore per i file audio e video di una cartella del telefono, con code
  separate Audio e Video, ricerca, casuale, ripeti, ripresa, dissolvenza tra i brani, effetti animati (barre, onda,
  cerchio), testi da LRCLIB per l'audio locale e colori che seguono il tema dell'app (chiaro, scuro con i colori del
  telefono, AMOLED). Video, qui e nella TV: toccando il video compare una barra con lo zoom − 1× + fino a 6× (l'immagine
  ingrandita si sposta trascinando, o con lo scorrimento di Android Auto nella Widescreen), il modo dell'immagine
  Adatta, Riempi (tagliata) o Allunga, e lo schermo intero. Nella TV, a schermo intero, lo stesso tocco mostra anche
  un piccolo pannello per cambiare canale (novità 2.8). Un video di cui il telefono non sa decodificare l'audio (AC-3, DTS...) lo dice e
  suggerisce di aprire il file con l'app che usi di solito sul telefono, dalle Altre App (novità 2.8).
* **Video dei siti a schermo intero (YouTube e gli altri):** un tocco mostra in alto il modo dell'immagine Adatta,
  Riempi (tagliata) o Allunga, ricordato per ogni sito. Non compare quando un sito mette a schermo intero il solo video
  (i comandi standard del browser). Nella Widescreen ogni video a schermo intero va sotto i tasti di Android Auto,
  centrato (Indietro esce dallo schermo intero anche se un tasto del sito finisce sotto), e con la sidebar in vista il video si ferma
  al suo bordo (con il tasto in alto a destra togli la sidebar e il video prende tutta l'area).
* **Radio in CarWeb Media:** cerca e ascolta le stazioni di Radio-Browser.info da `/radio`. Il Paese
  viene scelto in base alla lingua dell'app e, se presente, alla relativa regione (per esempio, inglese
  (Regno Unito) seleziona il Regno Unito); altri Paesi e le tue liste M3U (da URL o da file) si aggiungono nelle
  Impostazioni > TV, Radio e Podcast e si scelgono dal menu in alto nella pagina. Sono disponibili ricerca e preferiti; quando lo stream indica il titolo
  del brano, il testo viene cercato su LRCLIB e si apre dal pulsante Testi. Il testo mandato dalla stazione viene
  prima ripulito ("Brano attuale: A - B, brano successivo: C - D", il suo nome, pubblicità e numeri di telefono), e
  artista e titolo si provano nei due ordini. I testi della radio non scorrono a tempo perché la riproduzione può
  iniziare a metà brano. I controlli funzionano anche dal player di Android Auto. Anche qui ci sono gli effetti animati del lettore
  musicale (barre, onda, cerchio), dal pulsante accanto ai controlli (novità 2.8).
* **Podcast in CarWeb Media:** i programmi più seguiti del tuo Paese (classifiche di Apple) su `/podcast`, la ricerca per nome
  e i tuoi feed con indirizzo RSS o file OPML nelle Impostazioni > TV, Radio e Podcast. Gli episodi riprendono da dove eri
  rimasto, e alla fine parte il successivo; i comandi vocali trovano i programmi e avviano l'ultimo episodio non ascoltato.
  L'audio arriva direttamente da chi pubblica il podcast: nell'app non c'è nessun catalogo né contenuto.
* **TV in CarWeb Media:** viene aggiunta automaticamente la playlist IPTV-org nella lingua
  dell'app (per le lingue non supportate viene usata la playlist generale), insieme alle tue liste M3U (da URL
  o da file M3U/M3U8 scelto sul telefono) e agli account Xtream (si aggiungono nelle Impostazioni > TV, Radio e Podcast, che si
  aprono anche dalla voce "Aggiungi una lista" del menu in alto nella pagina; in auto un messaggio dice di farlo dal
  telefono; per Xtream basta il link completo con utente e password; la pagina può aprire la scheda delle Impostazioni
  sul telefono). Gruppi, ricerca e preferiti, che raccolgono i canali di tutte le liste senza cambiare lista;
  stream HLS (anche con l'audio in una
  traccia separata), MPEG-TS e FLV, con lo user agent e il referrer chiesti dalla lista, nome e logo del canale sul
  player di Android Auto, ⏮ ⏭ per cambiare canale. Indirizzi e password restano sul telefono: fuori dal backup di Google, solo nel file di backup che esporti dalle Impostazioni. I
  canali con audio AC3/E-AC3 possono restare senza audio (limite della WebView); i canali DASH (.mpd), RTMP e UDP non
  sono supportati.
* **AdBlock:** blocca le pubblicità nelle pagine; lo scudo lo spegne per il sito che stai guardando (nella
  barra delle schede e nel menu di navigazione di CarWeb, in alto a destra nella Widescreen). Ferma anche
  le pubblicità che si aprono a ogni tocco sui siti di streaming (una pagina aperta da uno script passa solo verso lo
  stesso sito, il link toccato o un accesso) e toglie i link invisibili messi sopra i lettori video, così il tocco
  arriva al lettore. Se un pulsante di un sito non fa niente, spegni lo scudo per quel sito. La lista dei siti
  pubblicitari è scaricata dall'app e rinnovata ogni tre giorni:
  [HaGeZi Multi PRO](https://github.com/hagezi/dns-blocklists) di serie (circa 225.000 domini), e nelle Impostazioni
  puoi scegliere PRO++, NORMAL, l'[AdGuard DNS filter](https://github.com/AdguardTeam/AdGuardSDNSFilter) o l'indirizzo
  di una lista a piacere.
* **YouTube:** salto delle pubblicità, qualità video a scelta da 480p a 4K, velocità di
  riproduzione ricordata (pubblicità e musica escluse), tocco sulla barra di avanzamento per spostarsi nel
  video. **SponsorBlock:** gli sponsor e le altre parti segnate dagli utenti di [SponsorBlock](https://sponsor.ajay.app)
  si saltano da soli, anche su YouTube Music (quanto saltare si sceglie nelle Impostazioni; parte solo l'inizio di
  un'impronta del video, mai quale video). I dati di SponsorBlock sono CC BY-NC-SA 4.0.
* **Comandi vocali:** pulsante microfono nelle due app (e sul player di Android Auto quando mostra
  il meteo), o doppio tocco su ⏮ al volante, per far partire canzoni, video, stazioni radio, canali TV e podcast,
  cercare, aprire preferiti e siti e comandare il player. Vedi [Comandi vocali](#comandi-vocali). Su Spotify, «metti
  … su Spotify» cerca e lo fa partire da solo quando il primo risultato corrisponde abbastanza (novità 3.0).
* **Tasti al volante su YouTube:** su un video singolo ⏮ ⏭ saltano di 10 secondi, come i pulsanti che mostra Android Auto.
  Nelle Impostazioni si può scegliere video precedente/successivo (⏭ apre il primo video suggerito), e i tasti seguono la scelta.
  A voce «avanti» o «manda avanti» apre il video suggerito in tutti e due i casi.
* **Condividi su CarWeb:** il menu Condividi del telefono ha «CarWeb»: link, foto, video e file audio
  condivisi da altre app si aprono in una scheda di CarWeb in auto (o in CarWebWide se è lei in primo piano); i video
  YouTube partono da soli. Se in auto non c'è un'app aperta, aspetta un minuto quella che apri. Nelle Impostazioni la voce
  si può spegnere, mostrare solo con l'auto collegata (di serie) o sempre: lontano
  dall'auto si apre allora CarWeb sul telefono.
* **Backup e ripristino:** esporta e importa preferiti, impostazioni, permessi dei siti, impostazioni e liste
  AdBlock e lo stato salvato di TV, Radio e Podcast, in un file da conservare o trasferire su un altro telefono.
  Certificati e accesso ai file legato al dispositivo non sono inclusi.
* **Tasto Indietro del telefono:** chiude prima le sovrapposizioni aperte e scorre la cronologia della scheda,
  poi torna alla home; un secondo Indietro dalla home esce verso Android senza fermare la riproduzione in auto.
* **Altre App (novità 2.8):** con [Shizuku](https://shizuku.rikka.app) attivo sul telefono, la pagina «Altre App» (accanto a Media, TV, Radio e
  Podcast) elenca le app del telefono: toccandone una la usi sullo schermo dell'auto, in una scheda di CarWeb o in CarWebWide, con il
  tocco, una barra laterale (indietro, app, tastiera, chiudi; sopra l'app o accanto, si mostra o si nasconde con il tasto in alto a destra, che
  nella Widescreen prende il posto dello scudo AdBlock e dove l'app va anche sotto i tasti di Android Auto) e la tastiera del telefono. Le app con
  la stella diventano icone nella home. Finché un'app
  è sullo schermo dell'auto il telefono resta acceso dietro una schermata nera «CarWeb attivo» (scorri per riavere il telefono). I video
  protetti (Netflix e simili, Widevine L1) restano neri: Android non li permette su uno schermo virtuale. Le app che nascondono le finestre
  (Poste, banche) si vedono se il telefono lo permette (CarWeb lo chiede sempre) e altrimenti restano nere, come in AnyAuto: CarWeb avvisa
  quando un'app resta nera. La dimensione delle app si sceglie nelle Impostazioni. Le app solo verticali si vedono con
  due bande ai lati. L'idea viene da [AnyAuto](https://github.com/GitMag/AnyAuto); il codice è nostro. Non tutti i telefoni lo permettono: lo stato
  è in alto nella pagina. Lo schermo diviso (Impostazioni > Altre App) mette il browser e l'app uno accanto all'altra, 65/35 di serie; in CarWebWide Android Auto non dà la posizione del dito nei trascinamenti, quindi scorrimento e Indietro vanno al pannello toccato per ultimo.
  **Senza Shizuku (novità 3.0):** le app si vedono con il mirroring di Android: vedi [Mirroring](#mirroring-senza-shizuku).
  **Audio delle app:** un'app che suona senza chiedere il focus audio andrebbe sopra la musica o la radio dell'auto, quindi CarWeb lo chiede al suo posto (con Shizuku in automatico; nel mirroring con il tasto «Ferma l'altro audio» della barra) e mostra nome e icona dell'app sul player di Android Auto. Il contrario non si può: se poi avvii Spotify l'app continua a suonare, perché Android non permette a un'app di zittire o mettere in pausa un'altra: mettila in pausa dall'app stessa o chiudi la sua scheda.
* **Pulsanti della barra delle schede (novità 2.8):** nelle Impostazioni scegli quali pulsanti mostrare a destra della barra delle schede, in che
  ordine e quanti vedere insieme; gli altri sono a uno scorrimento di distanza.
* **Potenziamento audio (novità 2.8):** Impostazioni > Potenziamento audio alza il volume delle pagine e dei contenuti compatibili da 0 a +15 dB
  (può non funzionare sui contenuti protetti; livelli alti possono distorcere il suono).
* **Mouse e tastiera Bluetooth (novità 2.8):** collega un mouse o una tastiera Bluetooth al telefono, apri Impostazioni > Mouse e tastiera Bluetooth >
  «Apri» (o tieni premuta l'icona di CarWeb e scegli «Bluetooth») e lascia quella schermata aperta sul telefono: il mouse muove un puntatore sullo schermo dell'auto (clic sinistro = tocco,
  clic destro o tasto laterale = indietro, rotellina = scorrimento, trascinamento = scorre come un dito) e la tastiera scrive nelle pagine, con i
  tasti rapidi di un browser per computer (Esc o Alt+← indietro, F5 ricarica, Ctrl+L cerca, Ctrl+T, Ctrl+W e Ctrl+Tab per le schede). Funziona in
  CarWeb e in CarWebWide e, come tutto il resto sullo schermo dell'auto, solo a veicolo fermo (o con la Modalità passeggero). La velocità del
  puntatore si sceglie nelle Impostazioni.

  <img src="assets/shortcut-menu.png" alt="Pressione prolungata sull'icona di CarWeb per le azioni rapide" width="280">

* **Riquadri nei pannelli rapidi:** CarWeb aggiunge due riquadri da mettere nei pannelli rapidi del telefono (scorri giù, matita, trascinali dentro):
  **Collega auto** (il globo nella foto) avvia subito il collegamento della modalità diretta e **Trackpad** (il mouse) apre la schermata del telefono come trackpad. In
  Impostazioni > Modalità diretta c'è il pulsante «Aggiungi ai pannelli rapidi» per il primo.

  <img src="assets/quick-settings-tiles.png" alt="I riquadri di CarWeb nei pannelli rapidi del telefono" width="280">

* **Modalità diretta (novità 3.0, beta; molto più facile e stabile dalla 3.1):** CarWeb può prendere il posto di Android Auto sul telefono e parlare
  direttamente con l'autoradio, via USB o via Wi-Fi dopo aver associato una volta il Bluetooth dell'auto, con tocchi
  veri e senza i limiti di Android Auto elencati sopra (tastiera completa, trascinamento, doppio tocco per lo zoom).
  Un'auto associata che offre Android Auto senza fili può essere riconosciuta e collegata da sola da allora in poi
  (Impostazioni > Modalità diretta > «Riconosci le auto da sola»), o scelta a mano; una connessione senza fili
  caduta viene riprovata da sola per qualche minuto mentre l'auto è ancora nel raggio. Il suono arriva all'auto da
  solo con [Shizuku](https://shizuku.rikka.app) attivo; senza, con il mirroring di Android (un
  consenso dato una volta sul telefono). Spenta di serie, con la sua sezione nelle Impostazioni; provata finora su
  una Ford SYNC 3.2, un'Opel e una Skoda, ma è ancora nuova e non provata nella maggior parte delle auto — chi
  guida non deve ancora farci affidamento. Si può provare anche senza un'auto vera: accendi il server di sviluppo
  in Impostazioni > Modalità diretta, esegui `adb forward tcp:5277 localabstract:carweb_hu` da un computer, poi
  collega il Desktop Head Unit di Google (o il software libero Open Head Unit) a `localhost:5277`.
* **Indicazioni in auto (novità 3.4, modalità diretta):** la prossima svolta di Maps o Waze è disegnata in una scheda (freccia e metri,
  in alto al centro di CarWeb, CarWebWide e quadro strumenti) e mandata al display di navigazione o al quadro strumenti dell'auto,
  se ce l'ha (provato su una Ford SYNC 3.2: via, simbolo e metri; dove l'auto ha un solo simbolo di rotonda, la rotonda diventa
  destra, dritto o sinistra secondo l'uscita). Maps: avviala dal telefono (a CarWeb serve l'Accesso alle notifiche). Waze pubblica la
  notifica solo dentro Android Auto, quindi aprilo nella finestra «Android Auto» di CarWeb: direzione della svolta e numero
  dell'uscita delle rotonde si leggono dalla sua icona. Cosa mostra il quadro dipende dall'auto.
* **ExoPlayer (novità 3.5):** in Impostazioni > TV puoi scegliere il motore dei canali IPTV: Automatico (ExoPlayer se la pagina non regge il
  formato), WebView o ExoPlayer. Con ExoPlayer c'è il sync audio/video da −1000 a +1000 ms (audio in ritardo o anticipato) e il
  potenziamento audio delle impostazioni resta attivo. YouTube in ExoPlayer (beta): a schermo intero il video passa a ExoPlayer,
  con i flussi di NewPipeExtractor (GPL-3.0, crediti in `NOTICE.md`); tiene velocità e lingua audio scelte nel sito e l'audio continua
  in background.
* **Telefono e messaggi in auto (novità 3.0):** due pagine, raggiungibili come un preferito qualunque dalla home,
  mostrano le notifiche delle tue app di messaggistica (WhatsApp, Signal, SMS…) con lettura a voce alta e risposte
  vocali o da tastiera, e permettono di rispondere, rifiutare, chiudere o fare chiamate, cercare i contatti e vedere
  le chiamate recenti. Niente viene salvato o mandato da nessuna parte oltre alla tua risposta, il testo dei
  messaggi non arriva mai nel registro, e si può nascondere del tutto per la privacy dei passeggeri. Serve il
  permesso di accesso alle notifiche (e, per le chiamate, i permessi del telefono), concessi sul telefono in
  Impostazioni > Telefono e messaggi.
* **Orologio e meteo sulla home (novità 3.0):** Impostazioni > «Orologio e meteo sulla home» mostra l'ora, la data
  e il meteo sulle home di CarWeb e CarWebWide (sempre mostrati in Modalità diretta).
* **Android Auto dentro CarWeb (novità 3.1, sperimentale, spento di serie):** in modalità diretta CarWeb può aprire il vero Android Auto e
  fargli da autoradio, così le app di terzi pensate per l'auto compaiono senza installarle con KingInstaller (con le «Origini sconosciute» di
  Android Auto attive, come al solito). Si accende in Impostazioni > Modalità diretta, si avvia il server dell'head unit di Android Auto e si
  apre la tessera Android Auto nella home.
  <p>
    <img src="assets/direct-home.jpg" alt="La home di CarWeb in modalità diretta, accanto alla barra e alla mappa di Android Auto" width="99%">
    <img src="assets/direct-android-auto.jpg" alt="Android Auto aperto in una scheda di CarWeb" width="49%">
    <img src="assets/direct-apps.jpg" alt="YouTube accanto all'app Google Maps del telefono" width="49%">
    <img src="assets/direct-screensaver.jpg" alt="Il salvaschermo di CarWeb: acquario con ora e meteo" width="49%">
    <img src="assets/direct-screensaver-2.jpg" alt="Il salvaschermo di CarWeb: casa di Natale con ora e meteo" width="49%">
    <img src="assets/direct-home-music.jpg" alt="La home di CarWeb con la barra della musica in riproduzione (titolo, artista, app e controlli) sopra i tasti in basso" width="49%">
    <img src="assets/direct-screensaver-music.jpg" alt="Il salvaschermo di CarWeb con ora, data, il brano che suona sul telefono e meteo" width="49%">
    <br><em>Modalità diretta: la home di CarWeb, Android Auto in una scheda, una pagina accanto a un'app del telefono, il salvaschermo, e la barra della musica in riproduzione (qualunque app del telefono, con i controlli) che il salvaschermo può mostrare (opzionale).</em>
  </p>
* **Sempre nella 3.1:** picture-in-picture da telefono (su YouTube anche direttamente dal lettore); i pezzi di SponsorBlock colorati sulla
  barra di avanzamento di YouTube; la guida TV con il programma in onda e quello successivo (dati di free-epg.de o della guida della tua
  lista); le notifiche dei messaggi sopra qualsiasi app in Android Auto, con risposta a voce; «Invia al cockpit» per i video, nelle auto che
  offrono il quadro strumenti (sperimentale, solo con la Modalità passeggero: il quadro è davanti a chi guida, non usarlo in movimento); la
  sidebar adattata alla nuova grafica di Android Auto; la riproduzione che riprende quando l'auto si ricollega; manopola, frecce e touchpad
  per le auto senza schermo da toccare, e il telefono come trackpad.
  <p>
    <img src="assets/cockpit-1.jpg" alt="Un video nel quadro strumenti tra i due indicatori" width="49%">
    <img src="assets/cockpit-2.jpg" alt="Un video a tutto quadro strumenti in un'auto ferma" width="49%">
    <img src="assets/cockpit-3.jpg" alt="CarWebWide sullo schermo dell'auto con la barra che comanda il video sul quadro" width="99%">
    <br><em>«Invia al cockpit»: un video sul quadro strumenti, comandato dalla barra sullo schermo dell'auto.</em>
  </p>
* **Novità (novità 2.8):** la prima volta che apri l'app dopo un aggiornamento un riquadro elenca cosa è cambiato; Impostazioni > Novità lo mostra di nuovo.
* **Una pagina di impostazioni per CarWeb e CarWebWide (novità 2.8):** la stessa pagina, con sezioni che si aprono e si chiudono, sul telefono, in auto
  e su CarWebWide (l'ingranaggio nel menu laterale, o il tasto nella home). Quello che solo il telefono può fare (file, indirizzi e password,
  backup) lo dice in auto. Desktop o mobile si sceglie per sito (l'icona nel dock, nella barra delle schede e nel menu) e lo zoom di un sito sta
  nel suo preferito; l'interruttore generale «Modalità desktop» non c'è più (se lo avevi acceso, i tuoi preferiti lo tengono).
* **La home di CarWebWide come quella di CarWeb (novità 2.8):** stessi colori dell'app (tema automatico o forzato, colori del telefono), stessa
  disposizione (titolo, microfono, ricerca e matita in alto, Riprendi e Impostazioni in basso), e con la matita aggiungi, cambi, sposti ed
  elimini i preferiti anche dall'auto: le modifiche sono la stessa lista di CarWeb.
* **Scrittura e voce:** tastiera o microfono per i campi di testo, ricerca vocale anche su YouTube.
* **Siti della rete di casa:** i siti con certificato autofirmato o non valido (Home
  Assistant, Proxmox, proxy di casa) si aprono con "Continua comunque" e la scelta resta ricordata per quel
  sito e quel certificato; permesso rete locale su Android 17.
* **File per le pagine web:** scelta di file e cartelle senza permessi di archiviazione.
* **Posizione per i siti web (facoltativa):** Google Maps e gli altri siti nel browser possono vedere dove sei.
* **Permessi dei siti:** microfono, posizione e, in auto, i file scelti sul telefono arrivano a un
  sito solo dopo che lo ha chiesto: "Consenti sempre", "Solo questa volta" o "Non consentire". Le scelte sono in
  Impostazioni > Pagine Web, dove si tolgono una per una o tutte insieme (Cancella dati).
* **Modalità passeggero:** sullo schermo dell'auto l'app funziona solo da fermo (se l'auto si
  muove lo dice Android Auto); audio, player di Android Auto e comandi vocali continuano a funzionare. Con
  *Modalità passeggero* (una sezione delle Impostazioni, sul telefono o in auto da fermo) funziona anche in movimento, e con *Tastiera passeggero*, una
  tastiera dell'app (QWERTY, e con 🌐 AZERTY, QWERTZ, russa o araba per quelle lingue; numeri e simboli, lettere
  accentate), si scrive anche in movimento, nelle due app. Solo per i passeggeri: chi guida non deve usarle.
  L'avvertenza appare come sovrapposizione nelle Impostazioni e la schermata bloccata spiega dove attivare
  le opzioni passeggero.
* **E poi:** meteo sul player di Android Auto quando non suona nulla (solo in auto), pausa
  con la retromarcia, 11 lingue, condivisione del log dalle Impostazioni (tieni premuto il logo GitHub),
  aggiornamenti tramite KingInstaller.

## Mirroring (senza Shizuku)

Novità 3.0. Senza Shizuku, «Altre App» mostra sullo schermo dell'auto lo schermo del telefono: l'app toccata si apre davvero sul
telefono e l'auto la rispecchia. Android chiede una volta il consenso a condividere lo schermo, valido per ogni app aperta dopo.
Una barra laterale offre recenti, indietro, home, ruota e abbassa lo schermo del telefono, e un video a schermo intero sul
telefono segue.

Per toccare il telefono dall'auto (e per recenti, indietro e home) va attivato il servizio di **Accessibilità** **Mirroring di
CarWeb**; senza, il mirroring è di sola visione. Tocca e scorre al posto tuo e non legge quello che c'è sullo schermo.

### Come attivare l'Accessibilità

Siccome CarWeb si installa da un APK, Android può mostrare la voce in grigio («impostazioni con restrizioni»). Le immagini vengono
da un Pixel; su altri telefoni nomi e posizioni possono cambiare.

1. In **Impostazioni > Accessibilità** del telefono tocca **Mirroring di CarWeb** (in grigio).
2. Android dice che l'accesso è stato negato: tocca **Chiudi**.
3. Nella schermata Home tieni premuta l'icona di CarWeb e tocca **ⓘ** (Informazioni app).
4. Tocca il menu **⋮** in alto a destra.
5. Scegli **Consenti impostazioni con limitazioni** (Android può chiedere PIN o impronta).
6. Un messaggio conferma che le impostazioni con limitazioni sono consentite.
7. Torna in **Accessibilità** e tocca **Mirroring di CarWeb**.
8. Attiva **Usa Mirroring di CarWeb**.
9. Tocca **Consenti**.
10. Fatto: l'interruttore è acceso.

Se la voce non è in grigio, parti dal passo 7. Android spegne da solo questo permesso ogni volta che l'app viene chiusa del tutto
o aggiornata: se il tocco o la barra laterale smettono di rispondere, riaccendilo.

<img src="assets/accessibility-setup.gif" alt="I dieci passaggi per attivare il servizio di Accessibilità di CarWeb" width="320">

## Comandi vocali

Dì quello che vuoi invece di scriverlo.

**Come avviare l'ascolto**

* **CarWeb:** il pulsante 🎤 nella barra delle schede (a sinistra dello scudo), nel menu di navigazione
  rotondo e accanto alla ricerca nella pagina iniziale.
* **CarWebWide (Widescreen):** il pulsante 🎤 nel menu laterale (accendilo in Impostazioni > Tasti della sidebar se l'hai nascosto).
* **Player di Android Auto:** in auto, quando il player "CarWeb Media" mostra il meteo, ha un tasto 🎤 che funziona
  anche quando non ha ancora suonato niente (con una pagina che suona il player tiene i suoi tasti: usa il doppio
  tocco). Con "Il tocco sul player apre CarWeb" attiva, questo 🎤 e il doppio tocco usano CarWeb (CarWebWide quando
  sta suonando lei), come il tocco sul player.
* **Volante:** un doppio tocco veloce su ⏮ (indietro) apre il microfono dell'app aperta (CarWeb o
  Widescreen, anche in secondo piano). Serve il player di Android Auto attivo nelle impostazioni, e funziona
  dopo che in CarWeb ha suonato qualcosa (anche se poi l'hai messo in pausa): Android manda i tasti
  multimediali all'ultima app che ha riprodotto audio, non alla scheda mostrata da Android Auto, e la scheda
  del meteo apposta non riproduce niente per non togliere l'audio alla radio. Se suonano la radio dell'auto o
  un'altra app, i tasti vanno a loro (per esempio la radio cambia stazione). Un tocco singolo resta
  "indietro", dopo un attimo di attesa.
* Durante l'ascolto il player di Android Auto mostra "🎤 In ascolto…" con le parole capite fin lì.
* I comandi funzionano anche con l'app dietro: quelli del player ("pausa", "prossimo"…) restano in secondo
  piano, gli altri riportano l'app in primo piano per mostrare e far partire quello che hai chiesto.

La prima volta consenti il microfono sul telefono: lo schermo dell'auto non può mostrare la richiesta.

**Cosa puoi dire** (esempi: i comandi si capiscono in tutte le 11 lingue dell'app, qualunque sia la lingua
impostata)

| Frase | Cosa succede |
|---|---|
| "metti *canzone* su YouTube", "metti *canzone* su YouTube Music" | cerca e fa partire il primo risultato |
| "metti *canzone*" | lo stesso, su YouTube Music se è aperto, altrimenti su YouTube |
| "cerca *qualcosa* su YouTube" | risultati di YouTube |
| "cerca *scarpe* su Amazon", "cerca su Google Maps *pizzeria*" | la ricerca del sito: Amazon ed eBay del tuo paese, Wikipedia nella tua lingua, Reddit, IMDb, Twitch, Netflix, Google Maps, Google News, Booking, Tripadvisor, Subito, GitHub, X, Facebook, TikTok, Pinterest, o un tuo preferito |
| "cerca *qualcosa*" | ricerca sul sito aperto (YouTube, YouTube Music) o col motore di ricerca |
| "cerca *qualcosa* su Google" | ricerca col motore di ricerca scelto |
| "apri *preferito*", "apri repubblica punto it" | apre un preferito (per nome o sito) o un indirizzo detto a voce |
| "indietro", "ricarica", "home" | navigazione della pagina |
| "pausa", "riprendi", "prossimo", "precedente", "prossimo canale", "stazione successiva" | il player di Android Auto |
| "metti *stazione* alla radio", "sintonizza *stazione*", "metti radio *nome*" | fa partire la stazione nella Radio di CarWeb Media, anche fuori dall'elenco del tuo Paese; "metti la radio" riprende l'ultima |
| "guarda *canale* in tv", "metti il canale *nome*", "guarda *canale*" | fa partire il canale nella TV di CarWeb Media, cercando in tutte le tue liste; "guarda la tv" riprende l'ultimo |
| "metti *canzone* dalla mia musica", "metti *canzone* su Media" | i tuoi file, per titolo, artista o cartella: un artista o una cartella fanno partire tutti i loro brani in ordine |
| "metti il podcast *nome*", "metti l'ultimo episodio di *nome*" | fa partire l'episodio più nuovo non finito nei Podcast di CarWeb Media (nei podcast a puntate il primo non finito); "prossimo episodio" passa al successivo |
| "cerca *qualcosa* alla radio", "… in tv", "… su Media", "cerca il podcast *nome*" | mostra i risultati in quella pagina senza far partire niente |
| "apri la radio", "apri la tv", "apri la mia musica", "apri i podcast" | apre la pagina |

Con Radio, TV o Media aperte, "metti …" e "cerca …" valgono per quella pagina, e basta dire un nome per farlo partire.
I nomi si capiscono come si dicono: "rai uno" trova "Rai 1 HD", "la sette" trova "La7". Un canale o una stazione tra i
preferiti ha la precedenza. Se "metti radio …" o "guarda …" non trovano niente, la frase va su YouTube come sempre.

Tutto il resto viene cercato sul sito aperto o col motore di ricerca.

**Assistente Google e Gemini:** l'app accetta la ricerca vocale standard dei player di Android ("Ok Google,
metti *canzone* su CarWeb"), quella che usava il vecchio Assistente Google. Gemini, che lo ha sostituito anche in
auto, non manda queste richieste a CarWeb (provato in auto: non arrivano né ad Android Auto né all'app, nemmeno
con CarWeb tra le app media di Android Auto): usa il pulsante 🎤 o il doppio tocco su ⏮. "Ok Google, apri CarWeb"
apre CarWebWide, oppure CarWeb quando è attiva "Il tocco sul player apre CarWeb" (CarWebWide resta aperta
nell'area della mappa: Gemini apre sempre prima lei).

## Sviluppo "Gemini-Powered"

Sarò onesto: le mie conoscenze di programmazione sono... chiamiamole "di base". Questo progetto
esiste solo grazie alle infinite discussioni con Gemini. Abbiamo passato ore in un loop infinito di:

1. Aggiustare una cosa.
2. Romperne altre tre.
3. Litigare sul perché si fosse rotto tutto.
4. Finalmente farlo funzionare.

Dalla versione 2.3 alle discussioni si è aggiunto anche **Claude** (Anthropic), tramite Claude Code: il
player di Android Auto con più schede, CarWeb Media, le correzioni del layout Widescreen e tanta caccia ai bug
sono nati da quelle sessioni.

## Disclaimer & Compatibilità

* **Ci sono dei bug:** Aspettatevi qualche sorpresa qua e là. È un work in progress!
* **Contenuti protetti (DRM):** la WebView di Android offre solo Widevine L3, il livello di protezione software. I siti che per i loro contenuti richiedono il livello hardware (Widevine L1), come spesso fanno le dirette sportive e i servizi di film e serie a pagamento, non possono funzionare: è un limite tecnico della WebView di Android, non dell'app. I contenuti protetti a livello L3, come la musica di Spotify, si riproducono normalmente.
* **Visibilità su Android Auto:** L'app al momento si vede solo se utilizzi un dispositivo di "sblocco" tipo **AAWireless**, una soluzione open source come [aa-proxy-rs](https://github.com/aa-proxy/aa-proxy-rs) (installabile su Raspberry Pi o simili, che tra le sue funzioni include lo sblocco delle app), o se viene installata con [KingInstaller](https://github.com/fcaronte/KingInstaller/releases) (per bypassare le restrizioni del Play Store).
* **Installa e aggiorna sempre con KingInstaller:** apri KingInstaller e seleziona l'APK da lì, anche per gli aggiornamenti (quello dall'app passa già da lì). Aprendolo dal browser o dal gestore file l'app non compare in Android Auto e Play Protect può bloccarla. L'unica eccezione è chi usa **solo la modalità diretta**, a cui basta l'installazione normale (se Play Protect la blocca, usare KingInstaller).
* **Installazione «bloccata» da Chrome o da altre app:** Google ha iniziato a bloccare l'installazione degli APK aperti da Chrome o da altre app quando dichiarano permessi delicati, come l'accessibilità. In CarWeb questi permessi sono **facoltativi** (l'accessibilità serve solo al mirroring senza Shizuku, l'accesso alle notifiche solo ai messaggi): niente si attiva se non lo fai tu. Per risolvere, non aprire l'APK dal browser: apri KingInstaller, **seleziona l'APK da dentro KingInstaller** e installa da lì. Poi funziona normalmente.
* **Compatibilità & Installazione tramite KingInstaller:**
  * **Samsung & Pixel:** Funziona direttamente senza necessità di Shizuku.
  * **Altri dispositivi:** Funziona tramite l'integrazione con Shizuku in KingInstaller.
  * **Xiaomi / POCO / Redmi:** Funziona senza problemi. Non è certo se serva o no Shizuku in KingInstaller: provare entrambi i modi.
  * **Vivo:** Le segnalazioni dicono che non funziona. Non testato dall'autore.
  * **Modalità diretta (beta):** non usa KingInstaller né lo "sblocco" di Android Auto, perché prende il posto di Android Auto e parla da sola con l'autoradio: dovrebbe funzionare su qualunque telefono, Vivo compreso (non ancora provata su queste marche), con l'app installata nel modo normale. **Con Shizuku** il suono e le app del telefono sullo schermo dell'auto funzionano da soli; **senza Shizuku** il suono arriva comunque in auto con la condivisione dello schermo di Android (da confermare sul telefono a ogni collegamento) — pensato soprattutto per chi ha problemi con KingInstaller o con Shizuku stesso. Le app del telefono sullo schermo dell'auto restano comunque legate a Shizuku.
* **Android 8.1 (stereo Android), sperimentale:** dalla 3.2 l'app si installa anche su Android 8.1. È offerto così com'è:
  non tutto funziona (sulle WebView vecchie mancano il blocco dei popup, SponsorBlock e Adatta / Riempi / Allunga sui
  siti), e l'app non verrà stravolta per supportarlo. Aggiorna prima **Android System WebView**; sullo stereo basta
  l'installazione normale.
* **Importante:** Ricordarsi di abilitare le **"Origini sconosciute"** nelle impostazioni sviluppatore di Android Auto sul telefono.
* **Test:** Testata principalmente su **Samsung S24 Ultra**.

## Supporta il progetto

Se ti piace il progetto, puoi offrirmi un caffè per supportare le ore di sonno perse a scrivere questo codice a litigare con Gemini e Claude 😂:
* **[Donate via PayPal](https://www.paypal.com/paypalme/FCaronte/4)**
* **[Buy Me a Coffee](http://buymeacoffee.com/fcaronte)**

## Crediti e licenze di terzi

* **[AARE](https://github.com/prototux/AARE)** di prototux (GPL-3.0-or-later): la «modalità diretta» di CarWeb è ispirata a lui e usa il
  suo lavoro. Il modulo `aap/` (il protocollo di Android Auto lato telefono) è copiato da AARE (commit
  `04030d190b28b90d130eeb1f62296289e3654ca1`, vedi [aap/NOTICE.md](aap/NOTICE.md)), e il collegamento wireless, il trasporto USB e
  i controlli sui certificati in `browser/src/main/java/com/fcaronte/aabrowser/direct/` sono adattati dall'app di AARE, con il credito
  in ogni file. Grazie all'autore e a chi contribuisce.
* **[aasdk](https://github.com/opencardev/aasdk)** di f1x.studio e della comunità OpenCarDev (GPL-3.0-or-later): le definizioni dei
  messaggi del protocollo usate dal modulo `aap/`.
* **[iscle/android-auto-certificates](https://github.com/iscle/android-auto-certificates)**: il repository pubblico da cui l'app
  scarica il certificato del telefono di Android Auto, quando si accende la modalità diretta senza certificato (e da cui lo
  rinnova). Se il repository sparisse, certificato e chiave si possono importare a mano (Impostazioni > Modalità diretta >
  «Avanzate e prove»). Niente di quello che contiene è incluso nell'app.
* **[aasdk](https://github.com/opencardev/aasdk), cartella `cert/`**: «Android Auto dentro CarWeb» (spento di serie) scarica da
  lì il certificato e la chiave privata dell'autoradio di un costruttore (JVC Kenwood), solo dopo che l'utente ha accettato
  l'avviso. Si possono anche importare a mano. Non sono di CarWeb e niente di loro è nell'app o in questo repository.
* Idee di **AnyAuto** (GPL-3.0) per le app del telefono su un display virtuale: il codice è stato riscritto, non copiato.
* Idea e approccio di **[yt-auto](https://github.com/begati/yt-auto)** di Evandro Begati (GPL-3.0) per la scheda della svolta: leggere la notifica fissa di navigazione di Maps e Waze (titolo, testo, icona grande) per mostrare la prossima svolta in un angolo. Il codice è stato scritto da zero, non copiato (confrontato con il suo sorgente il 22/12/2026).
* [Shizuku](https://github.com/RikkaApps/Shizuku-API), [hls.js](https://github.com/video-dev/hls.js) e
  [mpegts.js](https://github.com/xqq/mpegts.js) (Apache 2.0, licenze negli asset dell'app).

CarWeb non è affiliato né approvato da Google. Android Auto è un marchio di Google LLC.

## Licenza

Questo progetto è distribuito sotto licenza **GNU General Public License v3.0 o successiva** (GPL-3.0-or-later) - vedi il file [LICENSE](LICENSE) per i dettagli. Le versioni fino alla 2.9 sono state rilasciate con licenza MIT; quella concessione resta valida per quelle versioni.