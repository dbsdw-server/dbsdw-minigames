"""A minimal WebSocket server side (RFC 6455) on top of the stdlib HTTP handler: handshake, text frames out,
masked frames in, ping/pong and close. No dependency. Used by the live map (livemap.py, web.py /api/live).

Only what the map needs: small text messages, no fragmentation from the browser, no extensions.
"""
from __future__ import annotations

import base64
import hashlib
import struct

GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11"
OP_TEXT, OP_CLOSE, OP_PING, OP_PONG = 0x1, 0x8, 0x9, 0xA
MAX_IN = 64 * 1024


def accept_key(key: str) -> str:
    return base64.b64encode(hashlib.sha1((key + GUID).encode("ascii")).digest()).decode("ascii")


def frame(op: int, payload: bytes = b"") -> bytes:
    """One unmasked server frame."""
    n = len(payload)
    if n < 126:
        head = struct.pack("!BB", 0x80 | op, n)
    elif n < 65536:
        head = struct.pack("!BBH", 0x80 | op, 126, n)
    else:
        head = struct.pack("!BBQ", 0x80 | op, 127, n)
    return head + payload


def text(message: str) -> bytes:
    return frame(OP_TEXT, message.encode("utf-8"))


def _read(rfile, n: int) -> bytes | None:
    buf = b""
    while len(buf) < n:
        chunk = rfile.read(n - len(buf))
        if not chunk:
            return None
        buf += chunk
    return buf


def read_frame(rfile) -> tuple[int, bytes] | None:
    """The next frame from the client as (opcode, payload); None when the connection ended or the frame is
    unusable (too large, not masked, fragmented)."""
    head = _read(rfile, 2)
    if head is None:
        return None
    b1, b2 = head
    fin, op = b1 & 0x80, b1 & 0x0F
    masked, n = b2 & 0x80, b2 & 0x7F
    if n == 126:
        ext = _read(rfile, 2)
        if ext is None:
            return None
        n = struct.unpack("!H", ext)[0]
    elif n == 127:
        ext = _read(rfile, 8)
        if ext is None:
            return None
        n = struct.unpack("!Q", ext)[0]
    if n > MAX_IN or not masked or not fin:
        return None
    mask = _read(rfile, 4)
    data = _read(rfile, n) if n else b""
    if mask is None or data is None:
        return None
    return op, bytes(b ^ mask[i % 4] for i, b in enumerate(data))
