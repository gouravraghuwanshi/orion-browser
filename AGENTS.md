# Orion browser (formerly "Ember"; code package still app.ember.browser)

Lightweight Android browser: System WebView + Brave's adblock-rust (via JNI). Kotlin, plain Android
Views (no AppCompat/Compose) to keep the APK small (~2.7 MB arm64). minSdk 26, targetSdk 35.

## Status
- UI is a **deliberate placeholder**. The owner has their own UI plans (warm & friendly, gesture-only
  "command pill", widget-style home screen). Don't polish the current UI; keep logic separate from views.
- Done: tabs (restore on restart), address bar + suggestions, search engines, downloads (DownloadManager,
  blob:/data:), history/bookmarks (HTML import/export), incognito (WebView MULTI_PROFILE when available),
  site permissions, file upload, fullscreen video + PiP, long-press menu, find in page, desktop mode per
  site, popup blocking, default-browser intents, adblock network + cosmetic filtering, per-site adblock toggle.
- Approved UI direction: "Ember Island" — prototype in ~/artifacts/general/ember-island-prototype.html.
  Default theme: minimal white (Settings → Appearance: island style + accent). Slim solid (no glass) bottom capsule, no side buttons (Android edge swipe = back), thin ( ) brackets
  either side as tab-swipe hints, no ad-count in the island (shield via commands), shrinks to a tiny
  capsule while reading, morphs for media / download / permission / find / flash, swipe up = Samsung
  Wallet-style stacked tab cards (tap to lift, swipe sideways to close).
- Feature roadmap (agreed): stage 2 = scriptlets/resources, element zapper, cookie banners, YouTube;
  stage 3 = userscripts, per-site memory, force dark, reader mode, translate, PDF, commands, data saver;
  stage 4 = widget home + Android home-screen widgets, themes, backup. No sync.

## Layout
- `rust/adblock-jni/` – JNI bridge (`Java_app_ember_browser_adblock_AdblockNative_*`). Uses adblock 0.13
  with default features off (no "single-thread") so the Engine is Sync; a compile-time assert checks it.
- `app/src/main/java/app/ember/browser/`
  - `BrowserActivity.kt` – tabs, WebViewClient/ChromeClient, bar, menus, permissions, back handling
  - `adblock/Adblock.kt` – list download/compile/cache (`filesDir/adblock/engine-v1.dat`), request-type
    inference, `intercept()`, JS bridge `__emberAb` for cosmetic rules
  - `assets/cosmetic.js` – document-start script: hide selectors + MutationObserver for generic class/id rules
  - `assets/media.js` – reports play/pause to the island (`__emberMedia`), `__emberToggleMedia()` to control
  - `ui/Island.kt` – the Ember Island (faces: IDLE, MINI, MEDIA, DOWNLOAD, FLASH, ASK, FIND, ADDRESS, SHIELD),
    gestures, ( ) brackets, loading border. All prompts/toasts go through `island.ask` / `island.flash`.
  - `ui/Wallet.kt` – Samsung-Wallet-style tab cards; `ui/Motion.kt` – `View.spring()` + `Haptics`
  - `Downloads.kt`, `Suggestions.kt`, `Tab.kt` (Tab + UrlUtil), `data/Db.kt`, `data/Prefs.kt`, `ui/*`

## Build (on the phone, see ~/android-sdk/BUILD-NOTES.md)
- `./build.sh` – Rust for arm64/armv7/x86_64 + `assembleRelease` (R8, signed with debug key)
- `./build.sh --skip-rust` when only Kotlin changed; `./build.sh --skip-rust debug` for a debug build
- Output: `app/build/outputs/apk/release/app-arm64-v8a-release.apk` → install with `saturn-install <apk>`
- Gradle and cargo must run inside Alpine (`linux`), with `. ~/android-env.sh` (Java needs the LD_PRELOAD shim).
- `gradle.properties` must keep `android.aapt2FromMavenOverride` (Maven's aapt2 is x86 only).
- Bump `ENGINE_FORMAT` in Adblock.kt if the Rust engine serialization changes (old cache is then rebuilt).

## Gotchas
- WebView doesn't report resource types; `Adblock.requestType()` guesses from Accept header / extension.
- Main-frame requests are never blocked.
- Debug builds enable WebView remote debugging (chrome://inspect over adb).

## Installing & debugging on the phone (Shizuku)
- Silent install (no popup): `cat app/build/outputs/apk/release/app-arm64-v8a-release.apk | rish -c 'cat > /data/local/tmp/o.apk && pm install -r /data/local/tmp/o.apk; rm /data/local/tmp/o.apk'`
- Crash logs: `rish -c 'logcat -d -b crash'`; app logs: `rish -c 'logcat -d --pid=$(pidof app.ember.browser)'`
- `rish` = Shizuku shell wrapper ($PREFIX/bin/rish, files in ~/.rish). Shizuku must be running.

- On the phone, gradle needs `-Pandroid.aapt2FromMavenOverride=$HOME/android-sdk/build-tools/35.0.0/aapt2` (build.sh adds it; it's not in gradle.properties so the repo builds elsewhere).
- Passkeys: WebView's WEB_AUTHENTICATION_SUPPORT_FOR_BROWSER needs `CREDENTIAL_MANAGER_SET_ORIGIN` (declared in the manifest). If it isn't granted, WebView crashes the app on navigator.credentials — so it's only enabled when checkSelfPermission says granted.

## Releases & in-app updates
- Updater.kt checks `api.github.com/repos/gouravraghuwanshi/orion-browser/releases/latest`; the tag (`vX.Y.Z`) must be newer than versionName. It picks the asset whose name contains the CPU ABI (`orion-arm64-v8a.apk`), else `orion-universal.apk` — keep those asset names.
- Release = bump versionCode + versionName, build, `gh release create vX.Y.Z` with the three renamed APKs. Phones notice within ~12 h (JobScheduler, id 4201) and on app start (every 6 h).
- Test the background check now: `rish -c 'cmd jobscheduler run -f app.ember.browser 4201'` (Orion must have been opened once since install).
- Bottom-bar avoidance: SCROLL_JS samples elementsFromPoint along the bottom 50 px; a fixed/sticky ancestor with buttons → `__emberScroll.bar(heightCssPx)`. `updateLift()` springs the island up (translationY) by that height × webView.scale. Per-site override in Prefs.liftFor ("lift"/"nolift" host sets), toggled from quick actions.
- Debug trick: to run JS in the current tab from adb, temporarily add an intent extra handler that calls evaluateJavascript and logs the result (removed after use).
