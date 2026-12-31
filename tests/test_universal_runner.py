"""Tests for the universal local model runner. Standard library only."""
import json
import os
import sys
import tempfile
import unittest

HERE = os.path.dirname(os.path.abspath(__file__))
REPO = os.path.dirname(HERE)
SKILL = os.path.join(REPO, "skills", "arena")
sys.path.insert(0, SKILL)
import universal_runner as U  # noqa: E402


class ConfigTests(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.mkdtemp(prefix="arena-local-test-")
        self.path = os.path.join(self.tmp, "config.json")

    def tearDown(self):
        import shutil
        shutil.rmtree(self.tmp, ignore_errors=True)

    def write(self, value):
        with open(self.path, "w", encoding="utf-8") as fh:
            json.dump(value, fh)

    def test_accepts_loopback_and_private_lan(self):
        for url in ("http://127.0.0.1:8080/v1", "http://localhost:8080/v1", "http://192.168.1.8:8080/v1"):
            self.assertTrue(U._is_local_endpoint(url))

    def test_rejects_public_or_non_http_endpoints(self):
        for url in ("https://api.example.com/v1", "http://api.example.com/v1", "http://8.8.8.8:8080/v1"):
            self.assertFalse(U._is_local_endpoint(url))

    def test_config_blocks_cloud_endpoint(self):
        self.write({"models": [{"name": "remote", "base_url": "https://api.example.com/v1", "model": "x"}]})
        with self.assertRaises(U.RunnerError):
            U.load_config(self.path)

    def test_role_names_must_exist(self):
        self.write({
            "models": [{"name": "local", "base_url": "http://127.0.0.1:8080/v1", "model": "x"}],
            "role_models": {"judge": ["missing"]},
        })
        with self.assertRaises(U.RunnerError):
            U.load_config(self.path)

    def test_loads_valid_config(self):
        self.write({"models": [{"name": "local", "base_url": "http://127.0.0.1:8080/v1", "model": "x"}]})
        config = U.load_config(self.path)
        self.assertEqual(config["_all_model_names"], ["local"])


class SelectionAndOutputTests(unittest.TestCase):
    def setUp(self):
        self.config = {
            "_all_model_names": ["a", "b"],
            "_model_by_name": {"a": {"name": "a"}, "b": {"name": "b"}},
        }

    def test_spawn_competitors_rotate_across_models(self):
        self.assertEqual(U.select_model(self.config, {"kind": "competitor", "agent": "a001"})["name"], "a")
        self.assertEqual(U.select_model(self.config, {"kind": "competitor", "agent": "a002"})["name"], "b")
        self.assertEqual(U.select_model(self.config, {"kind": "competitor", "agent": "a003"})["name"], "a")

    def test_role_override(self):
        self.config["role_models"] = {"judge": ["b"]}
        self.assertEqual(U.select_model(self.config, {"kind": "judge", "id": "r1-m01.judge"})["name"], "b")

    def test_parses_exact_output_bundle(self):
        paths = ["/tmp/a.md", "/tmp/b.md"]
        result = U.parse_file_bundle(json.dumps({paths[0]: "one", paths[1]: "two"}), paths)
        self.assertEqual(result[paths[0]], "one")
        with self.assertRaises(U.RunnerError):
            U.parse_file_bundle(json.dumps({paths[0]: "one"}), paths)

    def test_job_context_stays_inside_run_folder(self):
        with tempfile.TemporaryDirectory() as run_dir:
            outside = os.path.join(os.path.dirname(run_dir), "outside.txt")
            with open(outside, "w", encoding="utf-8") as fh:
                fh.write("secret")
            with self.assertRaises(U.RunnerError):
                U._read_file(outside, run_dir)
            os.unlink(outside)


if __name__ == "__main__":
    unittest.main(verbosity=2)
