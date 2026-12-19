"""Trains the clarity ensemble on data from the Kotlin simulator and writes weights the app can read.

Usage: python3 ml/train.py core/build/clarity-dataset.csv core/src/main/resources/dev/roomtone/core/clarity.txt
The target is clarity minus the classical (Barron) estimate, which is the last feature times ten.
"""
import sys, json, time
import numpy as np
from sklearn.neural_network import MLPRegressor

data = np.loadtxt(sys.argv[1], delimiter=",", dtype=np.float32)
X, y = data[:, :-1], data[:, -1]
resid = y - X[:, -1] * 10.0
rng = np.random.default_rng(0)
rooms = rng.permutation(len(X) // 6)          # rows come six per room; whole rooms are held out
test = (rooms[:1000, None] * 6 + np.arange(6)).ravel()
train = (rooms[1000:, None] * 6 + np.arange(6)).ravel()
mean, std = X[train].mean(0), X[train].std(0) + 1e-6
Z = (X - mean) / std
MEMBERS, HIDDEN = 5, (48, 48)
nets, preds = [], []
for m in range(MEMBERS):
    t0 = time.time()
    boot = rng.choice(train, size=len(train), replace=True)   # each member sees its own resample
    net = MLPRegressor(hidden_layer_sizes=HIDDEN, activation="relu", alpha=1e-5, batch_size=256,
                       learning_rate_init=2e-3, max_iter=150, early_stopping=True, n_iter_no_change=12, random_state=m)
    net.fit(Z[boot], resid[boot])
    nets.append(net); preds.append(net.predict(Z[test]))
    print(f"member {m}: {time.time()-t0:.0f}s, test MAE {np.abs(preds[-1]-resid[test]).mean():.3f} dB", flush=True)
P = np.array(preds); mu, sd = P.mean(0), P.std(0)
err = np.abs(mu - resid[test])
report = {
    "rows": int(len(X)), "held_out": int(len(test)),
    "barron_alone_mae_db": float(np.abs(resid[test]).mean()),
    "ensemble_mae_db": float(err.mean()), "ensemble_p95_db": float(np.quantile(err, 0.95)),
    "r2_on_clarity": float(1 - ((mu + X[test, -1]*10 - y[test])**2).sum() / ((y[test]-y[test].mean())**2).sum()),
    "mean_spread_db": float(sd.mean()),
    "error_when_spread_low_db": float(err[sd <= np.median(sd)].mean()),
    "error_when_spread_high_db": float(err[sd > np.median(sd)].mean()),
}
print(json.dumps(report, indent=1))
with open(sys.argv[2], "w") as f:
    f.write(f"{MEMBERS} {X.shape[1]} {len(HIDDEN)+1}\n")
    f.write(" ".join(f"{v:.6g}" for v in mean) + "\n" + " ".join(f"{v:.6g}" for v in std) + "\n")
    for net in nets:
        for W, b in zip(net.coefs_, net.intercepts_):
            f.write(f"{W.shape[0]} {W.shape[1]}\n")
            f.write(" ".join(f"{v:.6g}" for v in W.T.ravel()) + "\n")   # row per output unit
            f.write(" ".join(f"{v:.6g}" for v in b) + "\n")
json.dump(report, open(sys.argv[2].replace(".txt", "-report.json"), "w"), indent=1)
