"""Trains the small layer on top of YAMNet that tells voice, mumbling, guitar and piano apart.

    bench sources                         # writes data/yamnet.tsv
    python scripts/train_source.py data   # needs numpy and scikit-learn

Every clip counts by its author (uploader, singer or player): no author is in both the training
and the test half, and one author's many clips do not outweigh another's few.
"""
import collections, json, pathlib, sys
import numpy as np
from sklearn.linear_model import LogisticRegression
from sklearn.model_selection import GroupKFold

CLASSES = ["voice", "talk", "guitar", "piano", "other"]
MAP = {"sing": "voice", "hum": "voice", "speech": "talk", "mumble": "talk", "guitar": "guitar", "bass": "guitar", "piano": "piano", "other": "other"}
TRAITS = 6  # the four pitch traits against 521 scores: less shrinking, or they drown
data = pathlib.Path(sys.argv[1])
rows = [l.split("\t") for l in (data / "yamnet.tsv").read_text().splitlines()]
kind = np.array([r[0] for r in rows]); y = np.array([CLASSES.index(MAP[k]) for k in kind])
dev = np.array([r[1] == "dev" for r in rows]); who = np.array([r[2] for r in rows])
x = np.array([[float(v) for v in (r[4] + "," + r[5]).split(",")] for r in rows])
shared = set(who[dev]) & set(who[~dev])
print("authors in both halves:", len(shared)); drop = np.isin(who, list(shared)) & ~dev
test = ~dev & ~drop

# only AudioSet classes that say something about these five
mean, std = x[dev].mean(0), x[dev].std(0) + 0.3
std[-4:] = x[dev][:, -4:].std(0) / TRAITS
z = (x - mean) / std
def weights(m):
    w = 1 / np.array([collections.Counter(who[m])[g] for g in who[m]]) ** 0.7
    for c in range(len(CLASSES)): w[y[m] == c] /= w[y[m] == c].sum()
    return w * m.sum() / len(CLASSES)
def fit(m, c): return LogisticRegression(C=c, max_iter=3000).fit(z[m], y[m], sample_weight=weights(m))
idx = np.where(dev)[0]
best = None
for c in (0.0003, 0.001, 0.003, 0.01, 0.03):
    acc = []
    for tr, te in GroupKFold(5).split(idx, groups=who[idx]):
        m = np.zeros(len(y), bool); m[idx[tr]] = True
        p = fit(m, c).predict(z[idx[te]]); acc.append(np.mean([(p[y[idx[te]] == k] == k).mean() for k in range(5) if (y[idx[te]] == k).any()]))
    print(f"C {c}: balanced accuracy {np.mean(acc):.3f}")
    if best is None or np.mean(acc) > best[0]: best = (np.mean(acc), c)
model = fit(dev, best[1])
prob = model.predict_proba(z); pred = prob.argmax(1)
print(f"\ntest, {test.sum()} clips by {len(set(who[test]))} authors; rows = truth, columns = " + " ".join(CLASSES))
for k in range(5):
    m = test & (y == k); print(f"{CLASSES[k]:7}", " ".join(f"{(pred[m] == j).mean():5.2f}" for j in range(5)), f" n={m.sum()}")
for k in ("hum", "sing", "mumble", "speech", "guitar", "bass", "piano"):
    m = test & (kind == k)
    if m.any(): print(f"  {k:7} {(pred[m] == y[m]).mean():.2f}  n={m.sum()}")
for name in ("voc-", "gs-"):
    m = test & np.char.startswith(who, name); print(f"  {name:7} {(pred[m] == y[m]).mean():.2f}  n={m.sum()}")
four = prob[:, :4].argmax(1); m = test & (y < 4)
print(f"four sounds the app names, 'other' left out: {np.mean([(four[m & (y == k)] == k).mean() for k in range(4)]):.3f}")
top = prob[:, :4].max(1) / prob[:, :4].sum(1)
for t in (0.5, 0.6, 0.7, 0.8): s = m & (top >= t); print(f"  sure >= {t}: {s.sum() / m.sum():.2f} of clips, right {(four[s] == y[s]).mean():.3f}")
out = pathlib.Path(__file__).parent.parent / "core/src/main/resources/source.json"
out.parent.mkdir(parents=True, exist_ok=True)
w = model.coef_ / std; b = model.intercept_ - (model.coef_ * mean / std).sum(1)
json.dump({"classes": CLASSES, "bias": [round(float(v), 4) for v in b], "weights": [[round(float(v), 5) for v in r] for r in w]}, out.open("w"))
print(out.stat().st_size // 1024, "KB")
