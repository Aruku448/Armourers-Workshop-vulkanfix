"""Pool measured frames by scene and target. Each input file represents one run."""

import argparse
import csv
import sys
from collections import defaultdict
from statistics import mean, median


def read_frames(paths):
    groups = defaultdict(list)
    cold = defaultdict(list)
    loads = {}
    for path in paths:
        uploads = defaultdict(int)
        with open(path, newline="", encoding="utf-8-sig") as source:
            reader = csv.DictReader(source)
            for row in reader:
                key = row["scene"], int(row["target"])
                phase = row["phase"]
                if phase == "warm":
                    continue
                if phase == "cold":
                    if row["vertex_bytes"] not in ("", "-1"):
                        uploads[key] += int(row["vertex_bytes"])
                    continue
                if phase != "measure":
                    raise ValueError(f"{path}:{reader.line_num} unknown phase {phase!r}")
                frame = {k: int(v) for k, v in row.items() if k not in ("scene", "phase") and v not in ("", "-1")}
                load = tuple(frame[k] for k in ("instances", "vertices", "draws"))
                expected = loads.setdefault(key, load)
                if load != expected:
                    raise ValueError(f"{path}:{reader.line_num} {key} instances/vertices/draws changed from {expected} to {load}")
                groups[key].append(frame)
        for key, total in uploads.items():
            cold[key].append(total)
    if not groups:
        raise ValueError("no measured frames")
    return [summarize(key, groups[key], cold[key]) for key in sorted(groups)]


def summarize(key, frames, cold):
    def values(name):
        return [frame[name] for frame in frames if name in frame]

    result = dict(scene=key[0], target=key[1], samples=len(frames))
    for name in ("instances", "vertices", "draws"):
        result[name] = frames[0][name]
    result["passes_per_frame"] = mean(values("passes"))
    requests = sum(values("requests"))
    result["hit_rate"] = 1 - sum(values("misses")) / requests if requests else None
    for name in ("vertex_bytes", "index_bytes", "uniform_bytes"):
        result[name + "_per_frame"] = mean(values(name))
    result["max_vertex_bytes_per_frame"] = max(values("vertex_bytes"))
    result["cold_vertex_bytes_per_run"] = mean(cold) if cold else None
    result["gpu_samples"] = len(values("gpu_ns"))
    for name in ("cpu", "gpu", "frame", "interval"):
        times = sorted(values(name + "_ns"))
        for p in ((50, 95, 99) if name == "frame" else (50, 95)):
            rank = (p * len(times) + 99) // 100
            result[f"{name}_p{p}_ms"] = times[rank - 1] / 1_000_000 if times else None
    for name in ("vram", "gtt", "evicted"):
        memory = values(name)
        if name == "vram":
            result["vram_median_mib"] = median(memory) / 2**20 if memory else None
        result[name + "_peak_mib"] = max(memory) / 2**20 if memory else None
    return result


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("files", nargs="+", metavar="frames.csv")
    try:
        results = read_frames(parser.parse_args().files)
    except (OSError, csv.Error, KeyError, TypeError, ValueError) as error:
        parser.error(str(error))
    writer = csv.writer(sys.stdout, lineterminator="\n")
    writer.writerow(results[0])
    for result in results:
        writer.writerow(round(x, 6) if isinstance(x, float) else x for x in result.values())
