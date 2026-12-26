"""解析 JMeter 的 CSV 结果（result.csv），按 sampler label 输出 RT 分位与吞吐。

用法：
    python parse_result.py result.csv
"""
import csv
import collections
import sys


def percentile(sorted_vals, p):
    if not sorted_vals:
        return 0.0
    k = (len(sorted_vals) - 1) * p / 100.0
    f = int(k)
    c = min(f + 1, len(sorted_vals) - 1)
    return sorted_vals[f] + (sorted_vals[c] - sorted_vals[f]) * (k - f)


def main(path):
    rows = collections.defaultdict(list)
    stamps = collections.defaultdict(list)
    with open(path, newline="", encoding="utf-8") as f:
        for r in csv.DictReader(f):
            rows[r["label"]].append((int(r["elapsed"]), r["success"] == "true"))
            stamps[r["label"]].append(int(r["timeStamp"]))

    header = f"{'label':<20}{'n':>7}{'err':>6}{'avg(ms)':>9}{'p50':>8}{'p95':>8}{'p99':>8}{'max':>8}{'tps':>8}"
    print(header)
    print("-" * len(header))
    for label, vals in rows.items():
        elapsed = sorted(v[0] for v in vals)
        err = sum(1 for v in vals if not v[1])
        dur = (max(stamps[label]) - min(stamps[label])) / 1000.0
        n = len(vals)
        tps = n / dur if dur > 0 else 0
        print(
            f"{label:<20}{n:>7}{err:>6}{sum(elapsed) / n:>9.1f}"
            f"{percentile(elapsed, 50):>8.1f}{percentile(elapsed, 95):>8.1f}"
            f"{percentile(elapsed, 99):>8.1f}{max(elapsed):>8}{tps:>8.0f}"
        )


if __name__ == "__main__":
    main(sys.argv[1] if len(sys.argv) > 1 else "result.csv")
