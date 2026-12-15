"""Reads Minecraft's saved world (Anvil region files) without the game: the 3D replay's far terrain comes from disk,
so the game server does no work for it.

Only what the replay needs: a chunk's block sections (palette + packed indices) and its MOTION_BLOCKING heightmap.
Region files are read whole and never written; a chunk that cannot be read is treated as missing (the server may be
writing it at that moment). Supports zlib, gzip and uncompressed chunks and the external .mcc files of big chunks.
"""
from __future__ import annotations

import collections
import gzip
import struct
import zlib
from pathlib import Path

import numpy as np

SECTOR = 4096
_BE_I8 = np.dtype(">i8")


# ------------------------------------------------------------------ NBT
class _Nbt:
    """A minimal big-endian NBT reader. Long arrays come back as numpy int64 views, byte and int arrays are skipped
    (the replay never needs light data), everything else becomes plain Python values."""

    __slots__ = ("b", "p")

    def __init__(self, data: bytes):
        self.b = memoryview(data)
        self.p = 0

    def root(self):
        tag = self.b[0]
        if tag != 10:
            raise ValueError("not a compound")
        n = struct.unpack_from(">H", self.b, 1)[0]
        self.p = 3 + n
        return self.payload(10)

    def string(self) -> str:
        n = struct.unpack_from(">H", self.b, self.p)[0]
        self.p += 2
        s = bytes(self.b[self.p:self.p + n]).decode("utf-8", "replace")
        self.p += n
        return s

    def payload(self, tag: int):
        b = self.b
        if tag == 1:
            v = struct.unpack_from(">b", b, self.p)[0]; self.p += 1; return v
        if tag == 2:
            v = struct.unpack_from(">h", b, self.p)[0]; self.p += 2; return v
        if tag == 3:
            v = struct.unpack_from(">i", b, self.p)[0]; self.p += 4; return v
        if tag == 4:
            v = struct.unpack_from(">q", b, self.p)[0]; self.p += 8; return v
        if tag == 5:
            v = struct.unpack_from(">f", b, self.p)[0]; self.p += 4; return v
        if tag == 6:
            v = struct.unpack_from(">d", b, self.p)[0]; self.p += 8; return v
        if tag == 7:
            n = struct.unpack_from(">i", b, self.p)[0]; self.p += 4 + n; return None
        if tag == 8:
            return self.string()
        if tag == 9:
            inner = b[self.p]
            n = struct.unpack_from(">i", b, self.p + 1)[0]
            self.p += 5
            return [self.payload(inner) for _ in range(max(0, n))]
        if tag == 10:
            out = {}
            while True:
                t = b[self.p]
                self.p += 1
                if t == 0:
                    return out
                key = self.string()
                out[key] = self.payload(t)
        if tag == 11:
            n = struct.unpack_from(">i", b, self.p)[0]; self.p += 4 + 4 * n; return None
        if tag == 12:
            n = struct.unpack_from(">i", b, self.p)[0]
            start = self.p + 4
            self.p = start + 8 * n
            return np.frombuffer(b[start:start + 8 * n], dtype=_BE_I8).astype(np.int64)
        raise ValueError(f"bad NBT tag {tag}")


def parse_nbt(data: bytes) -> dict:
    return _Nbt(data).root()


# ------------------------------------------------------------------ region files
def _mtime_ns(path: Path) -> int:
    try:
        return path.stat().st_mtime_ns
    except OSError:
        return 0


class Region:
    """One r.<x>.<z>.mca file, read into memory (World reads it again when the server saved it)."""

    def __init__(self, path: Path):
        self.path = path
        self.mtime = _mtime_ns(path)  # before the read: a save in between only makes the next look read it again
        self.data = path.read_bytes() if path.is_file() else b""
        self.offsets = struct.unpack_from(">1024I", self.data, 0) if len(self.data) >= SECTOR else (0,) * 1024

    def has(self, lx: int, lz: int) -> bool:
        return bool(self.offsets[(lx & 31) + 32 * (lz & 31)])

    def chunk(self, lx: int, lz: int) -> dict | None:
        """The NBT of the chunk at local (lx, lz) 0..31, or None when it is missing or unreadable."""
        loc = self.offsets[(lx & 31) + 32 * (lz & 31)]
        if not loc:
            return None
        start = (loc >> 8) * SECTOR
        try:
            length = struct.unpack_from(">I", self.data, start)[0]
            kind = self.data[start + 4]
            if kind & 128:  # stored in its own .mcc file next to the region
                cx = (int(self.path.stem.split(".")[1]) << 5) + (lx & 31)
                cz = (int(self.path.stem.split(".")[2]) << 5) + (lz & 31)
                raw = (self.path.parent / f"c.{cx}.{cz}.mcc").read_bytes()
            else:
                raw = self.data[start + 5:start + 4 + length]
            kind &= 127
            if kind == 2:
                body = zlib.decompress(raw)
            elif kind == 1:
                body = gzip.decompress(raw)
            elif kind == 3:
                body = bytes(raw)
            else:  # LZ4 (kind 4) or a custom compressor: not supported, the chunk counts as missing
                return None
            return parse_nbt(body)
        except Exception:
            return None


def unpack(data: np.ndarray, bits: int, count: int) -> np.ndarray:
    """Values packed into longs without spanning (the format since 1.16), `bits` each, first `count` of them."""
    per = 64 // bits
    shifts = (np.arange(per, dtype=np.uint64) * np.uint64(bits))
    u = data.view(np.uint64) if data.dtype == np.int64 else data.astype(np.uint64)
    vals = (u[:, None] >> shifts[None, :]) & np.uint64((1 << bits) - 1)
    return vals.reshape(-1)[:count].astype(np.int32)


def state_string(entry: dict) -> str:
    """A palette entry as the plugin writes block states: name without "minecraft:", properties in brackets."""
    if isinstance(entry, dict) and "" in entry:  # 26.x mixed lists wrap plain values as {"": value}
        entry = entry[""]
    if isinstance(entry, str):  # 26.x stores a state without properties as a plain string
        name = entry
        props = None
    else:
        # 26.x: {"id", "properties"} with only the properties that differ from the default state; older: Name
        name = str(entry.get("id") or entry.get("Name") or "air")
        props = entry.get("properties") or entry.get("Properties")
    if name.startswith("minecraft:"):
        name = name[10:]
    if name in ("cave_air", "void_air") or name.startswith(("cave_air[", "void_air[")):
        name = "air"
    if props:
        name += "[" + ",".join(f"{k}={v}" for k, v in props.items()) + "]"
    return name


class Chunk:
    """The decoded parts of one chunk: sections by section-Y, each (palette states, 4096 indices y-z-x or None)."""

    __slots__ = ("min_section", "sections", "heights")

    def __init__(self, nbt: dict):
        self.sections: dict[int, tuple[list[str], np.ndarray | None]] = {}
        ys = []
        for s in nbt.get("sections") or []:
            y = s.get("Y")
            bs = s.get("block_states") or {}
            pal = bs.get("palette") or []
            if y is None or not pal:
                continue
            states = [state_string(e) for e in pal]
            data = bs.get("data")
            idx = None
            if len(states) > 1 and data is not None and len(data):
                bits = max(4, (len(states) - 1).bit_length())
                idx = unpack(data, bits, 4096)
                np.clip(idx, 0, len(states) - 1, out=idx)
                idx = idx.astype(np.uint16)  # a palette never has more than 4096 entries; half the memory of int32
            self.sections[int(y)] = (states, idx)
            ys.append(int(y))
        self.min_section = int(nbt.get("yPos", min(ys) if ys else -4))
        hm = (nbt.get("Heightmaps") or {}).get("MOTION_BLOCKING")
        self.heights = None
        if hm is not None and len(hm):
            # bits per value follow the world height (9 for 384 blocks): the width whose 256 values need len(hm) longs
            bits = next((b for b in range(1, 33) if -(-256 // (64 // b)) == len(hm)), 9)
            self.heights = unpack(hm, bits, 256).reshape(16, 16)  # [z][x], 0 = no block

    def state_at(self, x: int, y: int, z: int) -> str | None:
        sec = self.sections.get(y >> 4)
        if sec is None:
            return None
        states, idx = sec
        if idx is None:
            return states[0]
        return states[idx[((y & 15) << 8) | ((z & 15) << 4) | (x & 15)]]


class World:
    """A dimension's region folder, with a small cache of open region files (read again once the server saved
    them) and, with chunk_cache > 0, of that many decoded chunks (dropped with their region file's version)."""

    def __init__(self, region_dir: Path, keep: int = 6, chunk_cache: int = 0):
        self.dir = Path(region_dir)
        self.keep = keep
        self._open: dict[tuple[int, int], Region] = {}
        self.chunk_cache = chunk_cache
        self._chunks: collections.OrderedDict = collections.OrderedDict()

    def region(self, rx: int, rz: int) -> Region:
        key = (rx, rz)
        path = self.dir / f"r.{rx}.{rz}.mca"
        r = self._open.get(key)
        if r is not None and r.mtime != _mtime_ns(path):
            del self._open[key]
            r = None
        if r is None:
            if len(self._open) >= self.keep:
                self._open.pop(next(iter(self._open)))
            r = Region(path)
            self._open[key] = r
        return r

    def chunk(self, cx: int, cz: int) -> Chunk | None:
        region = self.region(cx >> 5, cz >> 5)
        key = (cx, cz)
        if self.chunk_cache:
            hit = self._chunks.get(key)
            if hit is not None and hit[0] == region.mtime:
                self._chunks.move_to_end(key)
                return hit[1]
        c = self._decode(region.chunk(cx & 31, cz & 31))
        if self.chunk_cache:
            self._chunks[key] = (region.mtime, c)
            while len(self._chunks) > self.chunk_cache:
                self._chunks.popitem(last=False)
        return c

    @staticmethod
    def _decode(nbt: dict | None) -> Chunk | None:
        if nbt is None:
            return None
        status = str(nbt.get("Status", "minecraft:full"))
        if not status.endswith("full"):  # a half-generated chunk at the edge of the explored world
            return None
        return Chunk(nbt)

    def region_mtime(self, rx: int, rz: int) -> float:
        p = self.dir / f"r.{rx}.{rz}.mca"
        return p.stat().st_mtime if p.is_file() else 0.0
