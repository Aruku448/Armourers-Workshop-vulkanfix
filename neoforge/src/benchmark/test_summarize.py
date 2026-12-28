import io
import tempfile
import unittest
from pathlib import Path

from summarize import read_frames, read_samples, summarize


class FrameTimingTest(unittest.TestCase):
    def test_legacy_intervals_follow_the_previous_sample_even_across_phases(self):
        rows = list(read_samples(io.StringIO(
            "phase,frame_ns,interval_ns\n"
            "warm,2,20\nmeasure,8,3\nmeasure,4,10\ncold,3,5\n")))
        self.assertEqual(["3", "10", "5", ""], [row["interval_ns"] for row in rows])

    def test_current_intervals_already_include_their_own_frame(self):
        rows = list(read_samples(io.StringIO(
            "phase,frame_start_ns,frame_ns,interval_ns\n"
            "measure,100,8,10\nmeasure,110,4,5\n")))
        self.assertEqual(["10", "5"], [row["interval_ns"] for row in rows])

    def test_legacy_runs_do_not_share_intervals_or_cold_uploads(self):
        with tempfile.TemporaryDirectory() as directory:
            paths = []
            for index, upload in enumerate((12, 24)):
                path = Path(directory) / f"{index}.csv"
                paths.append(path)
                path.write_text(
                    "scene,target,phase,frame_ns,interval_ns,instances,vertices,draws,passes,requests,"
                    "misses,vertex_bytes,index_bytes,uniform_bytes\n"
                    f"glass,4,cold,3,99,1,4,1,1,1,1,{upload},0,0\n"
                    "glass,4,warm,2,5,1,4,1,1,1,0,0,0,0\n"
                    "glass,4,measure,2,3,1,4,1,1,1,0,0,0,0\n"
                    "glass,4,measure,4,7,1,4,1,1,1,0,0,0,0\n", encoding="utf-8")
            result, = read_frames(paths)
            self.assertEqual(4, result["samples"])
            self.assertEqual(2, result["interval_samples"])
            self.assertEqual(7 / 1_000_000, result["interval_p95_ms"])
            self.assertEqual(18, result["cold_vertex_bytes_per_run"])

    def test_instanced_draws_keep_the_same_geometry_load_as_legacy_draws(self):
        old = dict(instances=2, vertices=8, draws=2, passes=1, requests=2, misses=0,
                   vertex_bytes=0, index_bytes=0, uniform_bytes=352)
        new = dict(old, uniform_bytes=0, instance_bytes=280, draw_calls=1, pipeline_binds=1)
        result = summarize(("test", 8), [old, new], [])
        self.assertEqual(2, result["draws"])
        self.assertEqual(1.5, result["draw_calls_per_frame"])
        self.assertEqual(316, result["instance_bytes_per_frame"])
        self.assertEqual(1, result["pipeline_binds_per_frame"])

    def test_an_interval_may_end_before_a_gap_but_cannot_overlap_the_next_frame(self):
        header = "frame_start_ns,frame_ns,interval_ns\n"
        self.assertEqual(2, len(list(read_samples(io.StringIO(header + "10,3,5\n22,5,8\n")))))
        with self.assertRaises(ValueError):
            list(read_samples(io.StringIO(header + "10,3,15\n22,5,8\n")))

    def test_an_interval_cannot_end_before_the_render(self):
        with self.assertRaises(ValueError):
            list(read_samples(io.StringIO(
                "phase,frame_start_ns,frame_ns,interval_ns\nmeasure,100,8,3\n")))


if __name__ == "__main__":
    unittest.main()
