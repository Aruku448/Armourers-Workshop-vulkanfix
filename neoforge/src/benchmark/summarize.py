"""Pool measured frames by scene and target. Each input file represents one run."""

import argparse
import csv
import sys
from collections import defaultdict
from statistics import mean, median


def read_samples(source):
    """Pair each render with the interval ending at the next pre-render event."""
    reader = csv.DictReader(source)
    legacy = "frame_start_ns" not in (reader.fieldnames or ())
    row = next(reader, None)
    while row is not None:
        following = next(reader, None)
        if legacy:
            # Earlier captures stored the previous interval. Shift before filtering warmup
            # and cold rows, and leave the last sample unknown rather than repeating it.
            row["interval_ns"] = following["interval_ns"] if following else ""
        if row["interval_ns"] not in ("", "-1"):
            interval = int(row["interval_ns"])
            if interval < int(row["frame_ns"]):
                raise ValueError("frame interval ended before render")
            if not legacy and following and int(row["frame_start_ns"]) + interval > int(following["frame_start_ns"]):
                raise ValueError("frame interval overlaps the next sample")
        yield row
        row = following


def read_frames(paths):
    groups = defaultdict(list)
    cold = defaultdict(list)
    loads = {}
    for path in paths:
        uploads = defaultdict(int)
        with open(path, newline="", encoding="utf-8-sig") as source:
            for line, row in enumerate(read_samples(source), 2):
                key = row["scene"], int(row["target"])
                phase = row["phase"]
                if phase == "warm":
                    continue
                if phase == "cold":
                    if row["vertex_bytes"] not in ("", "-1"):
                        uploads[key] += int(row["vertex_bytes"])
                    continue
                if phase != "measure":
                    raise ValueError(f"{path}:{line} unknown phase {phase!r}")
                frame = {k: int(v) for k, v in row.items() if k not in ("scene", "phase") and v not in ("", "-1")}
                load = tuple(frame[k] for k in ("instances", "vertices", "draws"))
                expected = loads.setdefault(key, load)
                if load != expected:
                    raise ValueError(f"{path}:{line} {key} instances/vertices/draws changed from {expected} to {load}")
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
    for name in ("vertex_bytes", "index_bytes"):
        result[name + "_per_frame"] = mean(values(name))
    # Older captures used one uniform slice per instance and one draw per part.
    result["instance_bytes_per_frame"] = mean(
        frame["instance_bytes"] if "instance_bytes" in frame else frame["uniform_bytes"] for frame in frames)
    result["draw_calls_per_frame"] = mean(frame.get("draw_calls", frame["draws"]) for frame in frames)
    for name in ("batches", "materials", "pipeline_binds", "texture_binds", "mesh_binds", "index_binds",
                 "clip_binds", "transform_binds"):
        counts = values(name)
        result[name + "_per_frame"] = mean(counts) if counts else None
    result["max_vertex_bytes_per_frame"] = max(values("vertex_bytes"))
    result["cold_vertex_bytes_per_run"] = mean(cold) if cold else None
    result["gpu_samples"] = len(values("gpu_ns"))
    result["interval_samples"] = len(values("interval_ns"))
    for name in ("cpu", "gpu", "frame", "interval", "thread_cpu", "submit", "prepare", "execute"):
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
