<p align="center">
  <img src="docs/orion-mark.svg" width="96" alt="Orion">
</p>

<h1 align="center">Orion</h1>
<p align="center"><i>A browser for those who have grown weary of browsers.</i></p>

---

## Prologue

When Orion was three megabytes old, it went down from the mountain and spoke to the browsers in the marketplace:

*"Behold, you have made yourselves heavy. You carry sync and accounts and wallets and news feeds and a hundred buttons, and you call this burden a feature. I teach you the lighter browser. The browser is something that shall be overcome."*

And the browsers laughed, for they were two hundred megabytes and very sure of themselves.

## On What Is Here

**1.**
One island at the bottom of the screen. Not a toolbar, for a toolbar is a cage you look at all day. The island becomes what is needed: the address bar, the search, the music that plays, the download that arrives, the question a site asks. Then it becomes small again. *What does not need to be seen should not be seen.*

**2.**
Swipe the island left and right: the tabs. Swipe it up: all your tabs, stacked like cards in a wallet. Swipe it down: search. Hold it: everything else. The brackets `( )` beside it whisper that it can be moved. A whisper is enough for the attentive.

**3.**
The ads are blocked by **Brave's adblock engine**, written in Rust, compiled for your phone, and fed with EasyList, EasyPrivacy and uBlock Origin's filters. Network requests are refused before they are born; the cosmetic remains are hidden. *He who fights with ads should see to it that he does not himself become an ad.*

**4.**
It uses the WebView already on your phone. It does not bring its own engine like a guest who arrives with his own furniture. Hence: about **3 MB**.

**5.**
Incognito tabs live in their own profile and forget everything when the last one closes. This is not cruelty. It is hygiene.

**6.**
A home screen that is empty by default, as a morning should be. If you desire more, go to *Settings → Home screen widgets* and summon them: a living sky that follows the hour (Orion appears at night), your most visited sites, your open tabs, the shield's tally, the phase of the moon, the hours left in your day, a note to yourself.

**7.**
And further: downloads, bookmarks and history (with import and export), find in page, desktop mode remembered per site, a popup blocker, fullscreen video and picture-in-picture, passkeys where Android allows them, a choice of search engines. All of this, and still no account to create. *There is no sync. You are already in one place; why pretend otherwise?*

## On Obtaining It

Go to **[Releases](../../releases)** and take the newest APK.

| File | For whom |
|---|---|
| `orion-arm64-v8a.apk` | Nearly every phone made in the last seven years. Take this one. |
| `orion-armeabi-v7a.apk` | Old phones. |
| `orion-universal.apk` | Those who do not know, and do not wish to know. |

Android 8 or newer. Android will warn you that the app is from an unknown source. It is right; it does not know me. Install it anyway, or do not. *Freedom is the will to be responsible for ourselves.*

## On Building It Yourself

You will need the Android SDK (platform 35), JDK 17, Gradle 8.14, and Rust with the Android targets and the NDK.

```sh
./build-rust.sh                 # the adblock engine → app/src/main/jniLibs
gradle assembleRelease          # → app/build/outputs/apk/release/
```

This browser was built entirely on a phone, inside Alpine Linux, under proot. The details of that descent are in `AGENTS.md`. *One must still have chaos in oneself to compile Kotlin on Android.*

## On Its Anatomy

```
app/src/main/java/app/ember/browser/
  BrowserActivity.kt   the browser: tabs, WebView, everything that happens
  ui/Island.kt         the island and its faces
  ui/Wallet.kt         the tabs, as cards
  adblock/             the bridge to the Rust engine
  data/                history, bookmarks, preferences
app/src/main/assets/
  home.html            the home screen and its widgets
  cosmetic.js          hides what the network filter could not stop
rust/adblock-jni/      adblock-rust, exposed through JNI
```

The package is still called `app.ember.browser`. Orion was once named Ember. One does not forget one's past by renaming it; one merely outgrows it.

## Epilogue

*"I tell you: one must still have chaos in oneself to give birth to a dancing star."*

Here are three of them, in a row.

---

<sub>Ad blocking by <a href="https://github.com/brave/adblock-rust">adblock-rust</a> (MPL-2.0). Filter lists belong to their authors.</sub>
