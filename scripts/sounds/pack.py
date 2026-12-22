"""Turns the notes rendered by this folder's program into core/src/main/resources/sounds.

    cargo run -- grand-piano <kit folder> out/piano 5 24:96:3 0.65,0.8,0.95
    cargo run -- jazz-guitar <kit folder> out/guitar 4.5 40:85:3 0.65,0.9
    cargo run -- solo-violin <kit folder> out/violin 6 55:97:2 0.85 Arco
    cargo run -- solo-violin <kit folder> out/violin_pizz 3 55:97:2 0.85 Pizzicato
    cargo run -- cello <kit folder> out/cello_pizz 4 36:76:2 0.85 Pizzicato
    cargo run -- room - out/room
    python pack.py out

The kits are the ones of Synkopa's assets-manifest.json. Needs ffmpeg with libopus, librosa, numpy, scipy and soundfile.
"""
import concurrent.futures as cf, pathlib, subprocess, sys
import librosa, numpy as np, soundfile as sf
from scipy.interpolate import CubicSpline

src = pathlib.Path(sys.argv[1]); dst = pathlib.Path(__file__).parents[2] / "core/src/main/resources/sounds"
dst.mkdir(parents=True, exist_ok=True)
RATES = {"piano": 96, "guitar": 80, "violin": 80, "violin_pizz": 96, "cello_pizz": 96}

# two of the recordings are not in tune with themselves; their neighbours play for them
SKIP = {"violin_pizz": ["71-85", "73-85", "95-85", "97-85"]}

def cents(kit, x, sr, key):
    """How far a note is from its key, by its median pitch: a bowed note swings, a plucked one is over soon."""
    f = 440 * 2 ** ((key - 69) / 12)
    y = librosa.resample(x[int(0.04 * sr):int((2.5 if kit == "violin" else 0.35) * sr)].mean(1), orig_sr=sr, target_sr=24000)
    return round(1200 * np.log2(np.median(librosa.yin(y, fmin=f / 1.3, fmax=f * 1.3, sr=24000, frame_length=2048, hop_length=240, trough_threshold=0.2)) / f))

def pack(job):
    kit, f, gain = job
    x, sr = sf.read(f, always_2d=True)
    x = x * gain
    off = cents(kit, x, sr, int(f.stem.split("-")[0]))
    if kit != "piano" and abs(off) > 4:  # a piano is stretched on purpose; the others were recorded a little out
        at = np.arange(0, len(x) - 1, 2 ** (-off / 1200)); x = np.stack([CubicSpline(np.arange(len(x)), c)(at) for c in x.T], 1)
        print(kit, f.stem, f"was {off:+d} cents, now {cents(kit, x, sr, int(f.stem.split('-')[0])):+d}")
    loud = np.nonzero(np.abs(x).max(1) > 10 ** (-66 / 20))[0]
    x = x[: loud[-1] + 1]; n = min(len(x), int(0.05 * sr)); x[-n:] *= np.linspace(1, 0, n)[:, None]
    out = dst / kit / (f.stem + ".opus"); out.parent.mkdir(parents=True, exist_ok=True)
    subprocess.run(["ffmpeg", "-v", "error", "-y", "-f", "f32le", "-ar", str(sr), "-ac", str(x.shape[1]), "-i", "-", "-c:a", "libopus", "-b:a", f"{RATES[kit]}k",
                    "-map_metadata", "-1", "-fflags", "+bitexact", "-flags:a", "+bitexact", str(out)], input=x.astype("<f4").tobytes(), check=True)

def level(kit, f):
    x, sr = sf.read(f)
    a, b = (0, 0.3) if "pizz" in kit else (0.1, 1.1)
    return 20 * np.log10(np.sqrt((x[int(a * sr):int(b * sr)] ** 2).mean()))

jobs = []
for kit in RATES:
    files = [f for f in (src / kit).glob("*.wav") if f.stem not in SKIP.get(kit, [])]
    gains = {}
    for hit in {f.stem.split("-")[1] for f in files}:
        # the recordings jump in level from string to string and section to section, and a hummed
        # tune gives that no meaning: every note goes to the smooth curve through all of them
        some = [f for f in files if f.stem.endswith("-" + hit)]; keys = [int(f.stem.split("-")[0]) for f in some]
        db = np.array([level(kit, f) for f in some]); smooth = np.polyval(np.polyfit(keys, db, 1 if "pizz" in kit else 2), keys)
        print(kit, hit, "corrected by up to %.1f dB" % np.abs(smooth - db).max())
        gains.update(zip(some, 10 ** (np.clip(smooth - db, -15, 15) / 20)))
    peak = max(np.abs(sf.read(f)[0]).max() * gains[f] for f in files)
    jobs += [(kit, f, 0.8 / peak * gains[f]) for f in files]
    (dst / f"{kit}.json").write_text((src / kit / "channel.json").read_text() + "\n")
with cf.ThreadPoolExecutor(4) as ex: list(ex.map(pack, jobs))
# rendered at space 13 %; stored for 1 % and 40 times louder, which the player divides out
room, sr = sf.read(src / "room" / "room-13.wav")
sf.write(dst / "room.wav", (room[: sr // 2] * 40).astype("float32"), sr, subtype="PCM_16")
print(len(jobs), "notes", sum(f.stat().st_size for f in dst.rglob("*") if f.is_file()) / 1e6, "MB")
