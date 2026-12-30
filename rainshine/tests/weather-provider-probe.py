#!/usr/bin/env python3
"""Non-blocking live NOAA diagnostics: public, generic CONUS weather tile only."""
import concurrent.futures
import datetime as dt
import json
import os
import re
import signal
import urllib.error
import urllib.parse
import urllib.request
import xml.etree.ElementTree as ET

WMS = "https://digital.weather.gov/ndfd/wms"
REGIONAL = "https://digital.weather.gov/ndfd.conus/wms"
ISSUES = "https://digital.weather.gov/scripts/get_issuancetimes.php"
ARCGIS = "https://mapservices.weather.noaa.gov/raster/rest/services/NDFD/NDFD_temp/MapServer"
NOW = dt.datetime.now(dt.timezone.utc).replace(minute=0, second=0, microsecond=0)
VALID = NOW.strftime("%Y-%m-%dT%H:%M")
ELEMENTS = ("temp", "sky", "wspd")
WIND_LAYERS = ("windspd.gridbarbs", "windspd.points.metric")
UA = "Rainshine Weather (personal Android forecast map)"
PNG = b"\x89PNG\r\n\x1a\n"


def timeout(*_args):
    print("NOAA provider probe hit its 27-second time budget", flush=True)
    os._exit(0)


def fetch(label, url, limit):
    try:
        req = urllib.request.Request(url, headers={"User-Agent": UA})
        with urllib.request.urlopen(req, timeout=5) as response:
            data = response.read(limit + 1)
            ctype = response.headers.get("Content-Type", "unknown")
            print(f"{label}: HTTP {response.status}, {ctype}, {len(data)} bytes"
                  + (" (oversize)" if len(data) > limit else ""), flush=True)
            return data if len(data) <= limit else b""
    except urllib.error.HTTPError as exc:
        print(f"{label}: HTTP {exc.code}, {exc.headers.get('Content-Type', 'unknown')}", flush=True)
    except Exception as exc:
        print(f"{label}: {type(exc).__name__}", flush=True)
    return b""


def parse_time(value):
    try:
        stamp = dt.datetime.fromisoformat(value.replace("Z", "+00:00"))
        return stamp if stamp.tzinfo else stamp.replace(tzinfo=dt.timezone.utc)
    except (TypeError, ValueError, AttributeError):
        return None


def times_for(data, element):
    text = data.decode("utf-8", errors="replace")
    tag = r"(?:[\w.-]+:)?"
    name = re.compile(rf"<{tag}Name\b[^>]*>\s*ndfd\.conus\.{re.escape(element)}\s*</{tag}Name\s*>", re.I)
    boundary = re.compile(rf"</?{tag}Layer(?:\s|>)", re.I)
    dims = re.compile(rf"<{tag}(Dimension|Extent)\b([^>]*)>([^<]*)</{tag}(?:Dimension|Extent)\s*>", re.I)
    result = []
    for match in name.finditer(text):
        end_match = boundary.search(text, match.end())
        end = min(end_match.start() if end_match else len(text), match.end() + 500_000)
        for dim in dims.finditer(text, match.end(), end):
            if not re.search(r"""\bname\s*=\s*['"]vtit['"]""", dim[2], re.I):
                continue
            for token in dim[3].split(","):
                # Only use real advertised timestamps; skip unexpanded intervals.
                stamp = parse_time(token.strip())
                if stamp and NOW - dt.timedelta(hours=3) <= stamp <= NOW + dt.timedelta(days=7):
                    result.append(stamp)
    if result:
        return sorted(set(result))

    # Well-formed catalogs can also advertise times on a parent layer.
    try:
        root = ET.fromstring(text)
    except ET.ParseError:
        return []
    parents = {child: parent for parent in root.iter() for child in parent}
    for node in root.iter():
        if node.tag.rsplit("}", 1)[-1] != "Name" or (node.text or "").strip().lower() != f"ndfd.conus.{element}":
            continue
        layer = parents.get(node)
        while layer is not None:
            for child in layer:
                if child.tag.rsplit("}", 1)[-1] not in ("Extent", "Dimension"):
                    continue
                if child.attrib.get("name", "").lower() == "vtit" and child.text:
                    return sorted({
                        stamp for token in child.text.split(",") if (stamp := parse_time(token.strip()))
                        and NOW - dt.timedelta(hours=3) <= stamp <= NOW + dt.timedelta(days=7)
                    })
            layer = parents.get(layer)
    return []


def issuance(data):
    try:
        value = json.loads(data)
    except Exception:
        return None, "invalid JSON"
    if isinstance(value, dict):
        values = next((value[key] for key in ("issuanceTimes", "issuancetimes", "issuance_times", "times")
                       if isinstance(value.get(key), list)), [])
        shape = f"object, known list length {len(values)}"
    elif isinstance(value, list):
        values, shape = value, f"list length {len(value)}"
    else:
        return None, f"{type(value).__name__}"
    stamps = []
    for item in values[:500]:
        options = (item,) if isinstance(item, str) else (
            tuple(item.get(k) for k in ("issuanceTime", "issuancetime", "issuance_time", "it", "time"))
            if isinstance(item, dict) else ()
        )
        for option in options:
            parsed = parse_time(option)
            if parsed and NOW - dt.timedelta(days=8) <= parsed <= NOW:
                stamps.append(parsed)
    return max(stamps) if stamps else None, shape


def main():
    # Same WMS URL and publicly documented alternate metadata path as the app.
    # Requests are independent and bounded, even during provider outages.
    start = int((NOW - dt.timedelta(hours=1)).timestamp() * 1000)
    end = int((NOW + dt.timedelta(days=1)).timestamp() * 1000)
    footprint = urllib.parse.urlencode({
        "f": "json", "where": "1=1", "time": f"{start},{end}", "outFields": "idp_validtime",
        "returnGeometry": "false", "returnDistinctValues": "true",
    })
    requests = {
        "regional WMS catalog": (REGIONAL + "?REQUEST=GetCapabilities", 15_000_000),
        "general WMS catalog": (WMS + "?REQUEST=GetCapabilities", 15_000_000),
        "CloudGIS temp footprints": (ARCGIS + "/3/query?" + footprint, 512_000),
    }
    requests.update({f"{el} issue list": (ISSUES + "?" + urllib.parse.urlencode({
        "grid": "ndfd", "elmt": el, "region": "conus", "vt": VALID,
    }), 512_000) for el in ELEMENTS})
    with concurrent.futures.ThreadPoolExecutor(max_workers=6) as pool:
        futures = {label: pool.submit(fetch, label, url, limit) for label, (url, limit) in requests.items()}
        results = {label: future.result() for label, future in futures.items()}
        try:
            rows = json.loads(results["CloudGIS temp footprints"]).get("features", [])
            temp_times = sorted({
                value for row in rows if isinstance(value := row.get("attributes", {}).get("idp_validtime"), int)
                and start <= value <= end
            })
        except (ValueError, TypeError, AttributeError):
            temp_times = []
        print(f"CloudGIS: {len(temp_times)} usable footprint valid times", flush=True)
        # Diagnose naming variants and whether a named layer's time dimension exists.
        catalog = results["regional WMS catalog"].decode("utf-8", errors="replace")
        names = re.findall(r"<(?:[\w.-]+:)?Name\b[^>]*>\s*([^<]+?)\s*</(?:[\w.-]+:)?Name\s*>", catalog, re.I)
        for element, pattern in (("temp", r"temp|t2m|temperature"), ("wind", r"wspd|wind|wgust")):
            candidates = [name for name in names if "conus" in name.lower() and re.search(pattern, name, re.I)]
            print(f"{element} layer candidates: {', '.join(candidates[:12]) or 'none'}", flush=True)
            for name in candidates[:4]:
                match = re.search(r"<(?:[\w.-]+:)?Name\b[^>]*>\s*" + re.escape(name) + r"\s*</(?:[\w.-]+:)?Name\s*>", catalog, re.I)
                if not match:
                    continue
                tail = catalog[match.end():match.end()+500000]
                leaf = re.split(r"</?(?:[\w.-]+:)?Layer(?:\s|>)", tail, maxsplit=1, flags=re.I)[0]
                dimension = re.search(r"<(?:[\w.-]+:)?(?:Dimension|Extent)\b[^>]*\bname\s*=\s*['\"]vtit['\"][^>]*>([^<]*)", leaf, re.I)
                if dimension:
                    print(f"layer dimension {name}: {dimension[1].strip()[:95]}", flush=True)
                else:
                    print(f"layer dimension {name}: no leaf vtit", flush=True)
        # A generic central-U.S. tile at z=7 is close enough for wind labels/barbs.
        world = 20037508.342789244
        step = 2 * world / 128
        w, n = -world + 30 * step, world - 49 * step
        bbox = f"{w},{n-step},{w+step},{n}"
        probes = []
        if temp_times:
            time = min(temp_times, key=lambda stamp: abs(stamp - int(NOW.timestamp() * 1000)))
            query = urllib.parse.urlencode({
                "bbox": bbox, "bboxSR": 3857, "imageSR": 3857, "size": "256,256",
                "format": "png32", "transparent": "true", "layers": "show:4", "time": time, "f": "image",
            })
            probes.append(("CloudGIS temp", pool.submit(fetch, "CloudGIS temp tile", ARCGIS + "/export?" + query, 2_000_000)))
        for el in ELEMENTS + WIND_LAYERS:
            regional = times_for(results["regional WMS catalog"], el)
            general = times_for(results["general WMS catalog"], el)
            issue, shape = issuance(results[f"{el} issue list"]) if el in ELEMENTS else (None, "not queried")
            print(f"{el}: {len(regional)} regional valid times, {len(general)} general valid times; "
                  f"issuance response {shape}, usable={issue is not None}", flush=True)
            times = regional or general
            if times:
                vt = min(times, key=lambda stamp: abs((stamp - NOW).total_seconds())).strftime("%Y-%m-%dT%H:%M")
            elif issue:
                vt = VALID + "_" + issue.strftime("%Y-%m-%dT%H:%M")
            else:
                print(f"{el}: no verified valid time; skipping tile", flush=True)
                continue
            query = urllib.parse.urlencode({
                "SERVICE": "WMS", "VERSION": "1.3.0", "REQUEST": "GetMap",
                "LAYERS": f"ndfd.conus.{el}", "STYLES": "", "CRS": "EPSG:3857",
                "WIDTH": "256", "HEIGHT": "256", "FORMAT": "image/png",
                "TRANSPARENT": "TRUE", "BBOX": bbox, "SEASON": "0", "VTIT": vt,
            })
            endpoint = REGIONAL if regional else WMS
            probes.append((el, pool.submit(fetch, f"{el} WMS tile", endpoint + "?" + query, 2_000_000)))
        for el, future in probes:
            print(f"{el} WMS PNG signature: {future.result().startswith(PNG)}", flush=True)


if __name__ == "__main__":
    signal.signal(signal.SIGALRM, timeout)
    signal.alarm(27)
    try:
        main()
    except Exception as exc:
        print("Provider probe:", type(exc).__name__, flush=True)
    finally:
        signal.alarm(0)
