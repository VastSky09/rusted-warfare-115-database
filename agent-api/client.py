"""Standard-library client for the trusted-loopback Agent HTTP API 0.2.0."""
from dataclasses import dataclass
import hashlib
import http.client
import json
import os
import re
import time
from urllib.parse import urlsplit

SDK_VERSION = "0.2.0"
API_VERSION = "0.2.0"
COMPATIBLE_API_VERSIONS = ("0.1.0", "0.2.0")


class UnsupportedRoute(ValueError):
    """The public adapter has no verified route, regardless of native capability."""


@dataclass(frozen=True)
class PreparedRequest:
    route: str
    request_id: str
    world_epoch: str
    body_bytes: bytes

    @property
    def sha256(self):
        return hashlib.sha256(self.body_bytes).hexdigest()

    def payload(self):
        return json.loads(self.body_bytes)


@dataclass(frozen=True)
class Reply:
    status: object
    data: dict
    wall_seconds: float

    @property
    def transport_unknown(self):
        return self.status is None


class Client:
    """No redirects, proxy discovery, native classes, or automatic new-intent retries."""

    def __init__(self, url, token, timeout=2.0, audit=None):
        endpoint = urlsplit(url)
        if (endpoint.scheme != "http" or endpoint.hostname != "127.0.0.1"
                or endpoint.username is not None or endpoint.password is not None
                or endpoint.path not in ("", "/") or endpoint.query or endpoint.fragment
                or not endpoint.port or not 1 <= endpoint.port <= 65535):
            raise ValueError("trusted_literal_loopback_http_endpoint_required")
        if not isinstance(token, str) or len(token) < 32 or any(c.isspace() for c in token):
            raise ValueError("missing_or_invalid_local_credential")
        self._port, self._token = endpoint.port, token
        self.timeout, self.audit = float(timeout), audit

    @classmethod
    def from_environment(cls, **kwargs):
        return cls(os.environ.get("B05_URL", ""), os.environ.get("B05_TOKEN", ""), **kwargs)

    def redact(self, value):
        """Use at the local logging boundary; never include authentication headers."""
        return str(value).replace(self._token, "[credential-redacted]")

    def _call(self, method, path, prepared=None):
        began = time.monotonic()
        connection = http.client.HTTPConnection("127.0.0.1", self._port, timeout=self.timeout)
        status, data = None, {"transport": "outcome_unknown", "result": "unknown"}
        try:
            headers = {"Authorization": "Bearer " + self._token, "Accept": "application/json",
                       "X-Agent-Api-Version": API_VERSION}
            body = None if prepared is None else prepared.body_bytes
            if body is not None:
                headers["Content-Type"] = "application/json"
            connection.request(method, path, body=body, headers=headers)
            response = connection.getresponse()
            raw = response.read(2 * 1024 * 1024 + 1)
            if len(raw) > 2 * 1024 * 1024:
                raise ValueError("response_too_large")
            parsed = json.loads(raw.decode("utf-8"))
            if not isinstance(parsed, dict):
                raise ValueError("object_response_required")
            status, data = response.status, parsed
        except (OSError, http.client.HTTPException, ValueError, UnicodeError):
            # A lost response is not proof that the server rejected the intent.
            pass
        finally:
            connection.close()
        reply = Reply(status, data, time.monotonic() - began)
        if self.audit is not None:
            self.audit({"method": method, "path": path,
                        "request": None if prepared is None else prepared.payload(),
                        "requestSHA256": None if prepared is None else prepared.sha256,
                        "status": reply.status, "response": reply.data,
                        "wallSeconds": reply.wall_seconds})
        return reply

    @staticmethod
    def prepare(route, body):
        if route not in ("commands", "actions"):
            raise ValueError("public_mutation_route_required")
        if not isinstance(body, dict) or not re.fullmatch(r"[A-Za-z0-9._-]{1,96}", body.get("requestId", "")):
            raise ValueError("invalid_request_id")
        epoch = body.get("worldEpoch")
        if not isinstance(epoch, str) or not epoch.strip() or len(epoch) > 160:
            raise ValueError("invalid_world_epoch")
        if route == "actions" and body.get("targetId") is not None:
            raise UnsupportedRoute("target_object_player_entry_unverified")
        wire = json.dumps(body, ensure_ascii=False, sort_keys=True, separators=(",", ":"),
                          allow_nan=False).encode("utf-8")
        if len(wire) > 65536:
            raise ValueError("body_too_large")
        return PreparedRequest(route, body["requestId"], epoch, wire)

    @staticmethod
    def supports_feature(world, feature):
        """Only current server advertisement enables an optional route in a strategy."""
        data = world.data if isinstance(world, Reply) else world
        return (isinstance(data, dict) and isinstance(data.get("features"), list)
                and feature in data["features"])

    @staticmethod
    def prepare_attack(world_epoch, request_id, subjects, target_id, queue_policy="replace"):
        """Prepare an ordinary visible-target command; native conditions remain authoritative."""
        return Client.prepare("commands", {"worldEpoch": world_epoch, "requestId": request_id,
                              "subjects": list(subjects), "kind": "attack", "targetId": target_id,
                              "queuePolicy": queue_policy})

    @staticmethod
    def prepare_attack_move(world_epoch, request_id, subjects, x, y, queue_policy="replace"):
        """Prepare the native attack-move route; this does not synthesize MOVE plus stance."""
        return Client.prepare("commands", {"worldEpoch": world_epoch, "requestId": request_id,
                              "subjects": list(subjects), "kind": "attack_move",
                              "point": {"x": x, "y": y}, "queuePolicy": queue_policy})

    def submit(self, prepared, retries=1):
        """Retry identical bytes only; a native-condition rejection needs a new decision."""
        if not isinstance(prepared, PreparedRequest):
            raise TypeError("immutable_prepared_request_required")
        for attempt in range(retries + 1):
            reply = self._call("POST", "/v1/" + prepared.route, prepared)
            uncertain = reply.transport_unknown or reply.status == 500
            capacity = reply.status == 503 and reply.data.get("category") == "temporary_capacity"
            if not (uncertain or capacity) or attempt == retries:
                return reply
            time.sleep(0.05 * (attempt + 1))

    def world(self):
        return self._call("GET", "/v1/world")

    def map(self):
        return self._call("GET", "/v1/map")

    def schema(self):
        return self._call("GET", "/v1/schema")

    def observe(self):
        return self._call("GET", "/v1/observe")

    def actions(self, actor_id):
        if not isinstance(actor_id, str) or not re.fullmatch(r"[1-9][0-9]{0,18}", actor_id):
            raise ValueError("invalid_actor_id")
        return self._call("GET", "/v1/units/" + actor_id + "/actions")

    def request(self, request_id):
        if not isinstance(request_id, str) or not re.fullmatch(r"[A-Za-z0-9._-]{1,96}", request_id):
            raise ValueError("invalid_request_id")
        return self._call("GET", "/v1/requests/" + request_id)
