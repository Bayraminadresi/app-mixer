<p align="center"><img src="docs/logo.svg" width="120" alt="App Mixer logo"></p>

<h1 align="center">App Mixer</h1>

<p align="center"><b>Set a separate volume for every app on your Android phone. No root.</b></p>

<p align="center"><a href="https://github.com/Bayraminadresi/app-mixer/releases/latest/download/AppMixer-arm64-v8a.apk"><b>⬇ Download AppMixer-arm64-v8a.apk</b></a><br>Android 9+ · 17 MB</p>

---

Android has one volume for all media. When two apps play at once, say a meeting and a video, you cannot turn one down and the other up. App Mixer adds a volume slider to each app that is playing sound.

## What you can do

- **A slider for every app that plays sound**, from 0% to 200%, plus a mute button. The list keeps its order, and each app's volume is remembered.
- **A volume panel on the volume keys** (optional): it looks like the Nothing OS panel, with a slider for each playing app next to the media slider. The icon of the open app is on top. **>** opens ring, notification, alarm and call volume. During calls and on the lock screen the keys work as usual.
- **Guided setup**: when you turn the mixer on, it asks you to turn on the volume panel in Accessibility, takes you there, and starts by itself when you come back. If the switch is grey, open App info for App Mixer, tap ⋮ and choose *Allow restricted settings* (Android 13+ asks this for apps installed outside the Play Store).
- **Earpiece warning**: when a call or meeting app sends all sound to the earpiece, the app tells you to tap that app's speaker button. Android does not let other apps change this.
- **Runs only when you want it**: the mixer starts when you turn it on and turns itself off after 10 minutes with no sound, or with *Stop* in its notification. When it is off, nothing runs in the background.
- English and Turkish. A short tour on first start.

## Full mode (one command, once)

Without setup, App Mixer finds music players that announce their sound (Spotify, VLC, Poweramp and others). To find **every** app (YouTube, browsers, meetings, games), connect the phone to a computer with a USB cable once and run:

```
adb shell pm grant io.github.bayraminadresi.app_mixer android.permission.DUMP
```

Wireless debugging is not needed, and the permission stays after restarts. It lets the app read Android's list of what is playing.

## How it works

App Mixer attaches Android's own audio effect (DynamicsProcessing) to each app's sound and changes its gain. A limiter keeps volumes above 100% from distorting. Some games use a low-latency audio path that effects cannot reach; such apps show *Could not attach*.

## Privacy

- **No internet access.** The app does not have Android's internet permission.
- The volume panel uses Accessibility only for the volume keys and to know which app is open. It does not read what is on the screen.
- **No account, no ads, no analytics, no trackers.**
- **Open source.** Anyone can check that the app does exactly what is described here.

License: MIT
