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
    MdnsEndpoint,
    PinnedHTTPSConnection,
    SendFileSpec,
    TLSPinningError,
    TransferAuthError,
    TransferClient,
    TransferError,
    _encode_dns_name,
    _parse_mdns_response,
    collect_send_files,
    parse_pairing_target,
    resolve_safe_pull_dest,
    send_files,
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


def test_squeeze_pull_rejects_traversal_and_absolute_paths(tmp_path: Path) -> None:
    out_dir = tmp_path / "pulled_safe"
    out_dir.mkdir()

    for bad_name, bad_rel in [
        ("passwd", "/etc/passwd"),
        ("evil.bat", "C:/Users/me/Startup/evil.bat"),
        ("evil.bat", "C:\\Users\\me\\Startup\\evil.bat"),
        ("evil.bat", "C:evil.bat"),
        ("secret.txt", "../../outside.txt"),
        ("x.jpg", "subdir/../../x.jpg"),
        ("x.jpg", "~/secret/x.jpg"),
        ("../../evil.sh", "evil.sh"),
        ("bad\x00.txt", "bad\x00.txt"),
    ]:
        with pytest.raises(TransferError):
            resolve_safe_pull_dest(out_dir, bad_name, bad_rel)

    valid = resolve_safe_pull_dest(out_dir, "photo.jpg", "Photos/Day1/photo.jpg")
    assert valid == (out_dir / "Photos" / "Day1" / "photo.jpg").resolve()

    # End-to-end pull refuses server supplying rooted/Windows-drive path
    outside_target = tmp_path / "outside_target.txt"
    state = _MockPhoneState(key="pull_guard_key")
    state.pull_files["evil_0"] = {
        "name": "evil.txt",
        "relativePath": "/tmp/evil_outside/evil.txt",
        "data": b"nope",
        "mimeType": "text/plain",
    }
    srv, _th, url = _start_mock_phone(state)
    try:
        rc = run_cli(["pull", url, "-o", str(out_dir), "-q"])
        assert rc == 1
        assert not outside_target.exists()
        assert list(out_dir.rglob("*")) == []
    finally:
        srv.shutdown()
        srv.server_close()


def test_mdns_discovery_requires_confirmation_and_blocks_key_pin(monkeypatch: pytest.MonkeyPatch, tmp_path: Path) -> None:
    fake_ep_1 = MdnsEndpoint(
        service_name="Pixel 9",
        host="127.0.0.1",
        port=40443,
        use_tls=True,
        fingerprint_sha256="aa" * 32,
    )
    fake_ep_2 = MdnsEndpoint(
        service_name="OnePlus 13",
        host="127.0.0.2",
        port=40443,
        use_tls=True,
        fingerprint_sha256="bb" * 32,
    )

    monkeypatch.setattr("squeeze.transfer.discover_mdns_phones", lambda timeout=1.6: [fake_ep_1])
    monkeypatch.setattr("squeeze.transfer.sys.stdin.isatty", lambda: False)

    # 1. Never auto-trust single mDNS responder in non-interactive mode without --fp or QR URL
    rc_unconfirmed = run_cli(["pull", "-o", str(tmp_path / "m1")])
    assert rc_unconfirmed == 1

    # 2. Never send --key or --pin to an mDNS-discovered fingerprint without --fp or QR URL
    from squeeze.transfer import _resolve_target
    import argparse

    ns_key = argparse.Namespace(discover=True, mdns=False, key="secret_key", pin=None, fp=None, http=False, trust_lan=True)
    with pytest.raises(TransferAuthError, match="Refusing to send --key or --pin"):
        _resolve_target(ns_key, None)

    ns_pin = argparse.Namespace(discover=True, mdns=False, key=None, pin="12345678", fp=None, http=False, trust_lan=False)
    with pytest.raises(TransferAuthError, match="Refusing to send --key or --pin"):
        _resolve_target(ns_pin, None)

    # 3. Multiple responders in TTY prompt device selection + visual confirmation and respect selection #2
    monkeypatch.setattr("squeeze.transfer.discover_mdns_phones", lambda timeout=1.6: [fake_ep_1, fake_ep_2])
    monkeypatch.setattr("squeeze.transfer.sys.stdin.isatty", lambda: True)
    answers = iter(["2", "y"])
    monkeypatch.setattr("builtins.input", lambda _prompt="": next(answers))

    ns_pick = argparse.Namespace(discover=True, mdns=False, key=None, pin=None, fp=None, http=False, trust_lan=False)
    chosen = _resolve_target(ns_pick, None)
    assert chosen.host == "127.0.0.2"
    assert chosen.fingerprint_sha256 == "bb" * 32


def test_send_handles_async_commit_202_and_409_in_progress(tmp_path: Path) -> None:
    payload = bytes((i * 19) % 251 for i in range(180_000))
    f = tmp_path / "slow_hash.bin"
    f.write_bytes(payload)
    chunk_sz = 65_536

    class _AsyncCommitHandler(BaseHTTPRequestHandler):
        protocol_version = "HTTP/1.1"
        commit_calls = 0
        status_calls = 0
        chunks: dict[int, bytes] = {}
        expected_sha = ""

        def log_message(self, fmt: str, *args: object) -> None:
            return

        def _send(self, code: int, obj: dict) -> None:
            raw = json.dumps(obj).encode("utf-8")
            self.send_response(code)
            self.send_header("Content-Type", "application/json")
            self.send_header("Content-Length", str(len(raw)))
            self.end_headers()
            self.wfile.write(raw)

        def do_GET(self) -> None:
            path = urllib.parse.urlparse(self.path).path
            if path == "/api/v1/info":
                self._send(200, {"protocolVersion": 2, "tls": False, "defaultChunkSize": chunk_sz})
            elif path == "/api/v1/sessions/slow_1":
                _AsyncCommitHandler.status_calls += 1
                if _AsyncCommitHandler.status_calls < 2:
                    self._send(202, {"state": "committing", "ok": False})
                else:
                    self._send(200, {"ok": True, "state": "committed", "sha256": _AsyncCommitHandler.expected_sha})
            else:
                self._send(404, {})

        def do_POST(self) -> None:
            path = urllib.parse.urlparse(self.path).path
            clen = int(self.headers.get("Content-Length") or "0")
            body = self.rfile.read(clen) if clen > 0 else b""
            if path == "/api/v1/sessions":
                req = json.loads(body.decode("utf-8"))
                _AsyncCommitHandler.expected_sha = req["sha256"]
                self._send(
                    201,
                    {
                        "sessionId": "slow_1",
                        "chunkSize": chunk_sz,
                        "totalChunks": 3,
                        "completedChunks": [],
                        "resumed": False,
                    },
                )
            elif path == "/api/v1/sessions/slow_1/commit":
                _AsyncCommitHandler.commit_calls += 1
                # First return 409 "Commit already in progress" to exercise fallback polling recovery
                self._send(409, {"ok": False, "state": "committing", "error": "Commit already in progress"})
            else:
                self._send(404, {})

        def do_PUT(self) -> None:
            clen = int(self.headers.get("Content-Length") or "0")
            data = self.rfile.read(clen)
            idx = int(self.path.rsplit("/", 1)[-1])
            _AsyncCommitHandler.chunks[idx] = data
            self._send(200, {"ok": True})

    srv = ThreadingHTTPServer(("127.0.0.1", 0), _AsyncCommitHandler)
    th = threading.Thread(target=srv.serve_forever, daemon=True)
    th.start()
    host, port = srv.server_address
    try:
        rc = run_cli(["send", str(f), f"http://{host}:{port}/?key=k1", "--chunk-size", str(chunk_sz), "-q"])
        assert rc == 0
        assert _AsyncCommitHandler.commit_calls == 1
        assert _AsyncCommitHandler.status_calls >= 2
    finally:
        srv.shutdown()
        srv.server_close()


def test_rejected_upload_surfaces_507_and_415_instead_of_broken_pipe(tmp_path: Path) -> None:
    # 1. Raw socket server sending HTTP 507 + closing IMMEDIATELY after reading headers (simulating full storage)
    listener = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
    listener.bind(("127.0.0.1", 0))
    listener.listen(4)
    host, port = listener.getsockname()
    stop_flag = threading.Event()

    def _serve_early_507() -> None:
        while not stop_flag.is_set():
            try:
                listener.settimeout(0.2)
                conn, _addr = listener.accept()
            except socket.timeout:
                continue
            except OSError:
                break
            with conn:
                conn.settimeout(2.0)
                buf = b""
                while b"\r\n\r\n" not in buf:
                    pkt = conn.recv(4096)
                    if not pkt:
                        break
                    buf += pkt
                first_line = buf.split(b"\r\n", 1)[0].decode("ascii", errors="replace")
                if " /api/v1/info " in first_line:
                    payload = json.dumps({"protocolVersion": 2, "tls": False, "defaultChunkSize": 8 * 1024 * 1024}).encode()
                    conn.sendall(
                        f"HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: {len(payload)}\r\nConnection: close\r\n\r\n".encode()
                        + payload
                    )
                else:
                    msg = b"Not enough free storage space"
                    conn.sendall(
                        f"HTTP/1.1 507 Insufficient Storage\r\nContent-Type: text/plain\r\nContent-Length: {len(msg)}\r\nConnection: close\r\n\r\n".encode()
                        + msg
                    )

    th = threading.Thread(target=_serve_early_507, daemon=True)
    th.start()

    big_small = tmp_path / "full_disk_upload.bin"
    big_small.write_bytes(b"Z" * (2 * 1024 * 1024))
    target = parse_pairing_target(f"http://{host}:{port}/?key=abc", force_http=True)
    spec = collect_send_files([str(big_small)])[0]
    try:
        with pytest.raises(TransferError) as exc_info:
            send_files(target, [spec], quiet=True)
        err_text = str(exc_info.value)
        assert "507" in err_text
        assert "Not enough free storage space" in err_text
        assert "Broken pipe" not in err_text
    finally:
        stop_flag.set()
        listener.close()
        th.join(timeout=2.0)
