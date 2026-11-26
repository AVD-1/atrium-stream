# Atrium Stream (Google TV)

A TV-first web browser with an Atrium-style home screen. Pin any site, your Jellyfin/Plex web UI,
or anything else, and open it with the remote.

## Build
1. Open this folder in Android Studio (File > Open). Let Gradle sync; accept if it offers to create the wrapper.
2. Build > Build App Bundle(s) / APK(s) > Build APK(s).
   Output: app/build/outputs/apk/debug/app-debug.apk

## Install on the TCL
1. Settings > System > About: click "Android TV OS build" 7 times to unlock Developer options.
2. Developer options: turn on USB debugging (and Network debugging if listed).
3. From the PC: adb connect <TV-IP>:5555, then adb install -r app-debug.apk
   Or put the APK on Google Drive and install it with the Downloader app.

## Home
- D-pad between tiles, OK opens. Long-press OK on a tile: rename, reorder, remove, pin.
- "Add site" tile: name + address. Local addresses like 192.168.1.20:8096 work as typed.
- Recent row: the first tile is "Continue", which returns to the open page without reloading.

## On a page
- D-pad moves the cursor, OK clicks. Push against a screen edge to scroll. CH+/CH- scrolls a page.
- Back: previous page, then Home.
- Hold Back (or Menu): control bar with Home, back, forward, reload, address, pin, cursor, desktop/mobile.
- Play/Pause, FF, Rewind control the page's video.
- Fullscreen video: OK play/pause, left/right seek 10 s, Back exits fullscreen.
- Pop-ups, new tabs and app-launch redirects are blocked.
- Self-signed HTTPS on a home server: you get a prompt to continue instead of a blank page.
