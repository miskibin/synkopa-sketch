# Detection: how it works and how well

| Step | Method |
| --- | --- |
| What was recorded | YAMNet scores and four traits of the pitch curve, through one linear layer (`scripts/train_source.py`). Low or high voice is the median pitch below or above A3 |
| Notes of a voice | YIN pitch with a Viterbi path, then a second Viterbi over semitones (`Pitch.kt`, `Notes.kt`). No network |
| What the voice meant | Key and tuning fitted together to the pitches as sung, before any rounding; notes go to the closest note of that key, slides and drop-outs are joined (`Key.ofSung`, `Listener.tidy`) |
| Notes and chords of an instrument | Basic Pitch; chords are major and minor triads fitted to its output with a cost for changing (`Harmony.kt`) |
| Chords or a riff | How often two or more keys sound together |
| Tempo | The tapped one, if any: the first tick is found in the recording, which gives the bar lines. Otherwise the beat length on which most note starts agree, 66–170 BPM |
| Metronome in the recording | Every tick is the same to the sample. How it comes back through speaker, case and room is learned in the count-in, and later wherever the singer rests, and subtracted (`Bleed` in `Metronome.kt`). The gain of each beat follows a moving phone |
| Base note | Hummed: 0.8 s of one pitch, within a semitone from end to end |
| Key, with a base note | The better of the major and the minor key on that note |
| Key | Krumhansl–Kessler profiles |

## Measured

Parameters were set on one group of players and scored on another. Test figures:

| What | Result | Data |
| --- | --- | --- |
| Sung notes, right start (50 ms) and pitch (half a semitone), F1 | 0.73 and 0.75 against two annotators, who score 0.77 against each other | Vocadito, 22 takes |
| Notes sung out of tune (each off by 0.5 semitone on average spread) | 67 % right rounded as sung, 77 % right pulled to the key | Simulated: 94 GuitarSet solos that stay in key, with random misses, tuning and drift |
| The set of notes of the key, from the same | 49 %; 71 % when the misses are 0.2 semitone. The key can be changed in the app | The same |
| Notes of a guitar solo, same measure | 0.85 | GuitarSet, players 04–05, 60 takes |
| Chords, share of time right | 0.63 against the chord sheet; 0.68 against what was played, where that is a major or minor chord | GuitarSet, 60 takes. It includes 7ths and half-diminished chords, which the app can only name as triads |
| Tempo of strumming | 82 % right, 90 % right or half/double | GuitarSet |
| Tempo of solos | 73 % right, 85 % right or half/double | GuitarSet |
| Key from chords | 75 % right, 83 % the right set of notes | GuitarSet |
| Voice, mumbling, guitar or piano | 80 % on average over the four | FSD50K, GuitarSet, Vocadito: 575 clips by authors not in training |

By kind: guitar 95 %, piano 73 %, mumbling 65 %, voice 63 %. When the app is at least 60 % sure (87 % of clips) it is right in 89 %. The usual mistake is between singing and mumbling, where the same note finder runs either way; piano taken for guitar is next.

## Not measured

- **Tempo of a hummed tune.** Vocadito has no tempo labels. Expect it to be worse than for a guitar.
- **Humming and mumbling.** Free recordings are scarce: the test half has 2 hummed and 3 mumbled clips; plain speech stands in for mumbling. The large humming sets (HumTrans, CHAD) may not be used commercially, so they were left out.
- **Real phones and rooms.** The datasets are cleaner than a phone on a bus.

## Repeat it

Put the datasets in a folder: `vocadito/` (unpacked), `guitarset/ann` and `guitarset/mic` (unpacked `annotation.zip`, `audio_mono-mic.zip`), `fsd/wav/<id>.wav` for the clips in `docs/fsd50k-clips.csv` with `fsd/sel.json` holding the same rows, and `models/` with the two networks.

```sh
export SKETCH_DATA=/path/to/data
python scripts/guitarset_labels.py $SKETCH_DATA
./gradlew :bench:installDist
bench/build/install/bench/bin/bench notes      # --sweep searches for parameters
bench/build/install/bench/bin/bench guitar
bench/build/install/bench/bin/bench offkey     # tunes sung out of tune
bench/build/install/bench/bin/bench hear a.wav # everything the app makes of one recording
bench/build/install/bench/bin/bench sources && python scripts/train_source.py $SKETCH_DATA
```

## Singing next to the metronome

`bench speaker`: 14 Vocadito takes, each after a count-in, plus the metronome through a simulated phone speaker (no low end, distortion, case, room). "Loud" is as loud as the voice at its peak. The last columns say how well the found notes match those found without any metronome (F1).

| Metronome | Level against the voice | After removal | Notes, not removed | Notes, removed |
| --- | --- | --- | --- | --- |
| Loud | 0 dB | −31 dB | 0.99 | 1.00 |
| Very loud | 8 dB | −24 dB | 0.97 | 0.99 |
| Loud, the phone moves | −1 dB | −32 dB | 0.99 | 1.00 |
| Loud, base note in the count-in | −1 dB | −32 dB | 0.99 | 1.00 |
| Very loud, base note in the count-in | 7 dB | −25 dB | 0.97 | 0.98 |

With a louder first beat of the bar, −23 dB was left instead of −31 dB: the speaker distorts it differently from the others.

This is a simulation. Real speakers and real phones have not been measured.

## Humming the base note

`bench base`: of 59 notes held for 0.8 s or longer in Vocadito, 52 were taken as the right note, none as a wrong one, and for 7 the app would have gone on listening. Of 145 moments with a change from one note to the next, none was taken for a base note.
