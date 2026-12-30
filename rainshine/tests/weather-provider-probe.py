#!/usr/bin/env python3
"""Bounded live checks for Rainshine's public forecast-map providers."""
import concurrent.futures
import datetime as dt
import os
import re
import signal
import struct
import urllib.parse
import urllib.request
import xml.etree.ElementTree as ET
import zlib

NOAA = "https://digital.weather.gov/ndfd.conus/wms"
GEOMET = "https://geo.weather.gc.ca/geomet"
TEMPERATURE = "GDPS_15km_AirTemp_2m"
NOW = dt.datetime.now(dt.timezone.utc)
PNG = b"\x89PNG\r\n\x1a\n"
BASE = {"SERVICE": "WMS", "VERSION": "1.3.0"}
USER_AGENT = "Rainshine Weather (personal Android forecast map)"


def fetch(label, endpoint, parameters, limit):
    url = endpoint + "?" + urllib.parse.urlencode({**BASE, **parameters})
    try:
        request = urllib.request.Request(url, headers={"User-Agent": USER_AGENT})
        with urllib.request.urlopen(request, timeout=7) as response:
            data = response.read(limit + 1)
            print(f"{label}: HTTP {response.status}, {len(data)} bytes", flush=True)
            return data if len(data) <= limit else b""
    except (OSError, ValueError) as exc:
        print(f"{label}: {exc}", flush=True)
        return b""


def parse_time(raw):
    try:
        value = dt.datetime.fromisoformat(raw.replace("Z", "+00:00"))
        return value if value.tzinfo else value.replace(tzinfo=dt.timezone.utc)
    except (TypeError, ValueError, AttributeError):
        return None


def valid_times(raw):
    start = NOW - dt.timedelta(hours=3)
    end = NOW + dt.timedelta(days=7)
    times = set()
    for item in raw.split(","):
        fields = item.strip().split("/")
        time = parse_time(fields[0])
        if time is None:
            continue
        if len(fields) == 1 and start <= time <= end:
            times.add(time)
        if len(fields) != 3:
            continue
        stop = parse_time(fields[1])
        duration = re.fullmatch(r"P(?:(\d+)D)?(?:T(?:(\d+)H)?(?:(\d+)M)?)?", fields[2])
        if not stop or not duration:
            continue
        days, hours, minutes = (int(n or 0) for n in duration.groups())
        step = dt.timedelta(days=days, hours=hours, minutes=minutes)
        if step <= dt.timedelta():
            continue
        if time < start:
            time += step * ((start - time + step - dt.timedelta(microseconds=1)) // step)
        for _ in range(1200):
            if time > min(stop, end):
                break
            times.add(time)
            time += step
    return sorted(times)


def tag(node):
    return node.tag.rsplit("}", 1)[-1]


def dimensions(raw, layer):
    try:
        root = ET.fromstring(raw)
    except ET.ParseError:
        # Some NOAA responses have invalid markup outside the requested layer.
        text = raw.decode("utf-8", errors="replace")
        prefix = r"(?:[\w.-]+:)?"
        match = re.search(rf"<{prefix}Name\b[^>]*>\s*{re.escape(layer)}\s*</{prefix}Name\s*>", text, re.I)
        if not match:
            return "", None, None
        leaf = re.split(rf"</?{prefix}Layer(?:\s|>)", text[match.end():], maxsplit=1, flags=re.I)[0]
        time = re.search(rf"<{prefix}(?:Dimension|Extent)\b[^>]*\bname=['\"]vtit['\"][^>]*>([^<]*)", leaf, re.I)
        return (time[1], "vtit", None) if time else ("", None, None)

    parents = {child: parent for parent in root.iter() for child in parent}
    leaf = next((parents.get(node) for node in root.iter()
                 if tag(node) == "Name" and (node.text or "").strip() == layer), None)
    raw_times, time_name, model_run = "", None, None
    while leaf is not None:
        for node in leaf:
            if tag(node) not in ("Dimension", "Extent"):
                continue
            name = node.attrib.get("name", "").lower()
            if not raw_times and name in ("time", "vtit") and (node.text or "").strip():
                raw_times, time_name = node.text, name
            if model_run is None and name == "reference_time":
                model_run = parse_time(node.attrib.get("default"))
        leaf = parents.get(leaf)
    return raw_times, time_name, model_run


def paeth(left, up, up_left):
    estimate = left + up - up_left
    return min((left, up, up_left), key=lambda value: abs(estimate - value))


def png_visibility(data):
    """Check ordinary RGBA and indexed WMS PNGs for at least one visible pixel."""
    if not data.startswith(PNG):
        return "not a PNG"
    header = None
    transparency = b""
    compressed = []
    pos = len(PNG)
    while pos + 12 <= len(data):
        length, kind = struct.unpack_from(">I4s", data, pos)
        chunk = data[pos + 8:pos + 8 + length]
        if len(chunk) != length:
            return "truncated PNG"
        if kind == b"IHDR" and length == 13:
            header = struct.unpack(">IIBBBBB", chunk)
        elif kind == b"tRNS":
            transparency = chunk
        elif kind == b"IDAT":
            compressed.append(chunk)
        elif kind == b"IEND":
            break
        pos += length + 12
    if header is None or not compressed:
        return "incomplete PNG"
    width, height, depth, image_type, _, _, interlace = header
    if (width, height) != (256, 256) or interlace:
        return "unchecked PNG format"
    if image_type in (0, 2, 3) and not transparency:
        return "visible (opaque PNG)"
    channels = {3: 1, 4: 2, 6: 4}.get(image_type)
    if channels is None or (image_type != 3 and depth != 8) or depth not in (1, 2, 4, 8):
        return "unchecked PNG format"
    row_size = (width * channels * depth + 7) // 8
    stride = max(1, (channels * depth + 7) // 8)
    expected = height * (row_size + 1)
    try:
        raw = zlib.decompressobj().decompress(b"".join(compressed), expected + 1)
    except zlib.error:
        return "invalid PNG data"
    if len(raw) != expected:
        return "invalid PNG scanlines"

    previous = bytearray(row_size)
    for pos in range(0, expected, row_size + 1):
        kind = raw[pos]
        if kind > 4:
            return "invalid PNG filter"
        row = bytearray(raw[pos + 1:pos + row_size + 1])
        for index in range(row_size):
            left = row[index - stride] if index >= stride else 0
            up = previous[index]
            up_left = previous[index - stride] if index >= stride else 0
            predictors = (0, left, up, (left + up) // 2, paeth(left, up, up_left))
            row[index] = (row[index] + predictors[kind]) & 0xff
        if image_type == 3:
            mask = (1 << depth) - 1
            for byte in row:
                for shift in range(8 - depth, -1, -depth):
                    palette_index = (byte >> shift) & mask
                    if palette_index >= len(transparency) or transparency[palette_index]:
                        return "visible"
        elif any(row[channels - 1::channels]):
            return "visible"
        previous = row
    return "fully transparent"


def probe(endpoint, layer, catalog, label, zoom, x, y):
    raw, dimension, model_run = dimensions(catalog, layer)
    times = valid_times(raw)
    print(f"{label}: {len(times)} forecast valid times", flush=True)
    if not times:
        print(f"{label}: no verified time; skipping tile", flush=True)
        return
    stamp = min(times, key=lambda value: abs(value - NOW))
    world = 20037508.342789244
    step = 2 * world / (1 << zoom)
    west, north = -world + x * step, world - y * step
    query = {
        "REQUEST": "GetMap", "LAYERS": layer, "STYLES": "", "CRS": "EPSG:3857",
        "WIDTH": 256, "HEIGHT": 256, "FORMAT": "image/png", "TRANSPARENT": "TRUE",
        "BBOX": f"{west},{north-step},{west+step},{north}",
    }
    if endpoint == GEOMET:
        query["TIME"] = stamp.strftime("%Y-%m-%dT%H:%M:%SZ")
        query["INTERPOLATION"] = "TRUE"
        if model_run and model_run <= NOW:
            query["DIM_REFERENCE_TIME"] = model_run.strftime("%Y-%m-%dT%H:%M:%SZ")
    else:
        query["SEASON"] = "0"
        query[dimension.upper()] = stamp.strftime("%Y-%m-%dT%H:%M") if dimension == "vtit" else stamp.isoformat()
    pixels = fetch(f"{label} tile", endpoint, query, 1_000_000)
    print(f"{label} PNG visibility: {png_visibility(pixels)}", flush=True)


def main():
    with concurrent.futures.ThreadPoolExecutor(max_workers=4) as pool:
        noaa = pool.submit(fetch, "regional WMS catalog", NOAA, {"REQUEST": "GetCapabilities"}, 15_000_000)
        geomet = pool.submit(fetch, "GeoMet temperature catalog", GEOMET,
                             {"REQUEST": "GetCapabilities", "layer": TEMPERATURE}, 512_000)
        catalog = noaa.result()
        tasks = [
            pool.submit(probe, NOAA, "ndfd.conus.sky", catalog, "NOAA clouds", 5, 7, 12),
            pool.submit(probe, NOAA, "ndfd.conus.windspd.gridbarbs", catalog, "NOAA wind barbs", 7, 30, 49),
            pool.submit(probe, NOAA, "ndfd.conus.windspd.points.metric", catalog, "NOAA wind points", 7, 30, 49),
            pool.submit(probe, GEOMET, TEMPERATURE, geomet.result(), "GeoMet temperature", 7, 30, 49),
        ]
        for task in tasks:
            task.result()


def timeout(*_args):
    print("Weather provider probe hit its 27-second time budget", flush=True)
    os._exit(0)


if __name__ == "__main__":
    signal.signal(signal.SIGALRM, timeout)
    signal.alarm(27)
    try:
        main()
    except Exception as exc:
        print(f"Provider probe: {type(exc).__name__}: {exc}", flush=True)
    finally:
        signal.alarm(0)
