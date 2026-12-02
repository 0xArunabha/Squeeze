"""Superfast chunked, resumable, TLS-pinned LAN transfer client (`squeeze send` / `squeeze pull`)."""

from __future__ import annotations

import argparse
from concurrent.futures import ThreadPoolExecutor, as_completed
from dataclasses import dataclass, field
import fnmatch
import hashlib
import hmac
import http.client
import json
import mimetypes
from pathlib import Path, PurePosixPath, PureWindowsPath
import select
import socket
import ssl
import struct
import sys
import threading
import time
import urllib.parse

from .types import format_size

DEFAULT_CHUNK_SIZE = 8 * 1024 * 1024  # 8 MB
IO_BUFFER_SIZE = 262_144
MDNS_ADDR = "224.0.0.251"
MDNS_PORT = 5353
MDNS_SERVICE_TYPE = "_squeeze-drop._tcp.local."


class TLSPinningError(RuntimeError):
    """Raised when the remote certificate SHA-256 fingerprint does not match the pinned QR value."""


class TransferAuthError(RuntimeError):
    """Raised when the pairing key or PIN is rejected or locked out."""


class TransferError(RuntimeError):
    """Raised on unrecoverable network or protocol errors during file transfer."""


@dataclass(frozen=True)
class PairingTarget:
    host: str
    port: int
    use_tls: bool
    key: str | None = None
    pin: str | None = None
    fingerprint_sha256: str | None = None

    @property
    def base_url(self) -> str:
        scheme = "https" if self.use_tls else "http"
        return f"{scheme}://{self.host}:{self.port}"


@dataclass(frozen=True)
class MdnsEndpoint:
    service_name: str
    host: str
    port: int
    use_tls: bool
    fingerprint_sha256: str | None = None
    destination_label: str = ""
    txt: dict[str, str] = field(default_factory=dict)


@dataclass
class SendFileSpec:
    path: Path
    file_name: str
    relative_path: str
    size_bytes: int
    mime_type: str


def _looks_like_target_arg(token: str) -> bool:
    low = token.lower().strip()
    return (
        low.startswith("https://")
        or low.startswith("http://")
        or low.startswith("sqz://")
    )


def parse_pairing_target(
    raw: str,
    *,
    key_override: str | None = None,
    pin_override: str | None = None,
    fp_override: str | None = None,
    force_http: bool = False,
) -> PairingTarget:
    text = raw.strip()
    if not text:
        raise ValueError("Empty transfer URL or host")

    # Normalize bare host:port into https:// or http://
    if "://" not in text:
        scheme = "http" if force_http else "https"
        text = f"{scheme}://{text}"

    parsed = urllib.parse.urlparse(text)
    scheme = parsed.scheme.lower()
    if scheme not in ("http", "https", "sqz"):
        raise ValueError(f"Unsupported URL scheme: {parsed.scheme!r}")

    q = urllib.parse.parse_qs(parsed.query, keep_blank_values=False)

    if scheme == "sqz" and (not parsed.hostname or parsed.hostname.lower() == "transfer"):
        host = (q.get("host") or [parsed.hostname or ""])[0]
        port_str = (q.get("port") or [str(parsed.port or 8765)])[0]
        port = int(port_str)
    else:
        host = parsed.hostname or ""
        port = parsed.port or (443 if scheme == "https" else 8765)

    if not host:
        raise ValueError(f"Missing host in transfer URL: {raw!r}")

    key = key_override or (q.get("key") or [None])[0]
    pin = pin_override or (q.get("pin") or [None])[0]
    fp = fp_override or (q.get("fp") or [None])[0]
    if fp:
        fp = fp.strip().lower().replace(":", "")
        if len(fp) != 64 or any(c not in "0123456789abcdef" for c in fp):
            raise ValueError(f"Invalid SHA-256 certificate fingerprint: {fp!r}")

    use_tls = False if (force_http or scheme == "http") else True
    return PairingTarget(
        host=host,
        port=port,
        use_tls=use_tls,
        key=key,
        pin=pin,
        fingerprint_sha256=fp,
    )


def _encode_dns_name(name: str) -> bytes:
    parts = [p for p in name.strip(".").split(".") if p]
    out = bytearray()
    for part in parts:
        raw = part.encode("utf-8")
        out.append(len(raw))
        out.extend(raw)
    out.append(0)
    return bytes(out)


def _build_mdns_ptr_query(service_type: str = MDNS_SERVICE_TYPE) -> bytes:
    # DNS header: ID=0, Flags=0 (standard query), QDCOUNT=1, AN/NS/AR=0
    header = struct.pack("!HHHHHH", 0, 0, 1, 0, 0, 0)
    qname = _encode_dns_name(service_type)
    # QTYPE=PTR(12), QCLASS=IN(1) with unicast-response bit optional (0x0001)
    question = struct.pack("!HH", 12, 1)
    return header + qname + question


def _decode_dns_name(data: bytes, offset: int) -> tuple[str, int]:
    labels: list[str] = []
    seen_offsets: set[int] = set()
    cur = offset
    jumped = False
    end_offset = offset

    while cur < len(data):
        if cur in seen_offsets or len(seen_offsets) > 32:
            raise ValueError("Malformed mDNS pointer loop")
        seen_offsets.add(cur)

        length = data[cur]
        if length == 0:
            if not jumped:
                end_offset = cur + 1
            break
        if (length & 0xC0) == 0xC0:
            if cur + 1 >= len(data):
                raise ValueError("Truncated mDNS name pointer")
            ptr = ((length & 0x3F) << 8) | data[cur + 1]
            if not jumped:
                end_offset = cur + 2
                jumped = True
            cur = ptr
        else:
            cur += 1
            end = cur + length
            if end > len(data):
                raise ValueError("Truncated mDNS label")
            labels.append(data[cur:end].decode("utf-8", errors="replace"))
            cur = end
            if not jumped:
                end_offset = cur

    return ".".join(labels), end_offset


def _parse_mdns_response(packet: bytes) -> list[MdnsEndpoint]:
    """Decode an RFC 6762/6763 DNS-SD response packet into discovered endpoints."""
    if len(packet) < 12:
        return []
    _txid, flags, qdcount, ancount, nscount, arcount = struct.unpack("!HHHHHH", packet[:12])
    if (flags & 0x8000) == 0:
        return []

    offset = 12
    for _ in range(qdcount):
        _, offset = _decode_dns_name(packet, offset)
        offset += 4
        if offset > len(packet):
            return []

    ptr_instances: list[str] = []
    srv_by_instance: dict[str, tuple[int, str]] = {}
    txt_by_instance: dict[str, dict[str, str]] = {}
    a_by_host: dict[str, str] = {}

    total_rr = ancount + nscount + arcount
    for _ in range(total_rr):
        if offset >= len(packet):
            break
        rr_name, offset = _decode_dns_name(packet, offset)
        if offset + 10 > len(packet):
            break
        rtype, _rclass, ttl, rdlength = struct.unpack("!HHIH", packet[offset : offset + 10])
        offset += 10
        rdata_start = offset
        rdata_end = offset + rdlength
        if rdata_end > len(packet):
            break
        offset = rdata_end
        if ttl == 0:
            continue

        if rtype == 12 and rr_name.lower() == MDNS_SERVICE_TYPE.rstrip("."):
            inst_name, _ = _decode_dns_name(packet, rdata_start)
            if inst_name not in ptr_instances:
                ptr_instances.append(inst_name)
        elif rtype == 33 and rdlength >= 6:  # SRV
            _prio, _weight, port = struct.unpack("!HHH", packet[rdata_start : rdata_start + 6])
            target, _ = _decode_dns_name(packet, rdata_start + 6)
            srv_by_instance[rr_name] = (port, target)
        elif rtype == 16:  # TXT
            kv: dict[str, str] = {}
            pos = rdata_start
            while pos < rdata_end:
                slen = packet[pos]
                pos += 1
                if pos + slen > rdata_end:
                    break
                entry = packet[pos : pos + slen].decode("utf-8", errors="replace")
                pos += slen
                if "=" in entry:
                    k, v = entry.split("=", 1)
                    kv[k] = v
            txt_by_instance[rr_name] = kv
        elif rtype == 1 and rdlength == 4:  # A
            ip = socket.inet_ntoa(packet[rdata_start:rdata_end])
            a_by_host[rr_name] = ip

    instances = ptr_instances or [k for k in srv_by_instance if "_squeeze-drop._tcp" in k.lower()]
    endpoints: list[MdnsEndpoint] = []
    for inst in instances:
        srv = srv_by_instance.get(inst)
        if not srv:
            continue
        port, target_host = srv
        ip = a_by_host.get(target_host) or a_by_host.get(target_host.lower())
        if not ip:
            continue
        txt = txt_by_instance.get(inst, {})
        short_name = inst.split("._squeeze-drop._tcp", 1)[0]
        use_tls = txt.get("tls", "1") != "0"
        fp = txt.get("fp")
        if fp:
            fp = fp.strip().lower()
        endpoints.append(
            MdnsEndpoint(
                service_name=short_name,
                host=ip,
                port=port,
                use_tls=use_tls,
                fingerprint_sha256=fp,
                destination_label=txt.get("dest", ""),
                txt=txt,
            )
        )
    return endpoints


def discover_mdns_phones(timeout: float = 1.6) -> list[MdnsEndpoint]:
    """Query local subnets via UDP mDNS for Squeeze Android transfer endpoints."""
    query = _build_mdns_ptr_query(MDNS_SERVICE_TYPE)
    sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM, socket.IPPROTO_UDP)
    found: dict[tuple[str, int], MdnsEndpoint] = {}
    try:
        sock.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
        sock.setsockopt(socket.IPPROTO_IP, socket.IP_MULTICAST_TTL, 255)
        sock.bind(("", 0))
        sock.settimeout(0.25)

        local_ips: set[str] = {"0.0.0.0"}
        try:
            _, _, addrs = socket.gethostbyname_ex(socket.gethostname())
            for ip in addrs:
                if ip and not ip.startswith("127."):
                    local_ips.add(ip)
        except OSError:
            pass

        for lip in local_ips:
            try:
                sock.setsockopt(socket.IPPROTO_IP, socket.IP_MULTICAST_IF, socket.inet_aton(lip))
                sock.sendto(query, (MDNS_ADDR, MDNS_PORT))
            except OSError:
                continue

        deadline = time.monotonic() + max(0.3, timeout)
        while time.monotonic() < deadline:
            try:
                pkt, _addr = sock.recvfrom(8192)
            except socket.timeout:
                continue
            except OSError:
                break
            for ep in _parse_mdns_response(pkt):
                found[(ep.host, ep.port)] = ep
    finally:
        sock.close()
    return list(found.values())


class PinnedHTTPSConnection(http.client.HTTPSConnection):
    """HTTPSConnection verifying the exact SHA-256 DER leaf cert before any HTTP byte is sent."""

    def __init__(
        self,
        host: str,
        port: int,
        expected_fingerprint_sha256: str | None,
        allow_unpinned: bool = False,
        timeout: float = 30.0,
    ) -> None:
        ctx = ssl.SSLContext(ssl.PROTOCOL_TLS_CLIENT)
        ctx.check_hostname = False
        ctx.verify_mode = ssl.CERT_NONE
        super().__init__(host=host, port=port, timeout=timeout, context=ctx)
        self.expected_fingerprint_sha256 = expected_fingerprint_sha256.lower() if expected_fingerprint_sha256 else None
        self.allow_unpinned = allow_unpinned
        self.observed_fingerprint: str | None = None

    def connect(self) -> None:
        super().connect()
        assert self.sock is not None
        der = self.sock.getpeercert(binary_form=True)
        if not der:
            self.close()
            raise TLSPinningError("Peer did not present an X.509 certificate")
        actual = hashlib.sha256(der).hexdigest().lower()
        self.observed_fingerprint = actual
        if self.expected_fingerprint_sha256 is not None:
            if not hmac.compare_digest(actual, self.expected_fingerprint_sha256):
                self.close()
                raise TLSPinningError(
                    f"TLS certificate fingerprint mismatch: expected {self.expected_fingerprint_sha256[:16]}..., "
                    f"got {actual[:16]}..."
                )
        elif not self.allow_unpinned:
            self.close()
            raise TLSPinningError(
                "Refusing unpinned HTTPS connection (pass full QR URL with ?fp=..., --fp, or --trust-lan)"
            )


class TransferClient:
    """Thread-safe keep-alive HTTP/HTTPS client with TLS pinning and automatic retry."""

    def __init__(
        self,
        target: PairingTarget,
        *,
        allow_unpinned: bool = False,
        timeout: float = 30.0,
    ) -> None:
        self.target = target
        self.allow_unpinned = allow_unpinned
        self.timeout = timeout
        self._tls_local = threading.local()

    def _new_conn(self, timeout: float | None = None) -> http.client.HTTPConnection:
        req_timeout = self.timeout if timeout is None else timeout
        if self.target.use_tls:
            conn: http.client.HTTPConnection = PinnedHTTPSConnection(
                host=self.target.host,
                port=self.target.port,
                expected_fingerprint_sha256=self.target.fingerprint_sha256,
                allow_unpinned=self.allow_unpinned,
                timeout=req_timeout,
            )
        else:
            conn = http.client.HTTPConnection(
                host=self.target.host,
                port=self.target.port,
                timeout=req_timeout,
            )
        conn.connect()
        return conn

    def _get_conn(self, timeout: float | None = None) -> http.client.HTTPConnection:
        conn = getattr(self._tls_local, "conn", None)
        if conn is None or conn.sock is None:
            conn = self._new_conn(timeout=timeout)
            self._tls_local.conn = conn
        elif timeout is not None:
            conn.timeout = timeout
            try:
                conn.sock.settimeout(timeout)
            except OSError:
                self._reset_conn()
                conn = self._new_conn(timeout=timeout)
                self._tls_local.conn = conn
        return conn

    def _reset_conn(self) -> None:
        conn = getattr(self._tls_local, "conn", None)
        self._tls_local.conn = None
        if conn is not None:
            try:
                conn.close()
            except Exception:
                pass

    def _auth_headers(self) -> dict[str, str]:
        headers: dict[str, str] = {}
        if self.target.key:
            headers["X-Squeeze-Key"] = self.target.key
        if self.target.pin:
            headers["X-Squeeze-Pin"] = self.target.pin
        return headers

    def _try_read_early_response(
        self,
        conn: http.client.HTTPConnection | None,
    ) -> tuple[int, dict[str, str], bytes] | None:
        """Read any server HTTP error already queued on the socket after a send failure."""
        if conn is None or conn.sock is None:
            return None
        try:
            conn.sock.settimeout(2.0)
            resp = conn.getresponse()
            data = resp.read()
            headers = {k.lower(): v for k, v in resp.getheaders()}
            return resp.status, headers, data
        except Exception:
            return None

    def _raise_for_http_error(self, status: int, data: bytes, context: str) -> None:
        detail = data.decode("utf-8", errors="replace").strip()
        if status == 401:
            raise TransferAuthError(detail or "Unauthorized")
        if status == 429:
            raise TransferAuthError(detail or "Rate limited (429)")
        if status >= 400:
            raise TransferError(f"{context} (HTTP {status}): {detail or 'rejected by server'}")

    def _has_early_response(self, conn: http.client.HTTPConnection, timeout: float = 0.0) -> bool:
        """Check whether the server has already sent an early HTTP error before request upload completes."""
        sock = conn.sock
        if sock is None:
            return False
        try:
            pending_fn = getattr(sock, "pending", None)
            if callable(pending_fn) and pending_fn() > 0:
                return True
            readable, _, _ = select.select([sock], [], [], timeout)
            return bool(readable)
        except Exception:
            return False

    def request(
        self,
        method: str,
        path: str,
        body: bytes | None = None,
        headers: dict[str, str] | None = None,
        retries: int = 3,
        timeout: float | None = None,
    ) -> tuple[int, dict[str, str], bytes]:
        last_exc: Exception | None = None
        req_headers = self._auth_headers()
        if headers:
            req_headers.update(headers)
        if body is not None:
            req_headers.setdefault("Content-Length", str(len(body)))

        write_slice_sz = 65_536
        for attempt in range(max(1, retries)):
            conn: http.client.HTTPConnection | None = None
            try:
                conn = self._get_conn(timeout=timeout)
                conn.putrequest(method, path)
                for k, v in req_headers.items():
                    conn.putheader(k, v)
                conn.endheaders()
                if body:
                    view = memoryview(body)
                    for slice_idx, offset in enumerate(range(0, len(view), write_slice_sz)):
                        poll_t = 0.001 if (slice_idx == 0 and len(view) > write_slice_sz) else 0.0
                        if self._has_early_response(conn, timeout=poll_t):
                            break
                        conn.send(view[offset:offset + write_slice_sz])
                resp = conn.getresponse()
                data = resp.read()
                resp_headers = {k.lower(): v for k, v in resp.getheaders()}
                status = resp.status
                if resp_headers.get("connection", "").lower() == "close":
                    self._reset_conn()
                elif timeout is not None and conn.sock is not None:
                    conn.timeout = self.timeout
                    try:
                        conn.sock.settimeout(self.timeout)
                    except OSError:
                        self._reset_conn()
                if status == 401:
                    raise TransferAuthError(data.decode("utf-8", errors="replace") or "Unauthorized")
                if status == 429:
                    raise TransferAuthError(data.decode("utf-8", errors="replace") or "Rate limited (429)")
                if status in (404, 409, 415, 422, 507) and body and len(body) > write_slice_sz:
                    # Early server rejection on large payload/chunk: surface immediately without retry
                    return status, resp_headers, data
                return status, resp_headers, data
            except (TLSPinningError, TransferAuthError, TransferError):
                self._reset_conn()
                raise
            except (OSError, http.client.HTTPException, ssl.SSLError) as exc:
                early = self._try_read_early_response(conn)
                self._reset_conn()
                if early is not None:
                    e_status, e_hdrs, e_data = early
                    self._raise_for_http_error(e_status, e_data, f"Request {method} {path} rejected")
                    return e_status, e_hdrs, e_data
                last_exc = exc
                if attempt + 1 < retries:
                    time.sleep(0.35 * (attempt + 1))
        raise TransferError(f"Transfer request {method} {path} failed: {last_exc}")

    def request_json(
        self,
        method: str,
        path: str,
        payload: dict | None = None,
        *,
        retries: int = 3,
        timeout: float | None = None,
    ) -> tuple[int, dict]:
        raw_body = json.dumps(payload).encode("utf-8") if payload is not None else None
        headers = {"Content-Type": "application/json"} if raw_body is not None else None
        status, _hdrs, data = self.request(
            method,
            path,
            body=raw_body,
            headers=headers,
            retries=retries,
            timeout=timeout,
        )
        decoded = json.loads(data.decode("utf-8")) if data else {}
        return status, decoded

    def stream_upload_file(
        self,
        spec: SendFileSpec,
        file_sha256: str,
    ) -> dict:
        headers = {
            **self._auth_headers(),
            "Content-Type": spec.mime_type,
            "Content-Length": str(spec.size_bytes),
            "X-File-Name": urllib.parse.quote(spec.file_name, safe=""),
            "X-Relative-Path": urllib.parse.quote(spec.relative_path, safe="/"),
            "X-Sha256": file_sha256,
        }
        stream_slice_sz = 65_536
        for attempt in range(3):
            conn: http.client.HTTPConnection | None = None
            try:
                conn = self._get_conn()
                conn.putrequest("POST", "/upload")
                for k, v in headers.items():
                    conn.putheader(k, v)
                conn.endheaders()
                with spec.path.open("rb") as fh:
                    first = True
                    while True:
                        buf = fh.read(stream_slice_sz)
                        if not buf:
                            break
                        if self._has_early_response(conn, timeout=0.001 if first else 0.0):
                            break
                        first = False
                        conn.send(buf)
                resp = conn.getresponse()
                data = resp.read()
                resp_headers = {k.lower(): v for k, v in resp.getheaders()}
                if resp_headers.get("connection", "").lower() == "close":
                    self._reset_conn()
                if resp.status in (401, 429):
                    raise TransferAuthError(data.decode("utf-8", errors="replace"))
                if resp.status < 200 or resp.status >= 300:
                    raise TransferError(
                        f"Upload failed for {spec.file_name} (HTTP {resp.status}): {data.decode('utf-8', errors='replace')}"
                    )
                return json.loads(data.decode("utf-8"))
            except (TLSPinningError, TransferAuthError, TransferError):
                raise
            except (OSError, http.client.HTTPException, ssl.SSLError) as exc:
                early = self._try_read_early_response(conn)
                self._reset_conn()
                if early is not None:
                    e_status, _e_hdrs, e_data = early
                    self._raise_for_http_error(e_status, e_data, f"Upload failed for {spec.file_name}")
                    return json.loads(e_data.decode("utf-8")) if e_data else {}
                if attempt + 1 >= 3:
                    raise TransferError(f"Stream upload failed for {spec.file_name}: {exc}") from exc
                time.sleep(0.35 * (attempt + 1))
        raise TransferError(f"Stream upload failed for {spec.file_name}")

    def pull_file_stream(
        self,
        file_id: str,
        dest_file: Path,
        expected_total: int,
        expected_sha256: str | None = None,
        resume: bool = True,
        on_bytes: callable | None = None,
    ) -> tuple[int, str]:
        """Download a pullable phone file using HTTP Range resume when a partial file exists."""
        part_file = dest_file.with_name(dest_file.name + ".part")
        existing = part_file.stat().st_size if (resume and part_file.exists()) else 0
        if existing >= expected_total and expected_total > 0:
            if expected_sha256 and hmac.compare_digest(compute_file_sha256(part_file), expected_sha256.lower()):
                part_file.replace(dest_file)
                return dest_file.stat().st_size, expected_sha256.lower()
            existing = 0

        dest_file.parent.mkdir(parents=True, exist_ok=True)
        headers = self._auth_headers()
        if existing > 0 and expected_total > 0:
            headers["Range"] = f"bytes={existing}-"

        encoded_id = urllib.parse.quote(file_id, safe="")
        conn = self._get_conn()
        try:
            conn.request("GET", f"/api/v1/files/{encoded_id}", headers=headers)
            resp = conn.getresponse()
            if resp.status in (401, 429):
                msg = resp.read().decode("utf-8", errors="replace")
                raise TransferAuthError(msg)
            if resp.status == 416 and existing == expected_total and existing > 0:
                resp.read()
            elif resp.status not in (200, 206):
                msg = resp.read().decode("utf-8", errors="replace")
                raise TransferError(f"Download failed (HTTP {resp.status}): {msg}")
            else:
                mode = "ab" if (resp.status == 206 and existing > 0) else "wb"
                if mode == "wb":
                    existing = 0
                with part_file.open(mode) as fh:
                    while True:
                        chunk = resp.read(IO_BUFFER_SIZE)
                        if not chunk:
                            break
                        fh.write(chunk)
                        if on_bytes:
                            on_bytes(len(chunk))
            if dict(resp.getheaders()).get("Connection", "").lower() == "close":
                self._reset_conn()
        except Exception:
            self._reset_conn()
            raise

        actual_sha = compute_file_sha256(part_file)
        if expected_sha256 and not hmac.compare_digest(actual_sha, expected_sha256.lower()):
            raise TransferError(
                f"Downloaded SHA-256 mismatch for {dest_file.name}: expected {expected_sha256}, got {actual_sha}"
            )
        part_file.replace(dest_file)
        return dest_file.stat().st_size, actual_sha


def compute_file_sha256(path: Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as fh:
        while True:
            buf = fh.read(IO_BUFFER_SIZE)
            if not buf:
                break
            h.update(buf)
    return h.hexdigest().lower()


def collect_send_files(
    paths: list[str],
    *,
    recursive: bool = True,
    flat: bool = False,
) -> list[SendFileSpec]:
    specs: list[SendFileSpec] = []
    seen: set[Path] = set()

    def _add(p: Path, rel_root: Path | None) -> None:
        resolved = p.resolve()
        if resolved in seen or not resolved.is_file():
            return
        seen.add(resolved)
        size = resolved.stat().st_size
        if size <= 0:
            return
        mime, _ = mimetypes.guess_type(resolved.name)
        if flat or rel_root is None:
            rel_str = resolved.name
        else:
            try:
                rel_str = resolved.relative_to(rel_root).as_posix()
            except ValueError:
                rel_str = resolved.name
        specs.append(
            SendFileSpec(
                path=resolved,
                file_name=resolved.name,
                relative_path=rel_str,
                size_bytes=size,
                mime_type=mime or "application/octet-stream",
            )
        )

    for raw in paths:
        p = Path(raw)
        if not p.exists():
            raise FileNotFoundError(f"Path not found: {raw}")
        if p.is_dir():
            base = p.resolve().parent
            iterator = p.rglob("*") if recursive else p.glob("*")
            for child in sorted(iterator):
                if child.is_file():
                    _add(child, None if flat else base)
        else:
            _add(p, None)
    return specs


_IO_PRINT_LOCK = threading.Lock()


def _print_progress_line(msg: str, quiet: bool) -> None:
    if quiet:
        return
    with _IO_PRINT_LOCK:
        if sys.stdout.isatty():
            padded = msg[:100].ljust(100)
            sys.stdout.write(f"\r{padded}")
            sys.stdout.flush()
        else:
            print(msg)


def _clear_progress_line(quiet: bool) -> None:
    if not quiet and sys.stdout.isatty():
        with _IO_PRINT_LOCK:
            sys.stdout.write("\r" + " " * 100 + "\r")
            sys.stdout.flush()


def send_files(
    target: PairingTarget,
    files: list[SendFileSpec],
    *,
    workers: int = 4,
    chunk_size: int = DEFAULT_CHUNK_SIZE,
    allow_unpinned: bool = False,
    trigger_squeeze: bool = False,
    quiet: bool = False,
) -> list[dict]:
    if not files:
        raise ValueError("No non-empty files found to send")

    client = TransferClient(target, allow_unpinned=allow_unpinned)
    status, info = client.request_json("GET", "/api/v1/info")
    if status != 200:
        raise TransferError(f"Handshake /api/v1/info failed (HTTP {status})")

    server_chunk = int(info.get("defaultChunkSize") or chunk_size)
    effective_chunk = chunk_size if chunk_size != DEFAULT_CHUNK_SIZE else server_chunk
    effective_chunk = max(65_536, min(32 * 1024 * 1024, effective_chunk))
    dest_label = info.get("destinationLabel") or info.get("destination") or "Downloads/Squeeze"

    if not quiet:
        proto = "TLS-pinned" if target.use_tls else "HTTP"
        print(f"Connected to {target.host}:{target.port} ({proto}) -> {dest_label}")

    total_bytes = sum(f.size_bytes for f in files)
    results: list[dict] = []
    started_at = time.monotonic()
    bytes_sent_total = 0
    bytes_lock = threading.Lock()

    def _add_progress(n: int, current_name: str) -> None:
        nonlocal bytes_sent_total
        with bytes_lock:
            bytes_sent_total += n
            done = bytes_sent_total
        elapsed = max(0.05, time.monotonic() - started_at)
        speed_mbs = (done / (1024 * 1024)) / elapsed
        pct = min(100.0, (done / max(1, total_bytes)) * 100.0)
        _print_progress_line(
            f"Sending {current_name}: {pct:5.1f}% ({format_size(done)}/{format_size(total_bytes)}) • {speed_mbs:.1f} MB/s",
            quiet=quiet,
        )

    small_files = [f for f in files if f.size_bytes <= effective_chunk]
    large_files = [f for f in files if f.size_bytes > effective_chunk]

    # Fast concurrent stream uploads for files <= chunk_size
    if small_files:
        def _send_small(spec: SendFileSpec) -> dict:
            sha = compute_file_sha256(spec.path)
            res = client.stream_upload_file(spec, sha)
            _add_progress(spec.size_bytes, spec.file_name)
            return res

        with ThreadPoolExecutor(max_workers=max(1, min(workers, len(small_files)))) as pool:
            futs = [pool.submit(_send_small, s) for s in small_files]
            for fut in as_completed(futs):
                results.append(fut.result())

    # Parallel 8 MB chunked resumable uploads for large files
    for spec in large_files:
        full_sha = compute_file_sha256(spec.path)
        s_status, sess = client.request_json(
            "POST",
            "/api/v1/sessions",
            {
                "fileName": spec.file_name,
                "relativePath": spec.relative_path,
                "mimeType": spec.mime_type,
                "totalSize": spec.size_bytes,
                "chunkSize": effective_chunk,
                "sha256": full_sha,
            },
        )
        if s_status not in (200, 201):
            raise TransferError(f"Failed to open upload session for {spec.file_name}: {sess}")

        session_id = sess["sessionId"]
        csize = int(sess["chunkSize"])
        total_chunks = int(sess["totalChunks"])
        completed = set(int(i) for i in sess.get("completedChunks", []))
        resumed = bool(sess.get("resumed"))

        if completed:
            resumed_bytes = sum(
                min(csize, spec.size_bytes - idx * csize)
                for idx in completed
                if 0 <= idx < total_chunks
            )
            _add_progress(resumed_bytes, spec.file_name)
            if not quiet and resumed:
                _clear_progress_line(quiet)
                print(f"  [RESUME] {spec.file_name}: skipping {len(completed)}/{total_chunks} completed chunks")

        pending_indices = [idx for idx in range(total_chunks) if idx not in completed]

        def _upload_chunk(chunk_idx: int) -> None:
            offset = chunk_idx * csize
            with spec.path.open("rb") as fh:
                fh.seek(offset)
                chunk_bytes = fh.read(csize)
            chunk_sha = hashlib.sha256(chunk_bytes).hexdigest().lower()
            put_status, _hdrs, put_body = client.request(
                "PUT",
                f"/api/v1/sessions/{session_id}/chunks/{chunk_idx}",
                body=chunk_bytes,
                headers={"X-Chunk-Sha256": chunk_sha},
            )
            if put_status != 200:
                raise TransferError(
                    f"Chunk {chunk_idx} failed for {spec.file_name} (HTTP {put_status}): "
                    f"{put_body.decode('utf-8', errors='replace')}"
                )
            _add_progress(len(chunk_bytes), spec.file_name)

        if pending_indices:
            with ThreadPoolExecutor(max_workers=max(1, min(workers, len(pending_indices)))) as pool:
                chunk_futs = [pool.submit(_upload_chunk, idx) for idx in pending_indices]
                for fut in as_completed(chunk_futs):
                    fut.result()

        commit_resp = _commit_and_wait(
            client,
            session_id=session_id,
            spec=spec,
            quiet=quiet,
        )
        results.append(commit_resp)

    _clear_progress_line(quiet)
    elapsed = max(0.01, time.monotonic() - started_at)
    avg_mbs = (total_bytes / (1024 * 1024)) / elapsed
    if not quiet:
        print(
            f"Sent {len(files)} file(s) ({format_size(total_bytes)}) in {elapsed:.2f}s "
            f"({avg_mbs:.1f} MB/s average)"
        )

    if trigger_squeeze:
        sq_status, sq_body = client.request_json("POST", "/squeeze", {})
        if not quiet:
            if sq_status in (200, 202):
                print("Triggered Squeeze batch compression on phone.")
            else:
                print(f"Could not trigger remote squeeze ({sq_status}): {sq_body}", file=sys.stderr)

    return results


def format_short_fingerprint(fp_hex: str | None) -> str:
    """Format a hex SHA-256 certificate digest identically to the Android Transfer dialog."""
    clean = (fp_hex or "").strip().lower().replace(":", "")
    if not clean:
        return "(none)"
    return ":".join(clean[i:i + 2].upper() for i in range(0, min(16, len(clean)), 2))


def resolve_safe_pull_dest(out_dir: Path, raw_name: str, raw_relative_path: str | None) -> Path:
    """Resolve a remote file destination strictly inside out_dir, rejecting roots, drives, and traversal."""
    out_root = out_dir.resolve()

    def _validate_rel_segments(raw_val: str) -> list[str]:
        normalized = raw_val.strip()
        if not normalized:
            return []
        if "\x00" in normalized:
            raise TransferError(f"Unsafe null byte in remote path: {raw_val!r}")
        if normalized.startswith(("/", "\\", "~")):
            raise TransferError(f"Refusing rooted remote path outside output folder: {raw_val!r}")
        win_path = PureWindowsPath(normalized)
        posix_path = PurePosixPath(normalized)
        if win_path.drive or win_path.root or posix_path.is_absolute():
            raise TransferError(f"Refusing absolute or drive-letter remote path: {raw_val!r}")
        first_seg = normalized.replace("\\", "/").split("/", 1)[0]
        if ":" in first_seg:
            raise TransferError(f"Refusing drive-prefixed remote path: {raw_val!r}")
        raw_parts = [p for p in normalized.replace("\\", "/").split("/") if p != ""]
        for seg in raw_parts:
            if seg in (".", "..") or "\x00" in seg:
                raise TransferError(f"Refusing path traversal segment {seg!r} in {raw_val!r}")
        return raw_parts

    name_clean = (raw_name or "").strip()
    if not name_clean:
        name_clean = "download"
    else:
        name_parts = _validate_rel_segments(name_clean)
        if len(name_parts) != 1:
            raise TransferError(f"Refusing multi-segment file name: {raw_name!r}")
        name_clean = name_parts[0]
        if PureWindowsPath(name_clean).drive or PureWindowsPath(name_clean).root:
            raise TransferError(f"Refusing unsafe file name: {raw_name!r}")

    rel_parts = _validate_rel_segments(raw_relative_path or "")
    rel_dirs = rel_parts[:-1] if len(rel_parts) > 1 else []
    dest = out_root.joinpath(*rel_dirs, name_clean).resolve()
    if dest == out_root or not dest.is_relative_to(out_root):
        raise TransferError(f"Refusing path escaping output directory: {dest}")
    return dest


def _commit_and_wait(
    client: TransferClient,
    *,
    session_id: str,
    spec: SendFileSpec,
    quiet: bool,
    poll_interval: float = 1.2,
) -> dict:
    """Commit a chunked upload session with size-scaled timeout and async 202/409 status polling."""
    commit_timeout = max(120.0, 60.0 + (spec.size_bytes / (20 * 1024 * 1024)))
    deadline = time.monotonic() + commit_timeout

    def _is_in_progress(status_code: int, payload: dict) -> bool:
        if status_code == 202:
            return True
        if status_code == 409:
            state = str(payload.get("state", "")).lower()
            err = str(payload.get("error", "")).lower()
            return state == "committing" or "in progress" in err or "committing" in err
        return str(payload.get("state", "")).lower() == "committing"

    try:
        c_status, commit_resp = client.request_json(
            "POST",
            f"/api/v1/sessions/{session_id}/commit",
            {},
            retries=1,
            timeout=commit_timeout,
        )
    except TransferError as exc:
        # Large files may still be hashing on slow phone storage if read timed out; poll status before failing
        if "timed out" not in str(exc).lower() and "timeout" not in str(exc).lower():
            raise
        c_status, commit_resp = 202, {"state": "committing"}

    if c_status == 200 and commit_resp.get("ok"):
        return commit_resp

    if not _is_in_progress(c_status, commit_resp):
        raise TransferError(f"Commit verification failed for {spec.file_name}: {commit_resp}")

    while time.monotonic() < deadline:
        _print_progress_line(f"Verifying {spec.file_name} on phone...", quiet=quiet)
        time.sleep(min(poll_interval, max(0.05, deadline - time.monotonic())))
        s_status, status_resp = client.request_json(
            "GET",
            f"/api/v1/sessions/{session_id}",
            retries=3,
            timeout=30.0,
        )
        state = str(status_resp.get("state", "")).lower()
        if s_status == 200 and (status_resp.get("ok") or state == "committed"):
            return status_resp
        if state == "failed":
            raise TransferError(f"Commit verification failed for {spec.file_name}: {status_resp}")
        if s_status not in (200, 202) and state not in ("committing", "uploading"):
            raise TransferError(f"Commit status check failed for {spec.file_name}: {status_resp}")

    raise TransferError(f"Commit verification timed out after {int(commit_timeout)}s for {spec.file_name}")


def pull_files(
    target: PairingTarget,
    out_dir: Path,
    *,
    pattern: str = "*",
    list_only: bool = False,
    workers: int = 4,
    resume: bool = True,
    force: bool = False,
    allow_unpinned: bool = False,
    quiet: bool = False,
) -> list[Path]:
    client = TransferClient(target, allow_unpinned=allow_unpinned)
    status, listing = client.request_json("GET", "/api/v1/files")
    if status != 200:
        raise TransferError(f"Failed to list phone files (HTTP {status})")

    items = listing.get("files", [])
    matched = [
        it for it in items
        if fnmatch.fnmatch(it.get("name", ""), pattern) or fnmatch.fnmatch(it.get("relativePath", ""), pattern)
    ]

    if list_only:
        if not quiet:
            if not matched:
                print("No files available on phone.")
            for it in matched:
                src = it.get("source", "")
                print(f"  {it['id']}: {it['name']} ({format_size(int(it['sizeBytes']))}) [{src}]")
        return []

    if not matched:
        if not quiet:
            print("No matching files on phone to pull.")
        return []

    out_dir.mkdir(parents=True, exist_ok=True)
    pulled_paths: list[Path] = []
    total_bytes = sum(int(it.get("sizeBytes") or 0) for it in matched)
    done_bytes = 0
    done_lock = threading.Lock()
    started_at = time.monotonic()

    def _pull_one(item: dict) -> Path | None:
        nonlocal done_bytes
        dest_path = resolve_safe_pull_dest(out_dir, item.get("name", ""), item.get("relativePath"))
        name = dest_path.name
        if dest_path.exists() and not force:
            if dest_path.stat().st_size == int(item["sizeBytes"]):
                if not quiet:
                    _clear_progress_line(quiet)
                    print(f"  [SKIP] {dest_path.name} already exists (pass --force to re-download)")
                return dest_path

        def _on_bytes(n: int) -> None:
            nonlocal done_bytes
            with done_lock:
                done_bytes += n
                cur = done_bytes
            elapsed = max(0.05, time.monotonic() - started_at)
            mbs = (cur / (1024 * 1024)) / elapsed
            pct = min(100.0, (cur / max(1, total_bytes)) * 100.0)
            _print_progress_line(
                f"Pulling {name}: {pct:5.1f}% ({format_size(cur)}/{format_size(total_bytes)}) • {mbs:.1f} MB/s",
                quiet=quiet,
            )

        expected_sha = item.get("sha256") or None
        client.pull_file_stream(
            file_id=item["id"],
            dest_file=dest_path,
            expected_total=int(item["sizeBytes"]),
            expected_sha256=expected_sha,
            resume=resume,
            on_bytes=_on_bytes,
        )
        return dest_path

    with ThreadPoolExecutor(max_workers=max(1, min(workers, len(matched)))) as pool:
        futs = [pool.submit(_pull_one, it) for it in matched]
        for fut in as_completed(futs):
            res = fut.result()
            if res is not None:
                pulled_paths.append(res)

    _clear_progress_line(quiet)
    elapsed = max(0.01, time.monotonic() - started_at)
    if not quiet:
        print(f"Pulled {len(pulled_paths)} file(s) ({format_size(total_bytes)}) in {elapsed:.2f}s -> {out_dir}")
    return pulled_paths


def _resolve_target(args: argparse.Namespace, explicit_url: str | None) -> PairingTarget:
    use_mdns = getattr(args, "discover", False) or getattr(args, "mdns", False) or not explicit_url
    parsed_explicit = (
        parse_pairing_target(
            explicit_url,
            key_override=args.key,
            pin_override=args.pin,
            fp_override=args.fp,
            force_http=args.http,
        )
        if explicit_url
        else None
    )

    if use_mdns:
        endpoints = discover_mdns_phones()
        expected_fp = args.fp or (parsed_explicit.fingerprint_sha256 if parsed_explicit else None)
        if expected_fp:
            expected_fp = expected_fp.strip().lower()
        effective_key = args.key or (parsed_explicit.key if parsed_explicit else None)
        effective_pin = args.pin or (parsed_explicit.pin if parsed_explicit else None)

        if (effective_key or effective_pin) and not expected_fp:
            raise TransferAuthError(
                "Refusing to send --key or --pin to an unverified mDNS-discovered fingerprint. "
                "Pass the QR pairing URL (with ?fp=...) or --fp <sha256>."
            )

        if endpoints:
            if expected_fp:
                matching = [ep for ep in endpoints if ep.fingerprint_sha256 == expected_fp]
                if not matching:
                    if parsed_explicit is not None:
                        return parsed_explicit
                    raise TLSPinningError(
                        "No mDNS device matched expected certificate fingerprint "
                        f"{format_short_fingerprint(expected_fp)}."
                    )
                chosen = matching[0]
                return PairingTarget(
                    host=chosen.host,
                    port=chosen.port,
                    use_tls=False if args.http else chosen.use_tls,
                    key=effective_key,
                    pin=effective_pin,
                    fingerprint_sha256=expected_fp,
                )

            # Unpinned mDNS discovery: never auto-trust first responder; ask user when multiple or confirm identity
            candidates = endpoints
            chosen: MdnsEndpoint
            if len(candidates) > 1:
                if not sys.stdin.isatty():
                    summary = ", ".join(
                        f"{ep.service_name} ({ep.host}:{ep.port}, {format_short_fingerprint(ep.fingerprint_sha256)})"
                        for ep in candidates
                    )
                    raise TLSPinningError(
                        f"Multiple Squeeze devices found via mDNS: {summary}. Pass the QR pairing URL or --fp <sha256>."
                    )
                print("Multiple Squeeze devices found on LAN:")
                for idx, ep in enumerate(candidates, start=1):
                    fp_label = format_short_fingerprint(ep.fingerprint_sha256) if ep.use_tls else "HTTP (unencrypted)"
                    print(f"  [{idx}] {ep.service_name} ({ep.host}:{ep.port}) — TLS SHA-256: {fp_label}")
                while True:
                    raw_pick = input(f"Select device [1-{len(candidates)}] (or q to cancel): ").strip().lower()
                    if raw_pick in ("q", "quit", ""):
                        raise TLSPinningError("Device selection cancelled.")
                    if raw_pick.isdigit() and 1 <= int(raw_pick) <= len(candidates):
                        chosen = candidates[int(raw_pick) - 1]
                        break
                    print(f"Please enter a number from 1 to {len(candidates)} or 'q'.")
            else:
                chosen = candidates[0]

            if not getattr(args, "trust_lan", False):
                fp_label = format_short_fingerprint(chosen.fingerprint_sha256) if chosen.use_tls else "HTTP (no TLS)"
                if not sys.stdin.isatty():
                    raise TLSPinningError(
                        f"Discovered unverified mDNS device {chosen.service_name} ({chosen.host}:{chosen.port}, "
                        f"TLS SHA-256: {fp_label}). Pass the QR pairing URL, --fp <sha256>, or run interactively to confirm."
                    )
                print(f"Discovered device: {chosen.service_name} ({chosen.host}:{chosen.port})")
                print(f"TLS SHA-256:       {fp_label}")
                confirm = input("Connect to this device? [y/N]: ").strip().lower()
                if confirm not in ("y", "yes"):
                    raise TLSPinningError("Connection aborted: mDNS device not confirmed.")

            return PairingTarget(
                host=chosen.host,
                port=chosen.port,
                use_tls=False if args.http else chosen.use_tls,
                key=None,
                pin=None,
                fingerprint_sha256=chosen.fingerprint_sha256,
            )

        if parsed_explicit is not None:
            return parsed_explicit
        raise TransferError(
            "No Squeeze device found via mDNS (_squeeze-drop._tcp). Pass the QR pairing URL explicitly."
        )

    assert parsed_explicit is not None
    return parsed_explicit


def _add_connection_flags(parser: argparse.ArgumentParser) -> None:
    parser.add_argument("-t", "--to-url", dest="to_url", help="Pairing QR URL or host:port from phone")
    parser.add_argument("--discover", action="store_true", help="Discover phone over mDNS (_squeeze-drop._tcp)")
    parser.add_argument("--mdns", action="store_true", help="Refresh host IP via mDNS while keeping URL credentials")
    parser.add_argument("--key", help="One-time pairing key (if not included in URL)")
    parser.add_argument("--pin", help="8-digit fallback PIN (if using Browser HTTP mode)")
    parser.add_argument("--fp", help="Expected certificate SHA-256 hex fingerprint for TLS pinning")
    parser.add_argument("--http", action="store_true", help="Force plain HTTP (browser fallback port)")
    parser.add_argument(
        "--trust-lan",
        action="store_true",
        help="Allow TLS without certificate fingerprint pinning (not recommended unless using raw mDNS)",
    )
    parser.add_argument("-w", "--workers", type=int, default=4, help="Parallel connection workers (default: 4)")
    parser.add_argument("-q", "--quiet", action="store_true", help="Reduce terminal output")


def run_send_cli(argv: list[str]) -> int:
    parser = argparse.ArgumentParser(
        prog="squeeze send",
        description="Send files or folders at full Wi-Fi/Hotspot/USB speed to Squeeze on Android.",
    )
    parser.add_argument("items", nargs="+", help="Files, folders, and/or trailing QR pairing URL")
    _add_connection_flags(parser)
    parser.add_argument(
        "--chunk-size",
        type=int,
        default=DEFAULT_CHUNK_SIZE,
        help="Chunk size in bytes for resumable uploads (default: 8388608 = 8 MB)",
    )
    parser.add_argument("--no-recursive", action="store_true", help="Only include top-level files when sending a directory")
    parser.add_argument("--flat", action="store_true", help="Do not preserve directory hierarchy on phone")
    parser.add_argument("--squeeze", action="store_true", help="Trigger remote Squeeze compression after upload")

    args = parser.parse_args(argv)

    explicit_url = args.to_url
    file_args: list[str] = []
    for tok in args.items:
        if explicit_url is None and _looks_like_target_arg(tok):
            explicit_url = tok
        else:
            file_args.append(tok)

    if not file_args:
        print("Error: Provide at least one file or folder to send.", file=sys.stderr)
        return 2

    try:
        target = _resolve_target(args, explicit_url)
        files = collect_send_files(file_args, recursive=not args.no_recursive, flat=args.flat)
        send_files(
            target,
            files,
            workers=max(1, args.workers),
            chunk_size=args.chunk_size,
            allow_unpinned=args.trust_lan,
            trigger_squeeze=args.squeeze,
            quiet=args.quiet,
        )
        return 0
    except (ValueError, FileNotFoundError, TLSPinningError, TransferAuthError, TransferError) as exc:
        _clear_progress_line(args.quiet)
        print(f"Error: {exc}", file=sys.stderr)
        return 1 if isinstance(exc, (TLSPinningError, TransferAuthError, TransferError)) else 2


def run_pull_cli(argv: list[str]) -> int:
    parser = argparse.ArgumentParser(
        prog="squeeze pull",
        description="Pull ready Squeeze outputs or received files from phone to PC.",
    )
    parser.add_argument("target", nargs="?", help="Pairing QR URL or host:port from phone")
    _add_connection_flags(parser)
    parser.add_argument("-o", "--output", type=Path, default=Path.cwd() / "squeeze_pulled", help="Destination folder")
    parser.add_argument("-m", "--match", default="*", help="Filename glob filter (default: *)")
    parser.add_argument("-l", "--list", action="store_true", help="List available files on phone without downloading")
    parser.add_argument("--no-resume", action="store_true", help="Disable HTTP Range resume and overwrite partial files")
    parser.add_argument("-f", "--force", action="store_true", help="Re-download files that already match size locally")

    args = parser.parse_args(argv)
    explicit_url = args.to_url or args.target

    try:
        target = _resolve_target(args, explicit_url)
        pull_files(
            target,
            out_dir=args.output,
            pattern=args.match,
            list_only=args.list,
            workers=max(1, args.workers),
            resume=not args.no_resume,
            force=args.force,
            allow_unpinned=args.trust_lan,
            quiet=args.quiet,
        )
        return 0
    except (ValueError, FileNotFoundError, TLSPinningError, TransferAuthError, TransferError) as exc:
        _clear_progress_line(args.quiet)
        print(f"Error: {exc}", file=sys.stderr)
        return 1 if isinstance(exc, (TLSPinningError, TransferAuthError, TransferError)) else 2
