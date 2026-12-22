# Synkopa Sketch

An Android app that catches musical ideas. Hum, sing or play into the phone; the app hears whether it was a voice, a guitar or a piano, finds the tempo, key and notes or chords, and plays it back as a loop. Send it on as MIDI, audio, or a project for [Synkopa](https://github.com/miskibin/synkopa).

Everything runs on the phone. The app has no network permission.

<img src="docs/screens.png" width="800" alt="Recording, a found tune, found chords and fixing notes">

## What works

- Hold the button to record, or tap to start and tap to stop (up to 3 minutes)
- Finds the notes of a voice or a riff, and the chords of strummed guitar or piano (major and minor)
- Loops the recording itself, or the notes on Synkopa's grand piano, guitar, solo violin, or a violin or cello played pizzicato
- Tap a tempo first, if you like: a metronome counts you in, and its ticks are cut out of the recording
- Pulls a voice to the key it is closest to, or leaves the notes as sung; the key and the octave can be changed
- Corrections: what was recorded, tempo (also half and double), single chords, single notes. What the app is unsure about is marked
- Several takes of one idea; a list of ideas with search
- Sends MIDI, WAV, or a zip with a Synkopa project in which the recording and the notes line up

How well the detection does, and on what it was measured: [docs/detection.md](docs/detection.md).

## Build

Needs JDK 17 or newer and the Android SDK (platform 37.2).

```sh
./gradlew :app:installDebug                       # on a connected phone
./gradlew :app:assembleRelease -Pabi=arm64-v8a    # a small APK, signed with the local debug key
./gradlew :core:test :app:testDebugUnitTest       # tests; pictures of the screens go to app/build/screens
```

| Module | What is in it |
| --- | --- |
| `core` | Plain Kotlin: pitch, notes, chords, tempo, key, sampler, MIDI and project files. No Android |
| `app` | The Android app (Jetpack Compose) |
| `bench` | Scores `core` on public datasets |

## Licence

No licence has been chosen for this code yet. Models, sounds and fonts by others are listed in [THIRD_PARTY.md](THIRD_PARTY.md).
