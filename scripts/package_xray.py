"""Package the verified XTLS Android executable for each selected APK ABI."""
import hashlib
import shutil
import sys
import tempfile
import urllib.request
import zipfile
from pathlib import Path

VERSION = "v26.11.9"
ARCHIVES = {
    "arm64-v8a": ("arm64-v8a", "edcefc25b9b3195b11e18624c8269a969d6aabc39c6298a9a5ab29de15d46f3b"),
    "x86_64": ("amd64", "48c266cdb9660dade968814e2f91d84e6aff534b7c3762ca3e385fb8aa475bd8"),
}
def package(root, abi, assets=None):
    arch, digest = ARCHIVES[abi]
    url = f"https://github.com/XTLS/Xray-core/releases/download/{VERSION}/Xray-android-{arch}.zip"
    with tempfile.TemporaryFile() as tmp:
        with urllib.request.urlopen(url, timeout=120) as response:
            shutil.copyfileobj(response, tmp)
        tmp.seek(0)
        if hashlib.sha256(tmp.read()).hexdigest() != digest:
            raise ValueError(f"Unexpected Xray archive hash for {abi}")
        with zipfile.ZipFile(tmp) as archive:
            dest = root / abi / "liblitegram_xray.so"
            dest.parent.mkdir(parents=True, exist_ok=True)
            with archive.open("xray") as source, dest.with_suffix(".tmp").open("wb") as out:
                shutil.copyfileobj(source, out)
            dest.with_suffix(".tmp").replace(dest)
            if assets is not None:
                assets.mkdir(parents=True, exist_ok=True)
                for name in ("geosite.dat", "geoip.dat"):
                    with archive.open(name) as source, (assets / name).open("wb") as out:
                        shutil.copyfileobj(source, out)

if __name__ == "__main__":
    for i, abi in enumerate(sys.argv[3:]):
        package(Path(sys.argv[1]), abi, Path(sys.argv[2]) / "xray" if i == 0 else None)
