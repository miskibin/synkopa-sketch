# Synkopa Sketch

An Android app for the voice. Find the key by humming or by playing it a song, sing, and hear yourself in tune at once. Send the tuned vocal on as audio, the melody as MIDI, or both as a project for [Synkopa](https://github.com/miskibin/synkopa).

Everything runs on the phone. The app has no network permission.

<img src="docs/screens.png" width="800" alt="The first screen, a found key, a tuned take and choosing a key">

## What works

- Finds the key, and whether it is minor or major, from a hum or a whole song played to the phone, up to 3 minutes. It shows its best guess all along, says when it is sure, and gives two more to choose from. A key can also be picked by name
- Hold the button to record, or tap to start and tap to stop (up to 3 minutes)
- Tunes the voice to the key with Synkopa's Pitch Correct: as sung, natural, strong or robot. Key and strength can be changed afterwards; the recording itself is never touched
- Writes down the melody, and plays it on Synkopa's grand piano if you want to check it. The chords of a strummed guitar or a piano too (major and minor)
- Tap a tempo on the metronome first, if you like: it starts 3 seconds after the last tap, counts you in with the first note of the key, and is taken out of the recording again, so headphones are not needed
- Corrections: what was recorded, tempo, single chords, single notes. What the app is unsure about is marked
- Several takes of one idea; a list of ideas with search
- Sends the tuned vocal, the recording, MIDI, or a zip with a Synkopa project: the recording as it was sung with Pitch Correct on it, to go on with, and the notes lined up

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
| `core` | Plain Kotlin: key, pitch, tuning, notes, chords, tempo, piano, MIDI and project files. No Android |
| `app` | The Android app (Jetpack Compose) |
| `bench` | Scores `core` on public datasets |

## Licence

No licence has been chosen for this code yet. Models, sounds and fonts by others are listed in [THIRD_PARTY.md](THIRD_PARTY.md).
