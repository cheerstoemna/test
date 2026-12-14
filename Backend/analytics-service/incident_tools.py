"""Helpers for incident-service: grouping reports of the same fire, and photo fingerprints.

Neither needs a trained model or any external service.
"""
from __future__ import annotations

import math
from dataclasses import dataclass
from datetime import date, datetime, timezone

import numpy as np
from PIL import Image

EARTH_RADIUS_KM = 6371.0088


# ---------------------------------------------------------------- same-fire grouping

@dataclass
class Report:
    id: int
    latitude: float
    longitude: float
    occurred_at: datetime | date


def distance_km(a: Report, b: Report) -> float:
    """Great-circle (haversine) distance between two reports, in kilometres."""
    lat1, lon1, lat2, lon2 = map(math.radians, (a.latitude, a.longitude, b.latitude, b.longitude))
    h = math.sin((lat2 - lat1) / 2) ** 2 + math.cos(lat1) * math.cos(lat2) * math.sin((lon2 - lon1) / 2) ** 2
    return 2 * EARTH_RADIUS_KM * math.asin(min(1.0, math.sqrt(h)))


def _as_utc(value: datetime) -> datetime:
    return value.replace(tzinfo=timezone.utc) if value.tzinfo is None else value.astimezone(timezone.utc)


def close_in_time(a: Report, b: Report, max_hours: float) -> bool:
    """Two exact times: at most max_hours apart. If either report only has a date (incident-service's
    current fireDate), compare whole days instead: same day, or neighbouring days when the window could
    cross midnight."""
    if isinstance(a.occurred_at, datetime) and isinstance(b.occurred_at, datetime):
        return abs((_as_utc(a.occurred_at) - _as_utc(b.occurred_at)).total_seconds()) <= max_hours * 3600
    day_a = a.occurred_at.date() if isinstance(a.occurred_at, datetime) else a.occurred_at
    day_b = b.occurred_at.date() if isinstance(b.occurred_at, datetime) else b.occurred_at
    return abs((day_a - day_b).days) <= math.ceil(max_hours / 24)


def group_reports(reports: list[Report], max_distance_km: float, max_hours: float) -> list[list[Report]]:
    """Group reports that are close in place AND time.

    Groups are linked: if A is near B and B is near C, all three form one group even when A and C are
    further apart, as with a fire that spreads. Groups are sorted largest first; single reports form
    groups of one.
    """
    parent = list(range(len(reports)))

    def root(i: int) -> int:
        while parent[i] != i:
            parent[i] = parent[parent[i]]
            i = parent[i]
        return i

    for i in range(len(reports)):
        for j in range(i + 1, len(reports)):
            if (close_in_time(reports[i], reports[j], max_hours)
                    and distance_km(reports[i], reports[j]) <= max_distance_km):
                parent[root(i)] = root(j)
    groups: dict[int, list[Report]] = {}
    for i, report in enumerate(reports):
        groups.setdefault(root(i), []).append(report)
    ordered = [sorted(members, key=lambda r: r.id) for members in groups.values()]
    return sorted(ordered, key=lambda members: (-len(members), members[0].id))


# ---------------------------------------------------------------- camera metadata (EXIF)

_EXIF_IFD, _GPS_IFD = 0x8769, 0x8825
_MAKE, _MODEL, _SOFTWARE, _DATETIME = 271, 272, 305, 306
_DATETIME_ORIGINAL, _OFFSET_TIME_ORIGINAL = 36867, 36881


def _clean_text(value) -> str | None:
    if value is None:
        return None
    text = (value.decode("utf-8", "ignore") if isinstance(value, bytes) else str(value)).replace("\x00", "").strip()
    return text[:100] or None


def _gps_degrees(values, reference) -> float | None:
    try:
        degrees, minutes, seconds = (float(v) for v in values)
    except (TypeError, ValueError, ZeroDivisionError):
        return None
    result = degrees + minutes / 60 + seconds / 3600
    return round(-result if str(reference).upper().startswith(("S", "W")) else result, 6)


def camera_metadata(image: Image.Image) -> dict:
    """Read what the camera wrote inside the file: when it was taken, which device, where.

    Phone photos usually carry a date and a camera model; images saved from the internet, screenshots and
    edited pictures often carry nothing or an old date. These are hints for the officer, not proof: the data
    can be removed or faked, and some apps strip it.
    """
    result = {"takenAt": None, "cameraMake": None, "cameraModel": None, "software": None,
              "latitude": None, "longitude": None, "hasCameraData": False}
    try:
        exif = image.getexif()
    except Exception:
        return result
    if not exif:
        return result
    details = exif.get_ifd(_EXIF_IFD) if _EXIF_IFD in exif else {}
    taken = _clean_text(details.get(_DATETIME_ORIGINAL) or exif.get(_DATETIME))
    if taken:
        try:
            parsed = datetime.strptime(taken[:19], "%Y:%m:%d %H:%M:%S")
            offset = _clean_text(details.get(_OFFSET_TIME_ORIGINAL))
            result["takenAt"] = parsed.isoformat() + (offset if offset and len(offset) == 6 else "")
        except ValueError:
            pass
    result["cameraMake"] = _clean_text(exif.get(_MAKE))
    result["cameraModel"] = _clean_text(exif.get(_MODEL))
    result["software"] = _clean_text(exif.get(_SOFTWARE))
    if _GPS_IFD in exif:
        gps = exif.get_ifd(_GPS_IFD)
        if 2 in gps and 4 in gps:
            latitude, longitude = _gps_degrees(gps[2], gps.get(1, "N")), _gps_degrees(gps[4], gps.get(3, "E"))
            if latitude is not None and longitude is not None and -90 <= latitude <= 90 and -180 <= longitude <= 180:
                result["latitude"], result["longitude"] = latitude, longitude
    result["hasCameraData"] = bool(result["takenAt"] or result["cameraMake"] or result["cameraModel"])
    return result


# ---------------------------------------------------------------- photo fingerprints

def _dct_matrix(size: int) -> np.ndarray:
    k = np.arange(size)
    matrix = np.cos(np.pi * (2 * k[None, :] + 1) * k[:, None] / (2 * size)) * math.sqrt(2 / size)
    matrix[0] /= math.sqrt(2)
    return matrix


_DCT_32 = _dct_matrix(32)


def fingerprint(image: Image.Image) -> str:
    """Perceptual hash (pHash): a 64-bit fingerprint of what the photo looks like, as 16 hex characters.

    The photo is shrunk to 32x32 greyscale, transformed to frequencies (DCT), and the 8x8 lowest
    frequencies are compared with their median. Re-saving, resizing, small colour or brightness changes
    keep nearly the same fingerprint; a different photo gets a very different one. Large crops or
    mirroring do change it.
    """
    pixels = np.asarray(image.convert("L").resize((32, 32), Image.Resampling.LANCZOS), dtype=np.float64)
    low = (_DCT_32 @ pixels @ _DCT_32.T)[:8, :8].flatten()
    bits = low > np.median(low[1:])  # ignore the overall brightness term when choosing the threshold
    value = 0
    for bit in bits:
        value = (value << 1) | int(bit)
    return f"{value:016x}"


def fingerprint_distance(a: str, b: str) -> int:
    """Number of differing bits (0 = identical look, 64 = opposite). Up to about 10 means the same photo."""
    return bin(int(a, 16) ^ int(b, 16)).count("1")
