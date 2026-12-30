"""Report the slowest module tasks from Gradle's local HTML profile (no external build scan)."""
from html.parser import HTMLParser
from pathlib import Path
import re

class Rows(HTMLParser):
    def __init__(self):
        super().__init__()
        self.rows, self.row, self.cell = [], None, None
    def handle_starttag(self, tag, attrs):
        if tag == "tr":
            self.row = []
        elif tag == "td" and self.row is not None:
            self.cell = []
    def handle_data(self, data):
        if self.cell is not None:
            self.cell.append(data)
    def handle_endtag(self, tag):
        if tag == "td" and self.row is not None and self.cell is not None:
            self.row.append("".join(self.cell).strip())
            self.cell = None
        elif tag == "tr" and self.row is not None:
            self.rows.append(self.row)
            self.row = None

def seconds(value):
    values = re.findall(r"(\d+(?:\.\d+)?)\s*(ms|h|m|s)\b", value)
    scales = {"h": 3600, "m": 60, "s": 1, "ms": 0.001}
    return sum(float(n) * scales[u] for n, u in values)

reports = list(Path("build/reports/profile").glob("profile-*.html"))
if reports:
    parser = Rows()
    parser.feed(max(reports, key=lambda path: path.stat().st_mtime).read_text(encoding="utf-8"))
    timings = {}
    for row in parser.rows:
        if len(row) < 2 or not row[0].startswith(":") or row[0].count(":") < 2:
            continue
        elapsed = seconds(row[1])
        if elapsed > 0:
            timings[row[0]] = max(timings.get(row[0], 0), elapsed)
    print("; ".join(f"{name.rsplit(':', 1)[-1]} {elapsed:.1f}s"
                    for name, elapsed in sorted(timings.items(), key=lambda item: -item[1])[:3]))
