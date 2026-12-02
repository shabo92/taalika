# Taalika – tabla & tanpura practice companion for Android

An original Android app for Hindustani classical practice: a tabla that plays the theka
of 15 taals, and a four-string tanpura, both tunable to any Sa.

All sounds are **synthesised on the device** (no recorded samples), so the app is tiny
and every key and fine-tuning setting is exact:

* **Tabla** – modal synthesis of the dayan's clustered near-harmonic modes (Na/Ta, Tin,
  Tun, Te, Ra) and the pitch-bending bayan (Ge, Ke): finger contact time sets brightness,
  a two-stage decay gives the percussive attack, and closed strokes choke the previous ring
  the way a hand does. Each stroke has several takes at two dynamics so repeats never sound
  identical, and the drums sit left/right in a small room reverb.
* **Tanpura** – additive synthesis with a moving band of harmonics that imitates the
  jawari's shimmering buzz; the two middle Sa strings are 3 cents apart for natural beating.

## Features

| | |
|---|---|
| Taals | Teentaal 16, Ektaal 12, Jhaptaal 10, Rupak 7, Keherwa 8, Dadra 6, Jhoomra 14, Tilwada 16, Deepchandi 14, Ada Chautaal 14, Chautaal 12, Sooltaal 10, Dhamar 14, Jat 16, Addha 16 |
| Tempo | 10 – 720 matras/min, ±1/±5 buttons (hold to repeat), logarithmic slider, tap tempo, laya name |
| Display | Theka grid with sam (X), khali (0) and tali marks; current matra highlighted; avartan counter |
| Pitch | Sa in any of 12 keys (tabla G3–F#4, tanpura one octave lower), fine tune ±50 cents |
| Tanpura | First string Pa / Ma / Ni / Komal Ni / Sa, adjustable pluck speed |
| Mix | Independent tabla & tanpura start/stop and volumes; settings are remembered |

Sample-accurate timing: the sequencer counts audio samples, not timers, so tempo stays
exact even at 700+ bpm. The beat display uses the audio hardware's playback timestamp,
so the highlighted matra matches what you hear rather than running ahead of it.

## Building

Requirements: Android Studio (or JDK 17 + Android SDK 34).

```bash
./gradlew assembleRelease      # → app/build/outputs/apk/release/app-release.apk
./gradlew installDebug         # install on a connected phone
```

Or push this folder to a GitHub repository: the included workflow
(`.github/workflows/build-apk.yml`) builds the APK and attaches it to each run
under **Actions → Build APK → Artifacts**.

The release build is signed with the debug key so it installs directly
(enable *Install unknown apps*). Use your own keystore before publishing to Google Play.

## Code layout

```
app/src/main/java/com/taalika/
  engine/   pure Kotlin – no Android imports, testable on a desktop JVM
    Taals.kt         taal definitions (theka, vibhags, sam/khali)
    TablaSynth.kt    stroke synthesis + bol → stroke mapping
    TanpuraSynth.kt  tanpura string synthesis and tunings
    TaalEngine.kt    sample-accurate sequencer and mixer
  ui/
    MainActivity.kt  controls
    BeatView.kt      theka grid
    AudioOutput.kt   AudioTrack streaming thread
```

Adding a taal is one line in `Taals.kt`, e.g.
`taal("Dadra", "X 0", "Dha Dhi Na | Dha Ti Na", 160)` – matras are separated by spaces,
vibhags by `|`, and strokes inside one matra by `.` (`Ti.Ra.Ki.Ta`).
