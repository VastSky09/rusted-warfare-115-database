"""Transport contract checks against an in-process HTTP stub, never a game process."""
from dataclasses import FrozenInstanceError
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import http.client
import json
import socket
import threading
import unittest

from client import API_VERSION, COMPATIBLE_API_VERSIONS, SDK_VERSION, Client, UnsupportedRoute


TOKEN = "test-only-not-a-live-credential-0123456789"


class ContractTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.bodies, cls.seen, cls.mutations, cls.version_headers = [], set(), 0, []

        class Handler(BaseHTTPRequestHandler):
            def log_message(self, *_):
                pass

            def send_json(self, status, body):
                data = json.dumps(body).encode()
                self.send_response(status)
                self.send_header("Content-Type", "application/json")
                self.send_header("Content-Length", str(len(data)))
                self.end_headers()
                self.wfile.write(data)

            def do_POST(self):
                selected = self.headers.get("X-Agent-Api-Version", "0.1.0")
                cls.version_headers.append(("POST", self.path, self.headers.get("X-Agent-Api-Version")))
                wire = self.rfile.read(int(self.headers["Content-Length"]))
                cls.bodies.append(wire)
                body = json.loads(wire)
                rid = body["requestId"]
                if rid not in cls.seen:
                    cls.seen.add(rid)
                    cls.mutations += 1
                    if rid == "lost-response":
                        self.close_connection = True
                        self.connection.shutdown(socket.SHUT_RDWR)
                        return
                if rid == "native-condition":
                    self.send_json(422, {"error": "native_action_unavailable", "category": "native_condition",
                                         "retryable": True, "actorCapabilityLost": False, "apiVersion": selected})
                else:
                    self.send_json(200, {"requestId": rid, "engineSubmitted": True, "result": "unknown"})

            def do_GET(self):
                selected = self.headers.get("X-Agent-Api-Version", "0.1.0")
                cls.version_headers.append(("GET", self.path, self.headers.get("X-Agent-Api-Version")))
                if self.path == "/v1/world":
                    self.send_json(200, {"state": "CLOSED", "worldEpoch": "stub-world", "apiVersion": selected,
                                   "features": ["ordinary_attack", "ordinary_attack_move"] if selected == "0.2.0" else []})
                elif self.path == "/v1/schema":
                    self.send_json(200, {"apiVersion": selected, "title": "SDK transport stub schema"})
                else:
                    self.send_json(200, {"actions": [{"actionId": "dynamic-other", "available": True}]})

        cls.server = ThreadingHTTPServer(("127.0.0.1", 0), Handler)
        cls.thread = threading.Thread(target=cls.server.serve_forever, daemon=True)
        cls.thread.start()

    @classmethod
    def tearDownClass(cls):
        cls.server.shutdown()
        cls.server.server_close()
        cls.thread.join()

    def client(self, **kwargs):
        return Client(f"http://127.0.0.1:{self.server.server_port}", TOKEN, **kwargs)

    def test_lost_response_retries_identical_intent(self):
        before = type(self).mutations
        start = len(self.bodies)
        prepared = Client.prepare("commands", {"requestId": "lost-response", "worldEpoch": "stub-world",
                                  "subjects": ["1"], "kind": "stop"})
        reply = self.client().submit(prepared)
        self.assertEqual(reply.status, 200)
        self.assertEqual(reply.data["result"], "unknown")
        self.assertEqual(self.bodies[start:], [prepared.body_bytes, prepared.body_bytes])
        self.assertEqual(type(self).mutations - before, 1)

    def test_prepared_body_does_not_follow_input_mutation(self):
        body = {"requestId": "immutable", "worldEpoch": "stub-world", "subjects": ["1"], "kind": "stop"}
        prepared = Client.prepare("commands", body)
        body["subjects"].append("2")
        self.assertEqual(prepared.payload()["subjects"], ["1"])
        with self.assertRaises(FrozenInstanceError):
            prepared.request_id = "changed"

    def test_native_condition_is_temporary_and_does_not_ban_actor(self):
        client = self.client()
        prepared = client.prepare("actions", {"requestId": "native-condition", "worldEpoch": "stub-world",
                                  "actorId": "1", "actionId": "runtime-action"})
        reply = client.submit(prepared)
        self.assertEqual(reply.status, 422)
        self.assertTrue(reply.data["retryable"])
        self.assertFalse(reply.data["actorCapabilityLost"])
        self.assertEqual(client.actions("1").data["actions"][0]["actionId"], "dynamic-other")

    def test_target_route_missing_is_distinct_from_native_condition(self):
        with self.assertRaisesRegex(UnsupportedRoute, "target_object_player_entry_unverified"):
            Client.prepare("actions", {"requestId": "target", "worldEpoch": "stub-world",
                           "actorId": "1", "actionId": "anything", "targetId": "2"})

    def test_closed_world_remains_closed_not_victory(self):
        reply = self.client().world()
        self.assertEqual(reply.data["state"], "CLOSED")
        self.assertNotIn("winner", reply.data)

    def test_no_external_endpoint_or_nonfinite_payload(self):
        with self.assertRaises(ValueError):
            Client("http://example.org:80", TOKEN)
        with self.assertRaises(ValueError):
            Client.prepare("commands", {"requestId": "nan", "worldEpoch": "stub-world", "point": {"x": float("nan"), "y": 0}})

    def test_logs_have_no_authentication_headers_and_support_redaction(self):
        records = []
        client = self.client(audit=records.append)
        client.world()
        self.assertNotIn(TOKEN, json.dumps(records))
        self.assertEqual(client.redact("prefix " + TOKEN), "prefix [credential-redacted]")

    def test_ordinary_attack_target_does_not_use_dedicated_action_route(self):
        prepared = Client.prepare_attack("stub-world", "attack-ordinary", ["1", "3"], "9", "append")
        self.assertEqual(prepared.route, "commands")
        self.assertEqual(prepared.payload(), {"worldEpoch": "stub-world", "requestId": "attack-ordinary",
                         "subjects": ["1", "3"], "kind": "attack", "targetId": "9", "queuePolicy": "append"})
        reply = self.client().submit(prepared)
        self.assertEqual(reply.status, 200)
        self.assertEqual(reply.data["result"], "unknown")
        self.assertNotIn("point", prepared.payload())

    def test_attack_move_keeps_native_route_and_coordinate_parameters(self):
        prepared = Client.prepare_attack_move("stub-world", "attack-move", ["1", "3"], 120.5, 341, "append")
        self.assertEqual(prepared.payload()["kind"], "attack_move")
        self.assertEqual(prepared.payload()["point"], {"x": 120.5, "y": 341})
        self.assertEqual(prepared.payload()["queuePolicy"], "append")
        self.assertNotIn("targetId", prepared.payload())
        self.assertNotIn("stance", prepared.payload())

    def test_attack_helper_freezes_subjects_and_preserves_long_id_strings(self):
        subjects = ["9223372036854775806"]
        prepared = Client.prepare_attack("stub-world", "attack-long-id", subjects, "9223372036854775807")
        subjects.append("2")
        self.assertEqual(prepared.payload()["subjects"], ["9223372036854775806"])
        self.assertEqual(prepared.payload()["targetId"], "9223372036854775807")

    def test_optional_features_require_server_advertisement_not_version_guess(self):
        for data in ({"apiVersion": "0.2.0"}, {"features": None}, {"features": []}, {}, None):
            self.assertFalse(Client.supports_feature(data, "ordinary_attack"))
        self.assertTrue(Client.supports_feature({"features": ["ordinary_attack"]}, "ordinary_attack"))
        self.assertFalse(Client.supports_feature({"features": ["ordinary_attack"]}, "ordinary_attack_move"))

    def test_legacy_operations_remain_generic_and_do_not_require_new_features(self):
        prepared = Client.prepare("commands", {"requestId": "legacy-move", "worldEpoch": "stub-world",
                                  "subjects": ["1"], "kind": "move", "point": {"x": 120, "y": 340}})
        self.assertEqual(self.client().submit(prepared).status, 200)
        self.assertIn("0.1.0", COMPATIBLE_API_VERSIONS)
        self.assertEqual(API_VERSION, "0.2.0")
        self.assertEqual(SDK_VERSION, "0.2.0")

    def test_nonfinite_attack_move_point_is_rejected_before_transport(self):
        with self.assertRaises(ValueError):
            Client.prepare_attack_move("stub-world", "invalid-attack-point", ["1"], float("inf"), 4)

    def test_current_schema_can_be_queried_without_native_classes(self):
        reply = self.client().schema()
        self.assertEqual(reply.status, 200)
        self.assertEqual(reply.data["apiVersion"], "0.2.0")
        self.assertEqual(reply.data["title"], "SDK transport stub schema")

    def test_every_sdk_call_sends_the_explicit_current_version_header(self):
        start = len(self.version_headers)
        client = self.client()
        client.world()
        client.map()
        client.observe()
        client.schema()
        client.actions("1")
        client.request("test-version-query")
        intent = client.prepare("commands", {"worldEpoch": "stub-world", "requestId": "version-header",
                                "subjects": ["1"], "kind": "stop"})
        client.submit(intent)
        recorded = self.version_headers[start:]
        self.assertEqual(len(recorded), 7)
        self.assertTrue(all(version == "0.2.0" for _, _, version in recorded))

    def test_headerless_transport_keeps_legacy_world_and_schema_metadata(self):
        for path in ["/v1/world", "/v1/schema"]:
            connection = http.client.HTTPConnection("127.0.0.1", self.server.server_port, timeout=2)
            try:
                connection.request("GET", path, headers={"Authorization": "Bearer " + TOKEN})
                reply = connection.getresponse()
                value = json.loads(reply.read())
                self.assertEqual(reply.status, 200)
                self.assertEqual(value["apiVersion"], "0.1.0")
                self.assertNotIn("ordinary_attack", value.get("features", []))
            finally:
                connection.close()

    def test_current_world_negotiation_advertises_optional_military_features(self):
        reply = self.client().world()
        self.assertEqual(reply.data["apiVersion"], "0.2.0")
        self.assertTrue(Client.supports_feature(reply, "ordinary_attack"))
        self.assertTrue(Client.supports_feature(reply, "ordinary_attack_move"))


if __name__ == "__main__":
    unittest.main(verbosity=2)
