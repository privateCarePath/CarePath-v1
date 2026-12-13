"""Summarise perf/watch.sh samples as a Markdown table: peak and average use per service, and whether the app's memory kept growing."""
import csv
import sys
from collections import defaultdict

path = sys.argv[1] if len(sys.argv) > 1 else "perf/resources.csv"
rows = list(csv.DictReader(open(path)))
if not rows:
    print("No resource samples.")
    sys.exit(0)

by = defaultdict(list)
for r in rows:
    try:
        by[r["service"]].append((r["time"], float(r["cpu_pct"] or 0), float(r["mem_mb"] or 0)))
    except ValueError:
        continue

out = ["## Server resources during the test", "", "| Service | CPU avg | CPU peak | Memory avg | Memory peak |", "|---|---|---|---|---|"]
for name, s in sorted(by.items()):
    cpu = [x[1] for x in s]
    mem = [x[2] for x in s]
    out.append(f"| {name} | {sum(cpu) / len(cpu):.0f}% | {max(cpu):.0f}% | {sum(mem) / len(mem):.0f} MB | {max(mem):.0f} MB |")
out.append("")
out.append("CPU is per core: 200% means two cores fully busy.")

db = [r for r in rows if r.get("db_active")]
if db:
    active = [int(r["db_active"]) for r in db if r["db_active"].isdigit()]
    conns = [int(r["db_connections"]) for r in db if r["db_connections"].isdigit()]
    size = [int(r["db_size_mb"]) for r in db if r["db_size_mb"].isdigit()]
    if active and conns and size:
        out.append("")
        out.append(f"Database: up to {max(active)} queries running at once, {max(conns)} connections open; "
                   f"size {size[0]} MB at the start, {size[-1]} MB at the end.")

app = by.get("backend")
if app and len(app) >= 12:
    n = len(app)
    warm = app[n // 4: n // 2]  # skip start-up and the login rush
    last = app[-n // 4:]
    a = sum(x[2] for x in warm) / len(warm)
    b = sum(x[2] for x in last) / len(last)
    growth = (b - a) / a * 100 if a else 0
    out.append("")
    verdict = "steady" if growth < 15 else ("grew a little" if growth < 30 else "KEPT GROWING: look for a memory leak")
    out.append(f"App memory: {a:.0f} MB in the first half, {b:.0f} MB at the end ({growth:+.0f}%): {verdict}.")
print("\n".join(out))
