"""Tests for the universal local model runner. Standard library only."""
import json
import os
import sys
import tempfile
import threading
import unittest
from http.server import BaseHTTPRequestHandler, HTTPServer

HERE = os.path.dirname(os.path.abspath(__file__))
REPO = os.path.dirname(HERE)
SKILL = os.path.join(REPO, "skills", "arena")
sys.path.insert(0, SKILL)
import universal_runner as U  # noqa: E402
import bracket as B  # noqa: E402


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



class LocalServerIntegrationTests(unittest.TestCase):
    def test_one_competitor_runs_end_to_end_against_local_server(self):
        received = []
        received_auth = []

        class Handler(BaseHTTPRequestHandler):
            def do_GET(self):
                received_auth.append(self.headers.get("Authorization"))
                if self.headers.get("Authorization") != "Bearer secret-test":
                    self.send_error(401)
                    return
                body = json.dumps({"data": [{"id": "test-model", "object": "model"}]}).encode("utf-8")
                self.send_response(200)
                self.send_header("Content-Type", "application/json")
                self.send_header("Content-Length", str(len(body)))
                self.end_headers()
                self.wfile.write(body)

            def do_POST(self):
                received_auth.append(self.headers.get("Authorization"))
                if self.headers.get("Authorization") != "Bearer secret-test":
                    self.send_error(401)
                    return
                size = int(self.headers.get("Content-Length", "0"))
                request = json.loads(self.rfile.read(size).decode("utf-8"))
                prompt = request["messages"][1]["content"]
                received.append(request)
                marker = "Required output paths:\n"
                path = prompt.split(marker, 1)[1].splitlines()[0]
                answer = json.dumps({path: "Champion generated by the local test server."})
                body = json.dumps({"choices": [{"message": {"content": answer}}]}).encode("utf-8")
                self.send_response(200)
                self.send_header("Content-Type", "application/json")
                self.send_header("Content-Length", str(len(body)))
                self.end_headers()
                self.wfile.write(body)

            def log_message(self, fmt, *args):
                pass

        server = HTTPServer(("127.0.0.1", 0), Handler)
        thread = threading.Thread(target=server.serve_forever)
        thread.daemon = True
        thread.start()
        try:
            with tempfile.TemporaryDirectory() as temp:
                run_dir = os.path.join(temp, "run")
                os.makedirs(run_dir)
                for name, body in (("task.md", "Write a short test answer."),
                                   ("rubric.md", "Test rubric.")):
                    with open(os.path.join(run_dir, name), "w", encoding="utf-8") as fh:
                        fh.write(body)
                state = B.new_state(1, 7, B.load_strategies(), run_dir)
                B.save_state(state)
                config_path = os.path.join(temp, "config.json")
                config = {
                    "models": [{
                        "name": "test-local",
                        "base_url": "http://127.0.0.1:%d/v1" % server.server_port,
                        "model": "test-model",
                        "api_key": "secret-test"
                    }]
                }
                with open(config_path, "w", encoding="utf-8") as fh:
                    json.dump(config, fh)
                self.assertEqual(U.check_connections(config_path), 0)
                result = U.run_tournament(config_path, run_dir)
                self.assertEqual(result["champion"], "a001")
                with open(result["solution"], encoding="utf-8") as fh:
                    self.assertIn("Champion generated by the local test server.", fh.read())
                self.assertEqual(len(received), 1)
                self.assertEqual(received[0]["model"], "test-model")
                self.assertEqual(received_auth, ["Bearer secret-test", "Bearer secret-test"])
        finally:
            server.shutdown()
            server.server_close()
            thread.join(timeout=2)


if __name__ == "__main__":
    unittest.main(verbosity=2)
