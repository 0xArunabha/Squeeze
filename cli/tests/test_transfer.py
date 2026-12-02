"""Tests for `squeeze send`, `squeeze pull`, mDNS wire decoding, and TLS cert pinning."""

from __future__ import annotations

import hashlib
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import json
from pathlib import Path
import socket
import struct
import threading
import urllib.parse
from unittest import mock
import pytest

from squeeze.cli import run_cli
from squeeze.transfer import (
    PinnedHTTPSConnection,
    TLSPinningError,
    _encode_dns_name,
    _parse_mdns_response,
    collect_send_files,
    parse_pairing_target,
)


def _fake_mdns_response(
    *,
    service_name: str,
    target_host: str,
    ip: str,
    port: int,
    txt_pairs: list[str],
) -> bytes:
    """Build a valid RFC 6762/6763 DNS-SD response packet for unit testing the pure parser."""
    svc_type = "_squeeze-drop._tcp.local."
    inst = f"{service_name}.{svc_type}"

    out = bytearray(struct.pack("!HHHHHH", 0, 0x8400, 0, 4, 0, 0))

    def _add_rr(name: str, rtype: int, rdata: bytes) -> None:
        out.extend(_encode_dns_name(name))
        out.extend(struct.pack("!HHIH", rtype, 1, 120, len(rdata)))
        out.extend(rdata)

    # 1. PTR
    _add_rr(svc_type, 12, _encode_dns_name(inst))
    # 2. SRV
    _add_rr(inst, 33, struct.pack("!HHH", 0, 0, port) + _encode_dns_name(target_host))
    # 3. TXT
    txt_raw = bytearray()
    for pair in txt_pairs:
        b = pair.encode("utf-8")
        txt_raw.append(len(b))
        txt_raw.extend(b)
    _add_rr(inst, 16, bytes(txt_raw))
    # 4. A
    _add_rr(target_host, 1, socket.inet_aton(ip))
    return bytes(out)


def test_parse_pairing_target_and_mdns_response() -> None:
    fp = "a" * 64
    t_https = parse_pairing_target(f"https://192.168.43.1:8765/?key=secret123&fp={fp}")
    assert t_https.host == "192.168.43.1"
    assert t_https.port == 8765
    assert t_https.use_tls is True
    assert t_https.key == "secret123"
    assert t_https.fingerprint_sha256 == fp

    t_sqz = parse_pairing_target(f"sqz://transfer?host=10.0.0.8&port=8770&key=k9&fp={fp}")
    assert t_sqz.host == "10.0.0.8"
    assert t_sqz.port == 8770
    assert t_sqz.use_tls is True
    assert t_sqz.key == "k9"

    t_http = parse_pairing_target("http://192.168.1.25:8765/?pin=12345678")
    assert t_http.use_tls is False
    assert t_http.pin == "12345678"

    with pytest.raises(ValueError):
        parse_pairing_target("https://192.168.1.5:8765/?fp=notvalidhex")

    pkt = _fake_mdns_response(
        service_name="Squeeze-Pixel9",
        target_host="pixel9.local.",
        ip="192.168.43.1",
        port=8766,
        txt_pairs=["ver=2", "tls=1", f"fp={fp}", "dest=Downloads/Squeeze"],
    )
    discovered = _parse_mdns_response(pkt)
    assert len(discovered) == 1
    ep = discovered[0]
    assert ep.service_name == "Squeeze-Pixel9"
    assert ep.host == "192.168.43.1"
    assert ep.port == 8766
    assert ep.use_tls is True
    assert ep.fingerprint_sha256 == fp
    assert ep.destination_label == "Downloads/Squeeze"


def test_tls_pinning_enforces_exact_fingerprint_before_requests() -> None:
    fake_der = b"synthetic-x509-certificate-der-payload"
    good_fp = hashlib.sha256(fake_der).hexdigest()
    bad_fp = "f" * 64

    fake_sock = mock.MagicMock()
    fake_sock.getpeercert.return_value = fake_der

    with mock.patch("http.client.HTTPSConnection.connect", autospec=True) as super_conn:
        def _set_sock(self: PinnedHTTPSConnection) -> None:
            self.sock = fake_sock

        super_conn.side_effect = _set_sock

        # Matching fingerprint succeeds
        ok_conn = PinnedHTTPSConnection("127.0.0.1", 8765, expected_fingerprint_sha256=good_fp)
        ok_conn.connect()
        assert ok_conn.observed_fingerprint == good_fp

        # Mismatching fingerprint rejects before sending any HTTP data
        bad_conn = PinnedHTTPSConnection("127.0.0.1", 8765, expected_fingerprint_sha256=bad_fp)
        with pytest.raises(TLSPinningError, match="mismatch"):
            bad_conn.connect()

        # Unpinned HTTPS rejected unless allow_unpinned=True
        unpinned_conn = PinnedHTTPSConnection("127.0.0.1", 8765, expected_fingerprint_sha256=None)
        with pytest.raises(TLSPinningError, match="unpinned"):
            unpinned_conn.connect()


class _MockPhoneState:
    def __init__(self, key: str, preseeded_chunks: dict[str, dict[int, bytes]] | None = None) -> None:
        self.key = key
        self.lock = threading.Lock()
        self.sessions: dict[str, dict] = {}
        self.direct_uploads: list[dict] = []
        self.committed_files: dict[str, bytes] = {}
        self.pull_files: dict[str, dict] = {}
        self.preseeded_chunks = preseeded_chunks or {}
        self.uploaded_chunk_calls: list[tuple[str, int]] = []
        self.squeeze_triggered = 0


def _start_mock_phone(state: _MockPhoneState) -> tuple[ThreadingHTTPServer, threading.Thread, str]:
    class Handler(BaseHTTPRequestHandler):
        protocol_version = "HTTP/1.1"

        def log_message(self, fmt: str, *args: object) -> None:
            return

        def _authed(self) -> bool:
            if self.headers.get("X-Squeeze-Key") == state.key:
                return True
            msg = b"Unauthorized"
            self.send_response(401)
            self.send_header("Content-Length", str(len(msg)))
            self.end_headers()
            self.wfile.write(msg)
            return False

        def _send_json(self, code: int, obj: dict) -> None:
            raw = json.dumps(obj).encode("utf-8")
            self.send_response(code)
            self.send_header("Content-Type", "application/json; charset=utf-8")
            self.send_header("Content-Length", str(len(raw)))
            self.end_headers()
            self.wfile.write(raw)

        def do_GET(self) -> None:
            if not self._authed():
                return
            path = urllib.parse.urlparse(self.path).path
            if path == "/api/v1/info":
                self._send_json(
                    200,
                    {
                        "protocolVersion": 2,
                        "tls": False,
                        "destination": "DOWNLOADS",
                        "destinationLabel": "Downloads/Squeeze",
                        "defaultChunkSize": 65536,
                        "maxParallel": 4,
                    },
                )
                return

            if path == "/api/v1/files":
                with state.lock:
                    listing = [
                        {
                            "id": fid,
                            "name": info["name"],
                            "relativePath": info.get("relativePath", ""),
                            "sizeBytes": len(info["data"]),
                            "mimeType": info.get("mimeType", "application/octet-stream"),
                            "source": "output",
                            "sha256": hashlib.sha256(info["data"]).hexdigest(),
                        }
                        for fid, info in state.pull_files.items()
                    ]
                self._send_json(200, {"files": listing})
                return

            if path.startswith("/api/v1/files/"):
                fid = urllib.parse.unquote(path.removeprefix("/api/v1/files/"))
                with state.lock:
                    info = state.pull_files.get(fid)
                if not info:
                    self._send_json(404, {"error": "not found"})
                    return
                data = info["data"]
                total = len(data)
                rng = self.headers.get("Range")
                if rng and rng.startswith("bytes="):
                    start_s, end_s = rng[6:].split("-", 1)
                    start = int(start_s)
                    end = int(end_s) if end_s else total - 1
                    slice_bytes = data[start : end + 1]
                    self.send_response(206)
                    self.send_header("Content-Type", info.get("mimeType", "application/octet-stream"))
                    self.send_header("Content-Range", f"bytes {start}-{end}/{total}")
                    self.send_header("Content-Length", str(len(slice_bytes)))
                    self.end_headers()
                    self.wfile.write(slice_bytes)
                else:
                    self.send_response(200)
                    self.send_header("Content-Type", info.get("mimeType", "application/octet-stream"))
                    self.send_header("Content-Length", str(total))
                    self.end_headers()
                    self.wfile.write(data)
                return

            self._send_json(404, {"error": "unknown"})

        def do_POST(self) -> None:
            if not self._authed():
                return
            path = urllib.parse.urlparse(self.path).path
            clen = int(self.headers.get("Content-Length") or "0")
            body = self.rfile.read(clen) if clen > 0 else b""

            if path == "/upload":
                fname = urllib.parse.unquote(self.headers.get("X-File-Name", "file"))
                rel = urllib.parse.unquote(self.headers.get("X-Relative-Path", ""))
                sha = hashlib.sha256(body).hexdigest()
                if self.headers.get("X-Sha256") and self.headers["X-Sha256"].lower() != sha:
                    self._send_json(422, {"error": "sha256 mismatch"})
                    return
                with state.lock:
                    state.direct_uploads.append({"name": fname, "relativePath": rel, "data": body, "sha256": sha})
                self._send_json(200, {"status": "ok", "sha256": sha})
                return

            if path == "/api/v1/sessions":
                req = json.loads(body.decode("utf-8"))
                fname = req["fileName"]
                csize = int(req.get("chunkSize") or 65536)
                tsize = int(req["totalSize"])
                tchunks = (tsize + csize - 1) // csize
                with state.lock:
                    sid = f"sess_{fname}"
                    if sid not in state.sessions:
                        pre = dict(state.preseeded_chunks.get(fname, {}))
                        state.sessions[sid] = {
                            "fileName": fname,
                            "relativePath": req.get("relativePath", ""),
                            "totalSize": tsize,
                            "chunkSize": csize,
                            "totalChunks": tchunks,
                            "expectedSha": req.get("sha256", ""),
                            "chunks": pre,
                            "resumed": bool(pre),
                        }
                    s = state.sessions[sid]
                    completed = sorted(s["chunks"].keys())
                self._send_json(
                    200 if completed else 201,
                    {
                        "sessionId": sid,
                        "chunkSize": csize,
                        "totalChunks": tchunks,
                        "completedChunks": completed,
                        "resumed": bool(completed),
                        "fileName": fname,
                        "relativePath": req.get("relativePath", ""),
                        "destination": "DOWNLOADS",
                    },
                )
                return

            if path.startswith("/api/v1/sessions/") and path.endswith("/commit"):
                sid = path.removeprefix("/api/v1/sessions/").removesuffix("/commit").strip("/")
                with state.lock:
                    s = state.sessions[sid]
                    assembled = b"".join(s["chunks"][i] for i in range(s["totalChunks"]))
                    actual_sha = hashlib.sha256(assembled).hexdigest()
                    if s["expectedSha"] and actual_sha != s["expectedSha"].lower():
                        self._send_json(422, {"ok": False, "error": "sha mismatch"})
                        return
                    key = s["relativePath"] or s["fileName"]
                    state.committed_files[key] = assembled
                self._send_json(
                    200,
                    {
                        "ok": True,
                        "name": s["fileName"],
                        "relativePath": s["relativePath"],
                        "sizeBytes": len(assembled),
                        "sha256": actual_sha,
                    },
                )
                return

            if path == "/squeeze":
                with state.lock:
                    state.squeeze_triggered += 1
                self._send_json(202, {"started": True})
                return

            self._send_json(404, {"error": "unknown"})

        def do_PUT(self) -> None:
            if not self._authed():
                return
            path = urllib.parse.urlparse(self.path).path
            clen = int(self.headers.get("Content-Length") or "0")
            body = self.rfile.read(clen)
            if path.startswith("/api/v1/sessions/") and "/chunks/" in path:
                rem = path.removeprefix("/api/v1/sessions/")
                sid, _chunks, idx_s = rem.split("/", 2)
                idx = int(idx_s)
                expected_chunk_sha = self.headers.get("X-Chunk-Sha256")
                actual_chunk_sha = hashlib.sha256(body).hexdigest()
                if expected_chunk_sha and actual_chunk_sha != expected_chunk_sha.lower():
                    self._send_json(422, {"error": "chunk sha mismatch"})
                    return
                with state.lock:
                    s = state.sessions[sid]
                    s["chunks"][idx] = body
                    state.uploaded_chunk_calls.append((sid, idx))
                    done = len(s["chunks"])
                    total = s["totalChunks"]
                self._send_json(200, {"ok": True, "chunkIndex": idx, "completedCount": done, "totalChunks": total})
                return
            self._send_json(404, {"error": "unknown"})

    srv = ThreadingHTTPServer(("127.0.0.1", 0), Handler)
    th = threading.Thread(target=srv.serve_forever, daemon=True)
    th.start()
    host, port = srv.server_address
    return srv, th, f"http://{host}:{port}/?key={state.key}"


def test_squeeze_send_folder_parallel_chunked_resume_and_pull_range(tmp_path: Path) -> None:
    send_dir = tmp_path / "trip_media"
    nested = send_dir / "day1"
    nested.mkdir(parents=True)

    # Small direct upload file (< chunk_size)
    small_bytes = b"small-photo-payload" * 40
    small_file = nested / "note.bin"
    small_file.write_bytes(small_bytes)

    # Multi-chunk file (> 64 KB chunk_size -> 5 chunks = 290 KB), with chunks 0 and 2 already pre-uploaded for resume!
    large_bytes = bytes((i * 31) % 251 for i in range(290_000))
    large_file = send_dir / "big_video.bin"
    large_file.write_bytes(large_bytes)
    chunk_sz = 65_536

    specs = collect_send_files([str(send_dir)])
    assert sorted(s.relative_path for s in specs) == ["trip_media/big_video.bin", "trip_media/day1/note.bin"]

    preseeded = {
        "big_video.bin": {
            0: large_bytes[0:chunk_sz],
            2: large_bytes[2 * chunk_sz : 3 * chunk_sz],
        }
    }
    state = _MockPhoneState(key="pairkey_test_123", preseeded_chunks=preseeded)
    state.pull_files["out_0"] = {
        "name": "squeezed_report.pdf",
        "relativePath": "",
        "data": large_bytes,
        "mimeType": "application/pdf",
    }

    srv, th, url = _start_mock_phone(state)
    try:
        # 1. Send folder with 4 parallel workers & 64 KB chunks + remote --squeeze
        rc_send = run_cli(
            [
                "send",
                str(send_dir),
                url,
                "--chunk-size",
                str(chunk_sz),
                "--workers",
                "4",
                "--squeeze",
                "-q",
            ]
        )
        assert rc_send == 0
        assert len(state.direct_uploads) == 1
        assert state.direct_uploads[0]["relativePath"] == "trip_media/day1/note.bin"
        assert state.direct_uploads[0]["data"] == small_bytes
        assert state.committed_files["trip_media/big_video.bin"] == large_bytes
        # Verify resume skipped chunks 0 and 2 and uploaded ONLY 1, 3, 4
        uploaded_indices = sorted(idx for sid, idx in state.uploaded_chunk_calls if sid == "sess_big_video.bin")
        assert uploaded_indices == [1, 3, 4]
        assert state.squeeze_triggered == 1

        # 2. Pull with partial .part file already present -> Range resume (206) + SHA-256 verification
        pull_dir = tmp_path / "pulled"
        pull_dir.mkdir()
        (pull_dir / "squeezed_report.pdf.part").write_bytes(large_bytes[:100_000])

        rc_list = run_cli(["pull", url, "--list"])
        assert rc_list == 0

        rc_pull = run_cli(["pull", url, "-o", str(pull_dir), "-q"])
        assert rc_pull == 0
        pulled_file = pull_dir / "squeezed_report.pdf"
        assert pulled_file.exists()
        assert pulled_file.read_bytes() == large_bytes
        assert not (pull_dir / "squeezed_report.pdf.part").exists()
    finally:
        srv.shutdown()
        srv.server_close()
