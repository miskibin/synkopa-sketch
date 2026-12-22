"""Turns the notes rendered by this folder's program into core/src/main/resources/sounds.

    cargo run -- grand-piano <kit folder> out/piano 5 24:96:3 0.65,0.8,0.95
    cargo run -- wurlitzer <kit folder> out/epiano 4 33:96:3 0.65,0.9
    cargo run -- jazz-guitar <kit folder> out/guitar 4.5 40:85:3 0.65,0.9
    cargo run -- strings <kit folder> out/strings 6 36:93:3 0.85
    cargo run -- "Melodic Bass" - out/bass 4 24:60:3 0.85
    cargo run -- room - out/room
    python pack.py out

The kits are the ones of Synkopa's assets-manifest.json. Needs ffmpeg with libopus, numpy and soundfile.
"""
import concurrent.futures as cf, pathlib, subprocess, sys
import numpy as np, soundfile as sf

src = pathlib.Path(sys.argv[1]); dst = pathlib.Path(__file__).parents[2] / "core/src/main/resources/sounds"
dst.mkdir(parents=True, exist_ok=True)
RATES = {"piano": 96, "epiano": 80, "guitar": 80, "strings": 96, "bass": 48}

def pack(job):
    kit, f, gain = job
    x, sr = sf.read(f, always_2d=True)
    x = x * gain
    if kit == "strings":  # the bows take a while to bite; short notes would be over before they do
        x = x[int(0.1 * sr):]; n = int(0.02 * sr); x[:n] *= np.linspace(0, 1, n)[:, None]
    loud = np.nonzero(np.abs(x).max(1) > 10 ** (-66 / 20))[0]
    x = x[: loud[-1] + 1]; n = min(len(x), int(0.05 * sr)); x[-n:] *= np.linspace(1, 0, n)[:, None]
    if kit == "bass": x = x.mean(1, keepdims=True)
    out = dst / kit / (f.stem + ".opus"); out.parent.mkdir(parents=True, exist_ok=True)
    subprocess.run(["ffmpeg", "-v", "error", "-y", "-f", "f32le", "-ar", str(sr), "-ac", str(x.shape[1]), "-i", "-", "-c:a", "libopus", "-b:a", f"{RATES[kit]}k",
                    "-map_metadata", "-1", "-fflags", "+bitexact", "-flags:a", "+bitexact", str(out)], input=x.astype("<f4").tobytes(), check=True)

def level(f):
    x, sr = sf.read(f)
    return 20 * np.log10(np.sqrt((x[int(0.1 * sr):int(1.1 * sr)] ** 2).mean()))

jobs = []
for kit in RATES:
    files = [f for f in (src / kit).glob("*.wav") if not (kit == "guitar" and f.stem.startswith("88"))]
    gains = {}
    for hit in {f.stem.split("-")[1] for f in files}:
        # the recordings jump in level from string to string and section to section, and a hummed
        # tune gives that no meaning: every note goes to the smooth curve through all of them
        some = [f for f in files if f.stem.endswith("-" + hit)]; keys = [int(f.stem.split("-")[0]) for f in some]
        db = np.array([level(f) for f in some]); smooth = np.polyval(np.polyfit(keys, db, 2), keys)
        print(kit, hit, "corrected by up to %.1f dB" % np.abs(smooth - db).max())
        gains.update(zip(some, 10 ** (np.clip(smooth - db, -9, 9) / 20)))
    peak = max(np.abs(sf.read(f)[0]).max() * gains[f] for f in files)
    jobs += [(kit, f, 0.8 / peak * gains[f]) for f in files]
    (dst / f"{kit}.json").write_text((src / kit / "channel.json").read_text() + "\n")
with cf.ThreadPoolExecutor(4) as ex: list(ex.map(pack, jobs))
# rendered at space 13 %; stored for 1 % and 40 times louder, which the player divides out
room, sr = sf.read(src / "room" / "room-13.wav")
sf.write(dst / "room.wav", (room[: sr // 2] * 40).astype("float32"), sr, subtype="PCM_16")
print(len(jobs), "notes", sum(f.stat().st_size for f in dst.rglob("*") if f.is_file()) / 1e6, "MB")
