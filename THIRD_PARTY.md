# Third-party material

In the app:

| What | From | Licence |
| --- | --- | --- |
| `sounds/piano` | [Salamander Grand Piano V3](https://github.com/sfzinstruments/SalamanderGrandPiano) by Alexander Holm | [CC BY 3.0](https://creativecommons.org/licenses/by/3.0/) |
| `sounds/epiano` | Wurlitzer EP200 from [E-Pianos](https://github.com/sfzinstruments/GregSullivan.E-Pianos) by Greg Sullivan, mapped by kinwie | CC BY 3.0 |
| `sounds/guitar` | Höfner Club from [Black And Green Guitars](https://github.com/sfzinstruments/karoryfer.black-and-green-guitars) by Karoryfer Samples | [CC0 1.0](https://creativecommons.org/publicdomain/zero/1.0/) |
| `sounds/strings` | [VSCO 2 Community Edition](https://github.com/sgossner/VSCO-2-CE) by Versilian Studios | CC0 1.0 |
| `sounds/bass`, `sounds/room.wav` | Synkopa's own synthesizer (preset Melodic Bass) and reverb | |
| Concentus | [Java port](https://github.com/jaredmdobson/concentus) of the Opus codec | [BSD 3-clause](licenses/Opus-BSD.txt) |
| `models/nmp.onnx` | [Basic Pitch](https://github.com/spotify/basic-pitch), Copyright 2022 Spotify AB | [Apache 2.0](licenses/Apache-2.0.txt) |
| `models/yamnet.onnx` | [YAMNet](https://github.com/tensorflow/models/tree/master/research/audioset/yamnet) by Google, converted from the TensorFlow Lite model | Apache 2.0 |
| Geist and Geist Mono | [The Geist Project Authors](https://github.com/vercel/geist-font) | [SIL OFL 1.1](licenses/Geist-OFL.txt) |
| ONNX Runtime | [Microsoft](https://github.com/microsoft/onnxruntime) | MIT |
| AndroidX, Kotlin and its libraries | Google, JetBrains | Apache 2.0 |

The folders under `core/src/main/resources/sounds` are changed from the originals: Synkopa's engine played every third key, and the notes were shortened, evened out in level and compressed (`scripts/sounds`).

Used to train `core/src/main/resources/source.json` and to measure; none of the audio is in this repository or in the app:

| What | Licence |
| --- | --- |
| [FSD50K](https://zenodo.org/records/4060432) (Fonseca et al.): 1857 clips, only those under CC0 or CC BY. Authors in [docs/fsd50k-clips.csv](docs/fsd50k-clips.csv) | CC0 / CC BY per clip |
| [GuitarSet](https://zenodo.org/records/3371780) (Xi et al.) | CC BY 4.0 |
| [Vocadito](https://zenodo.org/records/5578807) (Bittner et al.) | CC BY 4.0 |
