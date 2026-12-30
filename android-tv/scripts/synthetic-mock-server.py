#!/usr/bin/env python3
"""Standalone synthetic mock IPTVnator + Xtream HTTP server for Android TV testing.

Zero external dependencies (Python 3 stdlib + /usr/bin/ffmpeg for one-time fixture generation).
Serves 100% fictional data only.
"""

from __future__ import annotations

import argparse
import base64
from datetime import datetime, timezone
import hashlib
from http import HTTPStatus
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import json
import math
import os
from pathlib import Path
import re
import struct
import subprocess
import sys
import threading
import time
from typing import Any
from urllib.parse import parse_qs, unquote, urlparse
import zlib

INSTANCE_ID = "synthetic-instance-001"
SOURCE_ID = "src-synthetic-1"
SOURCE_TITLE = "Synthetic Demo TV"
SOURCE_REVISION = '"syn.1.0"'
SOURCE_INCARNATION = "syn-incarnation-001"
USERNAME = "demo"
PASSWORD = "demo"
FFMPEG_BIN = "/usr/bin/ffmpeg"

CAPABILITIES = [
    "sources-v1",
    "xtream-catalogue-v1",
    "activity-v1",
    "favorites-v1",
    "history-v1",
    "profiles-v1",
]

CATEGORIES = [
    {"id": "cat-1", "name": "News", "category_id": "cat-1", "category_name": "News", "parent_id": 0},
    {"id": "cat-2", "name": "Sports", "category_id": "cat-2", "category_name": "Sports", "parent_id": 0},
    {"id": "cat-3", "name": "Movies", "category_id": "cat-3", "category_name": "Movies", "parent_id": 0},
    {"id": "cat-4", "name": "Sci-Fi", "category_id": "cat-4", "category_name": "Sci-Fi", "parent_id": 0},
    {"id": "cat-5", "name": "Documentary", "category_id": "cat-5", "category_name": "Documentary", "parent_id": 0},
    {"id": "cat-6", "name": "Kids", "category_id": "cat-6", "category_name": "Kids", "parent_id": 0},
    {"id": "cat-7", "name": "Music", "category_id": "cat-7", "category_name": "Music", "parent_id": 0},
    {"id": "cat-8", "name": "Nature", "category_id": "cat-8", "category_name": "Nature", "parent_id": 0},
]

LIVE_TITLES = [
    "Orbital News HD",
    "Valley Sports 1",
    "Harbor Cinema One",
    "Signal Horizon Live",
    "Meridian Chronicle TV",
    "Pebble Kids Network",
    "Velvet Audio Channel",
    "Cedar Ridge Nature",
    "Metro Pulse News",
    "Apex Arena Sports",
    "Lantern Classic Movies",
    "Quantum Grid TV",
    "Compass Field Docs",
    "Brightleaf Junior",
    "Tempo Wave FM TV",
    "Glacier View 4K",
    "Beacon World Report",
    "Summit Track Live",
    "Silver Reel Theatre",
    "Nebula Drift Live",
    "Atlas Archive TV",
    "Starlight Playroom",
    "Chorus Lounge HD",
    "Tidepool Wild TV",
    "Harborline Briefing",
    "Baseline Court Sports",
    "Marquee Encore HD",
    "Vector Drift Channel",
    "Foundry History Live",
    "Sunnybrook Cartoon",
    "Acoustic Loft TV",
    "Timberline Vista",
    "Northstar Dispatch",
    "Relay Cycling HD",
    "Matinee Vault One",
    "Orbit Telemetry TV",
    "Deepwater Study HD",
    "Paper Kite Kids",
    "Midnight Vinyl TV",
    "Canyon Sky Live",
]

MOVIE_TITLES = [
    "Echoes of Aurora",
    "Signal Horizon",
    "Glass Harbor",
    "The Quiet Meridian",
    "Paper Astronaut",
    "Blue Lantern Run",
    "Copper Valley",
    "Midnight Telemetry",
    "Cedar and Steam",
    "Northbound Ferry",
    "Static Over Ridge",
    "Clockwork Orchard",
    "Velvet Compass",
    "Harborline Express",
    "Amber Observatory",
    "Saltwater Signal",
    "The Ninth Almanac",
    "Driftwood Atlas",
    "Parallel Courtyard",
    "Frostbite Courier",
    "Signal in the Pines",
    "Subway to Solitude",
    "The Last Cartographer",
    "Prism Over Basin",
    "Silver Canopy",
    "Beacon at Low Tide",
    "Paperback Detective",
    "Orbit of Sparrows",
    "Concrete Meadow",
    "The Brass Metronome",
    "Wintering Satellite",
    "Lanterns of Drift",
    "Aisle Seven Odyssey",
    "Tidal Switchyard",
    "Hollow Timber",
    "Transit at Dusk",
    "Echo Chamber Nine",
    "Sunlit Switchboard",
    "The Borrowed Harbor",
    "Clearwater Detour",
]

SERIES_TITLES = [
    "Echoes of Aurora: The Series",
    "Signal Horizon Chronicles",
    "Orbital Desk",
    "Valley League Inside",
    "Harbor Watch",
    "Station Twelve",
    "Field Notes: North",
    "Little Harbor Workshop",
    "Soundcheck Sessions",
    "Wild Ridge Almanac",
    "Meridian Nightshift",
    "Trackside Stories",
    "Cinema Architects",
    "Drift Sector 4",
    "Subterranean Archive",
    "Cloudburst Academy",
    "Tape Deck Diaries",
    "Estuary Seasons",
    "The Briefing Room",
    "Overtime Diaries",
    "Rear Projector",
    "Kepler Crossing",
    "Industrial Blueprints",
    "Pocket Observatory",
    "Live from Studio B",
    "Boreal Patrol",
    "Civic Wire",
    "Circuit Break",
    "Director's Margin",
    "Tethered Outpost",
    "Voyager's Ledger",
    "Tin Roof Tales",
    "Harmonic Shift",
    "High Desert Trail",
    "Dispatches from Dock 9",
    "Sprint Weekend",
    "Frame by Frame",
    "Helios Relay",
    "Deep Core Journal",
    "Lantern Hollow",
]

PNG_PALETTES = [
    ((18, 36, 72), (56, 130, 210), (140, 210, 255)),
    ((46, 20, 68), (132, 60, 178), (226, 160, 255)),
    ((14, 58, 52), (34, 150, 130), (140, 240, 220)),
    ((78, 28, 24), (190, 74, 52), (255, 180, 140)),
    ((22, 46, 82), (48, 108, 172), (170, 220, 245)),
    ((64, 48, 16), (178, 132, 34), (250, 220, 130)),
    ((28, 28, 52), (82, 92, 164), (190, 200, 255)),
    ((18, 56, 36), (52, 148, 86), (160, 235, 180)),
    ((68, 22, 48), (166, 56, 118), (248, 165, 210)),
    ((20, 48, 64), (42, 126, 158), (150, 220, 240)),
    ((58, 32, 20), (154, 92, 48), (240, 194, 148)),
    ((34, 34, 44), (96, 106, 128), (198, 206, 222)),
    ((42, 54, 18), (118, 146, 44), (210, 236, 140)),
    ((54, 18, 64), (148, 52, 154), (235, 155, 242)),
    ((16, 42, 68), (38, 114, 178), (148, 208, 252)),
    ((72, 36, 36), (168, 88, 76), (244, 186, 176)),
]


def _png_chunk(chunk_type: bytes, data: bytes) -> bytes:
    crc = zlib.crc32(chunk_type + data) & 0xFFFFFFFF
    return struct.pack(">I", len(data)) + chunk_type + data + struct.pack(">I", crc)


def _render_gradient_png(
    width: int,
    height: int,
    start: tuple[int, int, int],
    end: tuple[int, int, int],
    accent: tuple[int, int, int],
) -> bytes:
    raw = bytearray()
    border = max(3, min(width, height) // 36)
    bar_y0 = int(height * 0.72)
    bar_y1 = int(height * 0.80)
    bar_x0 = int(width * 0.12)
    bar_x1 = int(width * 0.88)

    for y in range(height):
        raw.append(0)  # filter type 0 (None)
        ty = y / max(1, height - 1)
        is_border_y = y < border or y >= height - border
        in_bar_y = bar_y0 <= y < bar_y1
        for x in range(width):
            if is_border_y or x < border or x >= width - border:
                raw.extend(accent)
            elif in_bar_y and bar_x0 <= x < bar_x1:
                raw.extend(accent)
            else:
                tx = x / max(1, width - 1)
                t = 0.65 * ty + 0.35 * tx
                r = int(start[0] + (end[0] - start[0]) * t)
                g = int(start[1] + (end[1] - start[1]) * t)
                b = int(start[2] + (end[2] - start[2]) * t)
                raw.extend((r, g, b))

    ihdr = struct.pack(">IIBBBBB", width, height, 8, 2, 0, 0, 0)
    idat = zlib.compress(bytes(raw), level=6)
    return (
        b"\x89PNG\r\n\x1a\n"
        + _png_chunk(b"IHDR", ihdr)
        + _png_chunk(b"IDAT", idat)
        + _png_chunk(b"IEND", b"")
    )


def ensure_media_fixtures(media_dir: Path) -> None:
    media_dir.mkdir(parents=True, exist_ok=True)
    hls_dir = media_dir / "hls"
    hls_dir.mkdir(parents=True, exist_ok=True)
    art_dir = media_dir / "art"
    art_dir.mkdir(parents=True, exist_ok=True)

    vod_mp4 = media_dir / "vod.mp4"
    live_ts = media_dir / "live.ts"
    hls_playlist = hls_dir / "stream.m3u8"
    hls_seg0 = hls_dir / "seg000.ts"

    if not vod_mp4.is_file() or vod_mp4.stat().st_size == 0:
        print(f"Generating {vod_mp4} ...", flush=True)
        subprocess.run(
            [
                FFMPEG_BIN, "-y", "-loglevel", "error",
                "-f", "lavfi", "-i", "testsrc2=size=640x360:rate=25:duration=10",
                "-f", "lavfi", "-i", "sine=frequency=440:sample_rate=44100:duration=10",
                "-c:v", "libx264", "-profile:v", "baseline", "-level", "3.0",
                "-pix_fmt", "yuv420p", "-preset", "ultrafast", "-g", "25",
                "-c:a", "aac", "-b:a", "96k", "-ac", "2",
                "-movflags", "+faststart",
                str(vod_mp4),
            ],
            check=True,
        )

    if not live_ts.is_file() or live_ts.stat().st_size == 0:
        print(f"Generating {live_ts} ...", flush=True)
        subprocess.run(
            [
                FFMPEG_BIN, "-y", "-loglevel", "error",
                "-i", str(vod_mp4),
                "-c:v", "copy", "-c:a", "copy", "-bsf:v", "h264_mp4toannexb",
                "-f", "mpegts",
                str(live_ts),
            ],
            check=True,
        )

    if (
        not hls_playlist.is_file()
        or hls_playlist.stat().st_size == 0
        or not hls_seg0.is_file()
        or hls_seg0.stat().st_size == 0
    ):
        print(f"Generating HLS segments in {hls_dir} ...", flush=True)
        subprocess.run(
            [
                FFMPEG_BIN, "-y", "-loglevel", "error",
                "-i", str(vod_mp4),
                "-c:v", "copy", "-c:a", "copy", "-bsf:v", "h264_mp4toannexb",
                "-f", "hls", "-hls_time", "2", "-hls_playlist_type", "vod", "-hls_list_size", "0",
                "-hls_segment_filename", str(hls_dir / "seg%03d.ts"),
                str(hls_playlist),
            ],
            check=True,
        )

    for idx, (c0, c1, acc) in enumerate(PNG_PALETTES):
        landscape_path = art_dir / f"landscape-{idx:02d}.png"
        if not landscape_path.is_file() or landscape_path.stat().st_size == 0:
            landscape_path.write_bytes(_render_gradient_png(320, 180, c0, c1, acc))
        poster_path = art_dir / f"poster-{idx:02d}.png"
        if not poster_path.is_file() or poster_path.stat().st_size == 0:
            poster_path.write_bytes(_render_gradient_png(300, 450, c0, c1, acc))


def _utc_now_iso() -> str:
    return datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%S.%f")[:-3] + "Z"


def _is_safe_int(value: Any) -> bool:
    return isinstance(value, int) and not isinstance(value, bool) and value >= 0


def _js_math_round_nonneg(value: float) -> int:
    return int(math.floor(value + 0.5))


def _canonical_json(value: Any) -> str:
    return json.dumps(value, sort_keys=True, separators=(",", ":"), ensure_ascii=False)


def _favorite_ref_key(ref: dict[str, Any]) -> str:
    provider = ref.get("provider")
    if provider == "m3u":
        return f"m3u:1:{ref.get('urlHash', '')}"
    if provider == "xtream":
        return f"xtream:{ref.get('kind', '')}:{ref.get('id', '')}"
    if provider == "stalker":
        mode = ref.get("mode", "")
        return f"stalker:{ref.get('kind', '')}:{mode}:{ref.get('id', '')}"
    return _canonical_json(ref)


def _address_key(address: dict[str, Any]) -> str:
    return _canonical_json([
        address.get("instanceId", ""),
        address.get("scope", "shared"),
        address.get("sourceId", ""),
        address.get("sourceIncarnation", ""),
        address.get("content", {}),
    ])


def _history_scope_norm(scope: dict[str, Any]) -> str:
    personal = scope.get("personalScope")
    if not personal or personal == "shared":
        return "shared"
    return str(personal)


def _history_scope_key(scope: dict[str, Any]) -> str:
    return _canonical_json([
        scope.get("instanceId", ""),
        scope.get("sourceId", ""),
        scope.get("sourceIncarnation", ""),
        scope.get("provider", ""),
        _history_scope_norm(scope),
    ])


def build_dataset(base_url: str) -> dict[str, Any]:
    base_ts = 1776000000  # fixed deterministic synthetic timestamp
    live_items: list[dict[str, Any]] = []
    movie_items: list[dict[str, Any]] = []
    series_items: list[dict[str, Any]] = []

    for i in range(40):
        cat = CATEGORIES[i % len(CATEGORIES)]
        stream_id = 1001 + i
        live_items.append({
            "num": i + 1,
            "stream_id": stream_id,
            "name": LIVE_TITLES[i],
            "stream_type": "live",
            "category_id": cat["id"],
            "stream_icon": f"{base_url}/art/live-{stream_id}.png",
            "epg_channel_id": f"syn.ch.{stream_id}",
            "added": str(base_ts - i * 3600),
            "tv_archive": 0,
            "tv_archive_duration": 0,
        })

    for i in range(40):
        cat = CATEGORIES[i % len(CATEGORIES)]
        stream_id = 2001 + i
        movie_items.append({
            "num": i + 1,
            "stream_id": stream_id,
            "name": MOVIE_TITLES[i],
            "stream_type": "movie",
            "category_id": cat["id"],
            "stream_icon": f"{base_url}/art/movie-{stream_id}.png",
            "container_extension": "mp4",
            "rating": "7.8",
            "rating_5based": 3.9,
            "added": str(base_ts - i * 7200),
        })

    for i in range(40):
        cat = CATEGORIES[i % len(CATEGORIES)]
        series_id = 3001 + i
        series_items.append({
            "num": i + 1,
            "series_id": series_id,
            "name": SERIES_TITLES[i],
            "category_id": cat["id"],
            "cover": f"{base_url}/art/series-{series_id}.png",
            "backdrop_path": [f"{base_url}/art/backdrop-{series_id}.png"],
            "rating": "8.2",
            "rating_5based": 4.1,
            "plot": f"Synthetic series synopsis for {SERIES_TITLES[i]}. All characters and events are fictional.",
            "genre": cat["name"],
            "releaseDate": "2025-09-01",
            "last_modified": str(base_ts - i * 10800),
        })

    return {
        "live": live_items,
        "movie": movie_items,
        "series": series_items,
        "live_by_id": {str(item["stream_id"]): item for item in live_items},
        "movie_by_id": {str(item["stream_id"]): item for item in movie_items},
        "series_by_id": {str(item["series_id"]): item for item in series_items},
        "cat_by_id": {cat["id"]: cat for cat in CATEGORIES},
    }


class ApiError(Exception):
    def __init__(self, status: int, code: str, message: str) -> None:
        super().__init__(message)
        self.status = status
        self.code = code
        self.message = message


class SyncStateStore:
    def __init__(self) -> None:
        self.lock = threading.Lock()
        self.fav_states: dict[str, tuple[dict[str, Any], dict[str, Any]]] = {}
        self.fav_receipts: dict[str, tuple[str, dict[str, Any]]] = {}
        self.hist_states: dict[str, dict[str, Any]] = {}
        self.hist_receipts: dict[str, tuple[str, str, bool, int, dict[str, Any]]] = {}
        self.hist_clock = 0
        self.act_states: dict[str, tuple[dict[str, Any], dict[str, Any]]] = {}
        self.act_receipts: dict[str, tuple[str, dict[str, Any]]] = {}

    @staticmethod
    def empty_favorite() -> dict[str, Any]:
        return {"revision": 0, "member": False}

    @staticmethod
    def empty_history() -> dict[str, Any]:
        return {"revision": 0, "cleared": 0, "items": []}

    @staticmethod
    def empty_activity() -> dict[str, Any]:
        return {
            "revision": 0,
            "generation": 0,
            "owner": None,
            "resume": None,
            "watched": False,
            "watchedOrigin": None,
        }

    # --- Favorites ---
    def list_favorites(self, source_id: str, scope: str) -> dict[str, Any]:
        with self.lock:
            entries = []
            for key in sorted(self.fav_states):
                addr, state = self.fav_states[key]
                if addr.get("sourceId") == source_id and addr.get("scope", "shared") == scope:
                    entries.append({"address": addr, "state": state})
            return {"entries": entries}

    def read_favorite(self, address: dict[str, Any]) -> dict[str, Any]:
        with self.lock:
            entry = self.fav_states.get(_address_key(address))
            return json.loads(json.dumps(entry[1])) if entry else self.empty_favorite()

    def apply_favorite(self, address: dict[str, Any], op: dict[str, Any]) -> dict[str, Any]:
        with self.lock:
            key = _address_key(address)
            receipt_key = _canonical_json([
                address.get("instanceId"),
                address.get("scope", "shared"),
                op.get("deviceId"),
                op.get("operationId"),
            ])
            command = _canonical_json([key, op])
            if receipt_key in self.fav_receipts:
                stored_cmd, stored_result = self.fav_receipts[receipt_key]
                if stored_cmd != command:
                    raise ApiError(409, "operation_reused", "Favorite operation ID was already used.")
                return stored_result

            current = self.fav_states[key][1] if key in self.fav_states else self.empty_favorite()
            expected_rev = op.get("expectedRevision")
            if not _is_safe_int(expected_rev):
                raise ApiError(400, "invalid_favorite", "Invalid expectedRevision.")
            if expected_rev != current["revision"]:
                result = {"status": "conflict", "state": json.loads(json.dumps(current))}
            else:
                new_state: dict[str, Any] = {
                    "revision": current["revision"] + 1,
                    "member": bool(op.get("member")),
                }
                snapshot = op.get("snapshot") if "snapshot" in op and op["snapshot"] is not None else current.get("snapshot")
                if snapshot is not None:
                    new_state["snapshot"] = snapshot
                self.fav_states[key] = (address, new_state)
                result = {"status": "applied", "state": json.loads(json.dumps(new_state))}

            self.fav_receipts[receipt_key] = (command, result)
            return result

    # --- History ---
    def read_history(self, scope: dict[str, Any]) -> dict[str, Any]:
        with self.lock:
            state = self.hist_states.get(_history_scope_key(scope))
            return json.loads(json.dumps(state)) if state else self.empty_history()

    def apply_history(self, scope: dict[str, Any], op: dict[str, Any]) -> dict[str, Any]:
        kind = op.get("kind")
        if kind not in ("touch", "remove", "clear"):
            raise ApiError(400, "invalid_history", "Invalid history operation kind.")
        base_rev = op.get("baseRevision")
        if not _is_safe_int(base_rev):
            raise ApiError(400, "invalid_history", "Invalid history baseRevision.")

        with self.lock:
            scope_key = _history_scope_key(scope)
            receipt_key = _canonical_json([
                scope.get("instanceId"),
                op.get("deviceId"),
                op.get("operationId"),
            ])
            command = _canonical_json([scope_key, op])
            if receipt_key in self.hist_receipts:
                stored_cmd, _, stored_applied, _, _ = self.hist_receipts[receipt_key]
                if stored_cmd != command:
                    raise ApiError(409, "history_conflict", "History operation ID reused.")
                state = self.hist_states.get(scope_key, self.empty_history())
                return {"applied": stored_applied, "state": json.loads(json.dumps(state))}

            effective_base = base_rev
            after_id = op.get("after")
            if after_id:
                pred_key = _canonical_json([scope.get("instanceId"), op.get("deviceId"), after_id])
                pred = self.hist_receipts.get(pred_key)
                if not pred or pred[1] != scope_key:
                    raise ApiError(409, "history_conflict", "History predecessor unavailable.")
                _, _, pred_applied, pred_rev, pred_op = pred
                if pred_applied and (
                    pred_op.get("kind") == "clear"
                    or (
                        pred_op.get("kind") == "remove"
                        and pred_op.get("reference")
                        and op.get("reference")
                        and _favorite_ref_key(pred_op["reference"]) == _favorite_ref_key(op["reference"])
                    )
                ):
                    effective_base = max(effective_base, pred_rev)

            current = self.hist_states.get(scope_key, self.empty_history())
            if effective_base > current["revision"]:
                raise ApiError(409, "history_conflict", "History future revision.")

            now_ms = max(int(time.time() * 1000), self.hist_clock + 1)
            self.hist_clock = now_ms

            ref = op.get("reference")
            ref_key = _favorite_ref_key(ref) if isinstance(ref, dict) else ""
            previous_item = None
            if ref_key:
                for item in current["items"]:
                    if _favorite_ref_key(item["reference"]) == ref_key:
                        previous_item = item
                        break

            if kind == "touch" and effective_base < max(
                current["cleared"],
                previous_item["removedAt"] if previous_item else 0,
            ):
                applied = False
                new_state = current
            else:
                applied = True
                next_rev = current["revision"] + 1
                if kind == "clear":
                    new_state = {
                        "revision": next_rev,
                        "cleared": next_rev,
                        "items": list(current["items"]),
                    }
                else:
                    if not isinstance(ref, dict):
                        raise ApiError(400, "invalid_history", "Missing history reference.")
                    remaining = [
                        item for item in current["items"]
                        if _favorite_ref_key(item["reference"]) != ref_key
                    ]
                    item_entry: dict[str, Any] = {
                        "reference": ref,
                        "revision": next_rev,
                        "removedAt": next_rev if kind == "remove" else (previous_item["removedAt"] if previous_item else 0),
                        "removed": kind == "remove",
                        "viewedAt": now_ms,
                    }
                    snap = op.get("snapshot") if op.get("snapshot") is not None else (
                        previous_item.get("snapshot") if previous_item else None
                    )
                    if snap is not None:
                        item_entry["snapshot"] = snap
                    remaining.append(item_entry)
                    new_state = {
                        "revision": next_rev,
                        "cleared": current["cleared"],
                        "items": remaining,
                    }
                self.hist_states[scope_key] = new_state

            self.hist_receipts[receipt_key] = (command, scope_key, applied, new_state["revision"], op)
            return {"applied": applied, "state": json.loads(json.dumps(new_state))}

    # --- Activity ---
    def list_activity(self, source_id: str, scope: str) -> dict[str, Any]:
        with self.lock:
            entries = []
            for key in sorted(self.act_states):
                addr, state = self.act_states[key]
                if addr.get("sourceId") == source_id and addr.get("scope", "shared") == scope:
                    entries.append({"address": addr, "state": state})
            return {"entries": entries}

    def read_activity(self, address: dict[str, Any]) -> dict[str, Any]:
        with self.lock:
            entry = self.act_states.get(_address_key(address))
            return json.loads(json.dumps(entry[1])) if entry else self.empty_activity()

    def apply_activity(self, address: dict[str, Any], op: dict[str, Any]) -> dict[str, Any]:
        with self.lock:
            key = _address_key(address)
            receipt_key = _canonical_json([
                address.get("instanceId"),
                address.get("scope", "shared"),
                op.get("deviceId"),
                op.get("operationId"),
            ])
            command = _canonical_json([key, op])
            if receipt_key in self.act_receipts:
                stored_cmd, stored_result = self.act_receipts[receipt_key]
                if stored_cmd != command:
                    raise ApiError(409, "operation_reused", "Activity operation ID was already used.")
                return stored_result

            current = self.act_states[key][1] if key in self.act_states else self.empty_activity()
            kind = op.get("kind")

            if kind == "checkpoint":
                owner = current.get("owner")
                if (
                    op.get("generation") != current["generation"]
                    or not owner
                    or op.get("sessionId") != owner.get("sessionId")
                    or op.get("deviceId") != owner.get("deviceId")
                ):
                    result = {"status": "conflict", "reason": "session", "state": json.loads(json.dumps(current))}
                elif not _is_safe_int(op.get("sequence")) or op["sequence"] <= owner.get("sequence", 0):
                    result = {"status": "conflict", "reason": "sequence", "state": json.loads(json.dumps(current))}
                else:
                    resume = op.get("resume") or {}
                    pos = resume.get("positionSeconds", 0)
                    dur = resume.get("durationSeconds")
                    auto_watched = bool(
                        isinstance(dur, int) and dur > 0 and _js_math_round_nonneg((pos / dur) * 100.0) >= 90
                    )
                    new_state = json.loads(json.dumps(current))
                    if op.get("positionMetadata") is not None:
                        new_state["positionMetadata"] = op["positionMetadata"]
                    new_state["revision"] = current["revision"] + 1
                    new_state["owner"] = {
                        "deviceId": owner["deviceId"],
                        "sessionId": owner["sessionId"],
                        "sequence": op["sequence"],
                    }
                    new_state["resume"] = dict(resume)
                    new_state["watched"] = bool(current["watched"] or auto_watched)
                    new_state["watchedOrigin"] = (
                        current["watchedOrigin"]
                        if current["watched"]
                        else ("automatic" if auto_watched else None)
                    )
                    new_state["updatedAt"] = _utc_now_iso()
                    self.act_states[key] = (address, new_state)
                    result = {"status": "applied", "state": json.loads(json.dumps(new_state))}
            elif kind in ("begin", "mark-watched", "reset", "import"):
                expected_rev = op.get("expectedRevision")
                if not _is_safe_int(expected_rev):
                    raise ApiError(400, "invalid_activity", "Invalid expectedRevision.")
                if expected_rev != current["revision"]:
                    result = {"status": "conflict", "reason": "revision", "state": json.loads(json.dumps(current))}
                else:
                    new_state = json.loads(json.dumps(current))
                    if op.get("positionMetadata") is not None:
                        new_state["positionMetadata"] = op["positionMetadata"]
                    new_state["revision"] = current["revision"] + 1
                    new_state["generation"] = current["generation"] + 1
                    new_state["owner"] = None
                    if kind == "begin":
                        new_state["owner"] = {
                            "deviceId": op.get("deviceId"),
                            "sessionId": op.get("sessionId"),
                            "sequence": 0,
                        }
                    elif kind == "mark-watched":
                        new_state["watched"] = True
                        new_state["watchedOrigin"] = "manual"
                    elif kind == "reset":
                        new_state["resume"] = None
                        new_state["watched"] = False
                        new_state["watchedOrigin"] = None
                    elif kind == "import":
                        new_state["resume"] = dict(op["resume"]) if op.get("resume") else None
                        watched = bool(op.get("watched"))
                        new_state["watched"] = watched
                        new_state["watchedOrigin"] = "legacy-unknown" if watched else None
                    new_state["updatedAt"] = _utc_now_iso()
                    self.act_states[key] = (address, new_state)
                    result = {"status": "applied", "state": json.loads(json.dumps(new_state))}
            else:
                raise ApiError(400, "invalid_activity", "Invalid activity operation kind.")

            self.act_receipts[receipt_key] = (command, result)
            return result


class MockServer(ThreadingHTTPServer):
    allow_reuse_address = True
    daemon_threads = True

    def __init__(
        self,
        server_address: tuple[str, int],
        media_dir: Path,
        public_host: str,
        port: int,
    ) -> None:
        super().__init__(server_address, MockHandler)
        self.media_dir = media_dir
        self.public_host = public_host
        self.public_port = port
        self.base_url = f"http://{public_host}:{port}"
        self.dataset = build_dataset(self.base_url)
        self.sync = SyncStateStore()


class MockHandler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"
    server: MockServer

    def log_message(self, format: str, *args: Any) -> None:
        ts = datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")
        sys.stdout.write(f"[{ts}] {self.address_string()} - {format % args}\n")
        sys.stdout.flush()

    def _add_cors(self) -> None:
        self.send_header("Access-Control-Allow-Origin", "*")
        self.send_header(
            "Access-Control-Allow-Methods",
            "GET, HEAD, POST, PUT, PATCH, DELETE, OPTIONS",
        )
        self.send_header(
            "Access-Control-Allow-Headers",
            "Content-Type, Authorization, If-Match, If-None-Match, X-IPTVnator-Instance-Id, Range",
        )
        self.send_header("Access-Control-Expose-Headers", "ETag, Retry-After, Content-Range, Accept-Ranges")

    def _send_json(
        self,
        payload: Any,
        status: int = 200,
        headers: dict[str, str] | None = None,
        head_only: bool = False,
    ) -> None:
        body = json.dumps(payload, ensure_ascii=False).encode("utf-8")
        self.send_response(status)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(body)))
        if headers:
            for k, v in headers.items():
                self.send_header(k, v)
        self._add_cors()
        self.end_headers()
        if not head_only:
            self.wfile.write(body)

    def _send_error_json(self, status: int, code: str, message: str) -> None:
        self._send_json(
            {"code": code, "message": message},
            status=status,
            headers={"Cache-Control": "no-store"},
        )

    def _read_json_body(self) -> dict[str, Any]:
        length_str = self.headers.get("Content-Length", "0")
        try:
            length = int(length_str)
        except ValueError as exc:
            raise ApiError(400, "invalid_body", "Invalid Content-Length.") from exc
        if length < 0 or length > 1024 * 1024:
            raise ApiError(400, "invalid_body", "Request body too large.")
        raw = self.rfile.read(length) if length > 0 else b"{}"
        try:
            data = json.loads(raw.decode("utf-8"))
        except Exception as exc:
            raise ApiError(400, "invalid_json", "Invalid JSON body.") from exc
        if not isinstance(data, dict):
            raise ApiError(400, "invalid_json", "Expected JSON object.")
        return data

    def _send_file(self, path: Path, content_type: str, head_only: bool = False, cache_control: str = "no-cache") -> None:
        if not path.is_file():
            self._send_error_json(404, "not_found", f"Missing file: {path.name}")
            return
        size = path.stat().st_size
        range_header = self.headers.get("Range")
        start = 0
        end = size - 1
        status = 200

        if range_header and size > 0:
            match = re.match(r"bytes=(\d*)-(\d*)", range_header.strip())
            if match:
                s_str, e_str = match.groups()
                if s_str == "" and e_str != "":
                    suffix = int(e_str)
                    start = max(0, size - suffix)
                    end = size - 1
                else:
                    if s_str != "":
                        start = int(s_str)
                    if e_str != "":
                        end = min(int(e_str), size - 1)
                if start >= size or start > end:
                    self.send_response(416)
                    self.send_header("Content-Range", f"bytes */{size}")
                    self.send_header("Content-Length", "0")
                    self._add_cors()
                    self.end_headers()
                    return
                status = 206

        length = max(0, end - start + 1) if size > 0 else 0
        self.send_response(status)
        self.send_header("Content-Type", content_type)
        self.send_header("Accept-Ranges", "bytes")
        self.send_header("Cache-Control", cache_control)
        if status == 206:
            self.send_header("Content-Range", f"bytes {start}-{end}/{size}")
        self.send_header("Content-Length", str(length))
        self._add_cors()
        self.end_headers()
        if head_only or length == 0:
            return
        with path.open("rb") as fh:
            fh.seek(start)
            remaining = length
            while remaining > 0:
                chunk = fh.read(min(65536, remaining))
                if not chunk:
                    break
                try:
                    self.wfile.write(chunk)
                except (BrokenPipeError, ConnectionResetError):
                    return
                remaining -= len(chunk)

    def _check_instance_header(self, required: bool) -> None:
        val = self.headers.get("X-IPTVnator-Instance-Id")
        if required:
            if val != INSTANCE_ID:
                raise ApiError(
                    409,
                    "instance_changed",
                    "Verify server identity before querying catalogue.",
                )
        elif val is not None and val != INSTANCE_ID:
            raise ApiError(
                409,
                "instance_changed",
                "The server identity changed. Reconnect before continuing.",
            )

    def _source_entry(self) -> dict[str, Any]:
        return {
            "id": SOURCE_ID,
            "title": SOURCE_TITLE,
            "kind": "xtream",
            "serverUrl": self.server.base_url,
            "username": USERNAME,
            "password": PASSWORD,
        }

    def _normalize_api_path(self, path: str) -> str:
        if path == "/health":
            return "/api/health"
        if path.startswith("/v1/"):
            return "/api" + path
        return path

    def do_OPTIONS(self) -> None:
        self.send_response(HTTPStatus.NO_CONTENT)
        self.send_header("Content-Length", "0")
        self._add_cors()
        self.end_headers()

    def do_HEAD(self) -> None:
        self._dispatch(head_only=True)

    def do_GET(self) -> None:
        self._dispatch(head_only=False)

    def do_POST(self) -> None:
        parsed = urlparse(self.path)
        path = self._normalize_api_path(parsed.path)
        try:
            if path == "/api/v1/favorites/read":
                self._check_instance_header(required=False)
                body = self._read_json_body()
                address = body.get("address")
                if not isinstance(address, dict):
                    raise ApiError(400, "invalid_favorite", "Invalid favorite request.")
                self._send_json(self.server.sync.read_favorite(address), headers={"Cache-Control": "no-store"})
                return

            if path == "/api/v1/favorites/operations":
                self._check_instance_header(required=False)
                body = self._read_json_body()
                address = body.get("address")
                op = body.get("operation")
                if not isinstance(address, dict) or not isinstance(op, dict):
                    raise ApiError(400, "invalid_favorite", "Invalid favorite request.")
                self._send_json(self.server.sync.apply_favorite(address, op), headers={"Cache-Control": "no-store"})
                return

            if path == "/api/v1/history/operations":
                self._check_instance_header(required=False)
                body = self._read_json_body()
                scope = body.get("scope")
                op = body.get("operation")
                if not isinstance(scope, dict) or not isinstance(op, dict):
                    raise ApiError(400, "invalid_history", "Invalid history request.")
                self._send_json(self.server.sync.apply_history(scope, op), headers={"Cache-Control": "no-store"})
                return

            if path == "/api/v1/activity/read":
                self._check_instance_header(required=False)
                body = self._read_json_body()
                address = body.get("address")
                if not isinstance(address, dict):
                    raise ApiError(400, "invalid_activity", "Invalid activity request.")
                self._send_json(self.server.sync.read_activity(address), headers={"Cache-Control": "no-store"})
                return

            if path == "/api/v1/activity/operations":
                self._check_instance_header(required=False)
                body = self._read_json_body()
                address = body.get("address")
                op = body.get("operation")
                if not isinstance(address, dict) or not isinstance(op, dict):
                    raise ApiError(400, "invalid_activity", "Invalid activity request.")
                self._send_json(self.server.sync.apply_activity(address, op), headers={"Cache-Control": "no-store"})
                return

            self._send_error_json(404, "not_found", f"Unknown POST route: {path}")
        except ApiError as err:
            self._send_error_json(err.status, err.code, err.message)

    def _dispatch(self, head_only: bool) -> None:
        parsed = urlparse(self.path)
        path = self._normalize_api_path(parsed.path)
        query = {k: v[0] for k, v in parse_qs(parsed.query, keep_blank_values=True).items()}
        try:
            if path == "/api/health":
                self._send_json(
                    {"status": "ok", "service": "iptvnator-web-backend"},
                    headers={"Cache-Control": "no-store"},
                    head_only=head_only,
                )
                return

            if path == "/api/v1/instance":
                self._send_json(
                    {
                        "capabilities": CAPABILITIES,
                        "service": "iptvnator",
                        "apiVersion": 1,
                        "instanceId": INSTANCE_ID,
                        "storage": "server",
                        "auth": "none",
                    },
                    headers={"Cache-Control": "no-store"},
                    head_only=head_only,
                )
                return

            if path == "/api/v1/sources":
                self._check_instance_header(required=False)
                self._send_json(
                    {"entries": [{"source": self._source_entry(), "revision": SOURCE_REVISION}]},
                    headers={"ETag": SOURCE_REVISION, "Cache-Control": "no-cache"},
                    head_only=head_only,
                )
                return

            m_src = re.fullmatch(r"/api/v1/sources/([^/]+)", path)
            if m_src:
                self._check_instance_header(required=False)
                if unquote(m_src.group(1)) != SOURCE_ID:
                    raise ApiError(404, "not_found", "Source not found.")
                self._send_json(
                    self._source_entry(),
                    headers={"ETag": SOURCE_REVISION, "Cache-Control": "no-cache"},
                    head_only=head_only,
                )
                return

            m_cat = re.fullmatch(r"/api/v1/playlists/([^/]+)/catalog", path)
            if m_cat:
                self._handle_catalog(unquote(m_cat.group(1)), query, head_only=head_only)
                return

            if path == "/api/v1/profiles":
                self._check_instance_header(required=False)
                self._send_json(
                    {
                        "enabled": False,
                        "revision": 0,
                        "profiles": [
                            {
                                "id": "default",
                                "scope": "shared",
                                "name": "Default",
                                "colour": "#3b82f6",
                                "hasPin": False,
                                "kids": False,
                                "sortOrder": -1,
                            }
                        ],
                    },
                    headers={"ETag": '"profiles-0"', "Cache-Control": "no-cache"},
                    head_only=head_only,
                )
                return

            # Favorites GET routes
            m_fav_src = re.fullmatch(r"/api/v1/favorites/sources/([^/]+)", path)
            if m_fav_src:
                self._check_instance_header(required=False)
                sid = unquote(m_fav_src.group(1))
                if sid != SOURCE_ID:
                    raise ApiError(404, "playlist_missing", "Source no longer exists.")
                self._send_json(
                    {"sourceId": sid, "sourceIncarnation": SOURCE_INCARNATION, "provider": "xtream"},
                    headers={"Cache-Control": "no-store"},
                    head_only=head_only,
                )
                return

            m_fav_items = re.fullmatch(r"/api/v1/favorites/sources/([^/]+)/items", path)
            if m_fav_items:
                self._check_instance_header(required=False)
                sid = unquote(m_fav_items.group(1))
                if sid != SOURCE_ID:
                    raise ApiError(404, "playlist_missing", "Source no longer exists.")
                scope = query.get("scope") or "shared"
                self._send_json(
                    self.server.sync.list_favorites(sid, scope),
                    headers={"Cache-Control": "no-store"},
                    head_only=head_only,
                )
                return

            # History GET routes
            m_hist_src = re.fullmatch(r"/api/v1/history/sources/([^/]+)", path)
            if m_hist_src:
                self._check_instance_header(required=False)
                sid = unquote(m_hist_src.group(1))
                if sid != SOURCE_ID:
                    raise ApiError(404, "playlist_missing", "Source no longer exists.")
                personal = query.get("scope") or "shared"
                scope_obj: dict[str, Any] = {
                    "sourceId": sid,
                    "sourceIncarnation": SOURCE_INCARNATION,
                    "provider": "xtream",
                    "instanceId": INSTANCE_ID,
                }
                if personal != "shared":
                    scope_obj["personalScope"] = personal
                self._send_json(
                    {"scope": scope_obj, "state": self.server.sync.read_history(scope_obj)},
                    headers={"Cache-Control": "no-store"},
                    head_only=head_only,
                )
                return

            # Activity GET routes
            m_act_src = re.fullmatch(r"/api/v1/activity/sources/([^/]+)", path)
            if m_act_src:
                self._check_instance_header(required=False)
                sid = unquote(m_act_src.group(1))
                if sid != SOURCE_ID:
                    raise ApiError(404, "playlist_missing", "Source no longer exists.")
                self._send_json(
                    {"sourceId": sid, "sourceIncarnation": SOURCE_INCARNATION, "provider": "xtream"},
                    headers={"Cache-Control": "no-store"},
                    head_only=head_only,
                )
                return

            m_act_items = re.fullmatch(r"/api/v1/activity/sources/([^/]+)/items", path)
            if m_act_items:
                self._check_instance_header(required=False)
                sid = unquote(m_act_items.group(1))
                if sid != SOURCE_ID:
                    raise ApiError(404, "playlist_missing", "Source no longer exists.")
                scope = query.get("scope") or "shared"
                self._send_json(
                    self.server.sync.list_activity(sid, scope),
                    headers={"Cache-Control": "no-store"},
                    head_only=head_only,
                )
                return

            if path == "/player_api.php":
                self._handle_player_api(query, head_only=head_only)
                return

            # HLS playlist & segments
            if re.fullmatch(r"/live/[^/]+/[^/]+/[^/]+\.m3u8", path):
                self._send_file(
                    self.server.media_dir / "hls" / "stream.m3u8",
                    "application/vnd.apple.mpegurl",
                    head_only=head_only,
                )
                return

            m_seg = re.fullmatch(r"/live/[^/]+/[^/]+/(seg\d+\.ts)", path) or re.fullmatch(r"/hls/(seg\d+\.ts)", path)
            if m_seg:
                self._send_file(
                    self.server.media_dir / "hls" / m_seg.group(1),
                    "video/mp2t",
                    head_only=head_only,
                )
                return

            if re.fullmatch(r"/live/[^/]+/[^/]+/[^/]+\.ts", path):
                self._send_file(self.server.media_dir / "live.ts", "video/mp2t", head_only=head_only)
                return

            if re.fullmatch(r"/movie/[^/]+/[^/]+/[^/]+\.mp4", path) or re.fullmatch(
                r"/series/[^/]+/[^/]+/[^/]+\.mp4", path
            ):
                self._send_file(self.server.media_dir / "vod.mp4", "video/mp4", head_only=head_only)
                return

            m_art = re.fullmatch(r"/art/([^/]+)\.png", path)
            if m_art:
                art_id = unquote(m_art.group(1))
                kind = "poster" if art_id.startswith(("movie-", "series-", "ep-")) else "landscape"
                idx = int(hashlib.sha256(art_id.encode("utf-8")).hexdigest()[:8], 16) % len(PNG_PALETTES)
                self._send_file(
                    self.server.media_dir / "art" / f"{kind}-{idx:02d}.png",
                    "image/png",
                    head_only=head_only,
                    cache_control="public, max-age=3600",
                )
                return

            self._send_error_json(404, "not_found", f"Unknown route: {path}")
        except ApiError as err:
            self._send_error_json(err.status, err.code, err.message)

    def _handle_catalog(self, source_id: str, query: dict[str, str], head_only: bool) -> None:
        self._check_instance_header(required=True)
        if source_id != SOURCE_ID:
            raise ApiError(404, "playlist_missing", "Source no longer exists.")
        if_match = self.headers.get("If-Match")
        if if_match != SOURCE_REVISION:
            raise ApiError(
                412,
                "catalogue_source_changed",
                "Verify the current stored source before querying catalogue.",
            )

        kind = query.get("kind", "movie")
        if kind not in ("live", "movie", "series"):
            raise ApiError(400, "invalid_catalogue_query", "Invalid catalogue kind.")

        sort = query.get("sort", "recent")
        if sort not in ("recent", "title", "provider"):
            raise ApiError(400, "invalid_catalogue_query", "Invalid catalogue sort.")

        try:
            page = int(query.get("page", "0"))
            limit = int(query.get("limit", "50"))
        except ValueError as exc:
            raise ApiError(400, "invalid_catalogue_query", "Invalid page or limit.") from exc
        if page < 0 or limit < 1 or limit > 200:
            raise ApiError(400, "invalid_catalogue_query", "Out-of-range page or limit.")

        q_text = query.get("q", "").strip().casefold()
        category = query.get("category", "")
        raw_ids = query.get("ids")
        id_filter: set[str] | None = None
        if raw_ids is not None:
            try:
                parsed_ids = json.loads(raw_ids)
                if not isinstance(parsed_ids, list) or not all(isinstance(x, str) for x in parsed_ids):
                    raise ValueError("ids must be string array")
                id_filter = set(parsed_ids)
            except Exception as exc:
                raise ApiError(400, "invalid_catalogue_query", "Invalid ids parameter.") from exc

        id_field = "series_id" if kind == "series" else "stream_id"
        ts_field = "last_modified" if kind == "series" else "added"
        indexed = list(enumerate(self.server.dataset[kind]))

        if id_filter is not None:
            indexed = [(ord_i, row) for ord_i, row in indexed if str(row[id_field]) in id_filter]
        if category:
            indexed = [(ord_i, row) for ord_i, row in indexed if str(row["category_id"]) == category]
        if q_text:
            tokens = q_text.split()
            indexed = [
                (ord_i, row)
                for ord_i, row in indexed
                if all(tok in str(row["name"]).casefold() for tok in tokens)
            ]

        if sort == "title":
            indexed.sort(key=lambda pair: (str(pair[1]["name"]).casefold(), pair[0]))
        elif sort == "provider":
            indexed.sort(key=lambda pair: pair[0])
        else:
            indexed.sort(key=lambda pair: (-int(pair[1][ts_field]), pair[0]))

        total = len(indexed)
        start = page * limit
        page_items = [row for _, row in indexed[start : start + limit]]
        response_categories = (
            [] if id_filter is not None else [{"id": c["id"], "name": c["name"]} for c in CATEGORIES]
        )

        self._send_json(
            {
                "categories": response_categories,
                "items": page_items,
                "limit": limit,
                "page": page,
                "revision": 1,
                "sourceEtag": SOURCE_REVISION,
                "total": total,
            },
            headers={"Cache-Control": "no-store"},
            head_only=head_only,
        )

    def _handle_player_api(self, query: dict[str, str], head_only: bool) -> None:
        user = query.get("username")
        passwd = query.get("password")
        if (user is not None and user != USERNAME) or (passwd is not None and passwd != PASSWORD):
            self._send_json({"user_info": {"auth": 0}}, head_only=head_only)
            return

        action = query.get("action", "")
        ds = self.server.dataset
        base_url = self.server.base_url

        if action == "get_vod_info":
            vod_id = query.get("vod_id", "2001")
            movie = ds["movie_by_id"].get(vod_id, ds["movie"][0])
            cat = ds["cat_by_id"].get(movie["category_id"], CATEGORIES[2])
            numeric_id = int(vod_id) if vod_id.isdigit() else movie["stream_id"]
            self._send_json(
                {
                    "info": {
                        "name": movie["name"],
                        "plot": f"A synthetic feature film about {movie['name']}. Created solely for offline testing.",
                        "genre": cat["name"],
                        "releasedate": "2026-04-12",
                        "rating": "7.8",
                        "duration": "01:42:00",
                        "duration_secs": 6120,
                        "movie_image": movie["stream_icon"],
                        "backdrop_path": [f"{base_url}/art/backdrop-{numeric_id}.png"],
                        "cast": "Demo Actor A, Demo Actor B",
                        "director": "Demo Director",
                    },
                    "movie_data": {
                        "stream_id": numeric_id,
                        "name": movie["name"],
                        "container_extension": "mp4",
                    },
                },
                head_only=head_only,
            )
            return

        if action == "get_series_info":
            series_id = query.get("series_id", "3001")
            series = ds["series_by_id"].get(series_id, ds["series"][0])
            cat = ds["cat_by_id"].get(series["category_id"], CATEGORIES[3])
            numeric_sid = int(series_id) if series_id.isdigit() else series["series_id"]
            episodes: dict[str, list[dict[str, Any]]] = {}
            seasons = []
            for season_num in (1, 2):
                seasons.append({
                    "season_number": season_num,
                    "name": f"Season {season_num}",
                    "episode_count": 4,
                    "cover": series["cover"],
                })
                ep_list = []
                for ep_num in range(1, 5):
                    ep_id = str(numeric_sid * 100 + season_num * 10 + ep_num)
                    ep_list.append({
                        "id": ep_id,
                        "episode_num": ep_num,
                        "title": f"S{season_num:02d}E{ep_num:02d} - Chapter {season_num}.{ep_num}",
                        "container_extension": "mp4",
                        "season": season_num,
                        "info": {
                            "duration": "00:44:00",
                            "duration_secs": 2640,
                            "plot": f"Synthetic episode {ep_num} of season {season_num} for {series['name']}.",
                            "movie_image": f"{base_url}/art/ep-{ep_id}.png",
                            "rating": "8.2",
                        },
                    })
                episodes[str(season_num)] = ep_list

            self._send_json(
                {
                    "seasons": seasons,
                    "info": {
                        "name": series["name"],
                        "plot": series["plot"],
                        "genre": cat["name"],
                        "releaseDate": "2025-09-01",
                        "rating": "8.2",
                        "cover": series["cover"],
                        "backdrop_path": series["backdrop_path"],
                        "cast": "Demo Actor C, Demo Actor D",
                        "director": "Demo Showrunner",
                    },
                    "episodes": episodes,
                },
                head_only=head_only,
            )
            return

        if action == "get_short_epg":
            stream_id = query.get("stream_id", "1001")
            channel = ds["live_by_id"].get(stream_id, ds["live"][0])
            now_epoch = int(time.time())
            anchor = now_epoch - (now_epoch % 1800)
            programs = [
                (
                    f"{channel['name']} - Current Broadcast",
                    "Live synthetic studio coverage currently airing for testing.",
                ),
                (
                    f"{channel['name']} - Up Next Briefing",
                    "Upcoming synthetic segment scheduled immediately after the current block.",
                ),
                (
                    f"{channel['name']} - Late Horizon",
                    "Following synthetic showcase program for guide scroll testing.",
                ),
            ]
            listings = []
            for idx, (title, desc) in enumerate(programs):
                start_ts = anchor + idx * 1800
                stop_ts = start_ts + 1800
                start_str = datetime.fromtimestamp(start_ts, tz=timezone.utc).strftime("%Y-%m-%d %H:%M:%S")
                end_str = datetime.fromtimestamp(stop_ts, tz=timezone.utc).strftime("%Y-%m-%d %H:%M:%S")
                listings.append({
                    "id": f"epg-{stream_id}-{idx}",
                    "epg_id": f"syn.ch.{stream_id}",
                    "channel_id": f"syn.ch.{stream_id}",
                    "title": base64.b64encode(title.encode("utf-8")).decode("ascii"),
                    "description": base64.b64encode(desc.encode("utf-8")).decode("ascii"),
                    "start": start_str,
                    "end": end_str,
                    "start_timestamp": str(start_ts),
                    "stop_timestamp": str(stop_ts),
                    "lang": "en",
                })
            self._send_json({"epg_listings": listings}, head_only=head_only)
            return

        if action in ("get_live_categories", "get_vod_categories", "get_series_categories"):
            self._send_json(
                [
                    {
                        "category_id": c["category_id"],
                        "category_name": c["category_name"],
                        "parent_id": 0,
                    }
                    for c in CATEGORIES
                ],
                head_only=head_only,
            )
            return

        if action == "get_live_streams":
            self._send_json(ds["live"], head_only=head_only)
            return

        if action == "get_vod_streams":
            self._send_json(ds["movie"], head_only=head_only)
            return

        if action == "get_series":
            self._send_json(ds["series"], head_only=head_only)
            return

        now_ts = int(time.time())
        self._send_json(
            {
                "user_info": {
                    "username": USERNAME,
                    "password": PASSWORD,
                    "message": "Synthetic demo account",
                    "auth": 1,
                    "status": "Active",
                    "exp_date": str(now_ts + 365 * 86400),
                    "is_trial": "0",
                    "active_cons": "0",
                    "created_at": str(now_ts - 86400),
                    "max_connections": "4",
                    "allowed_output_formats": ["m3u8", "ts", "mp4"],
                },
                "server_info": {
                    "url": self.server.public_host,
                    "port": str(self.server.public_port),
                    "https_port": "",
                    "server_protocol": "http",
                    "rtmp_port": "",
                    "timezone": "UTC",
                    "timestamp_now": now_ts,
                    "time_now": datetime.fromtimestamp(now_ts, tz=timezone.utc).strftime("%Y-%m-%d %H:%M:%S"),
                },
            },
            head_only=head_only,
        )


def parse_args() -> argparse.Namespace:
    parser = argparse.ArgumentParser(description="Synthetic mock IPTVnator + Xtream HTTP server")
    parser.add_argument("--host", default="0.0.0.0", help="Bind address (default: 0.0.0.0)")
    parser.add_argument("--port", type=int, default=14333, help="Bind port (default: 14333)")
    parser.add_argument("--media-dir", default="/tmp/iptvnator-mock-media", help="Media fixture directory")
    parser.add_argument("--public-host", default="10.0.2.2", help="Public host for generated URLs")
    return parser.parse_args()


def main() -> None:
    args = parse_args()
    media_dir = Path(args.media_dir)
    ensure_media_fixtures(media_dir)
    server = MockServer((args.host, args.port), media_dir=media_dir, public_host=args.public_host, port=args.port)
    print(
        f"Synthetic mock server listening on http://{args.host}:{args.port} "
        f"(public URL {server.base_url}, media {media_dir}, instance {INSTANCE_ID})",
        flush=True,
    )
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        print("Shutting down mock server.", flush=True)
    finally:
        server.server_close()


if __name__ == "__main__":
    main()
