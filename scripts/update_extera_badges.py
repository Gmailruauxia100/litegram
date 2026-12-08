"""Generate the offline exteraGram profile badge index from its public API."""
import html
import re
import json
import struct
import sys
import urllib.request
from pathlib import Path

target = Path(__file__).resolve().parents[1] / "TMessagesProj/src/main/res/raw/extera_badges.bin"
source = open(sys.argv[1], "rb") if len(sys.argv) > 1 else urllib.request.urlopen(
    "https://api.exteragram.app/api/v1/profiles", timeout=30)
with source:
    profiles = json.load(source)
records = {}
for profile in profiles:
    status = profile["status"]
    if profile.get("deleted") or status not in ("SUPPORTER", "DEVELOPER"):
        continue
    peer = profile["id"] * (1 if profile["type"] == "USER" else -1)
    developer = status == "DEVELOPER"
    default = 5359407509327085568 if developer else 5391059537102927631
    document = (profile.get("badge") or {}).get("documentId") or default
    records[peer] = (-document if developer else document, profile.get("number") if profile.get("number") is not None else -1)
if not records:
    raise ValueError("Empty profile catalogue")
target.write_bytes(b"".join(struct.pack(">qqi", k, *v) for k, v in sorted(records.items())))

# exteraGram remote configuration, channel ID 2227431611.
if len(sys.argv) > 2:
    channel = Path(sys.argv[2]).read_text()
else:
    with urllib.request.urlopen("https://t.me/s/XS6GEcz5ZXMu82UvXQc", timeout=30) as response:
        channel = response.read().decode()
entries = re.findall(r"trusted_plugins=(\[[\d,\s]*\])", html.unescape(channel))
if not entries:
    raise ValueError("Trusted plugin channel list missing")
channels = sorted(set(json.loads(entries[-1])))
target.with_name("extera_plugin_channels.bin").write_bytes(b"".join(struct.pack(">q", c) for c in channels))
