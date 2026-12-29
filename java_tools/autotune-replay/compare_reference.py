"""Check versioned VE regression inputs against a reference Git revision, without checking it out."""
from pathlib import Path
import argparse
import ast
import hashlib
import re
import struct
import subprocess
import sys

ROOT = Path(__file__).resolve().parents[2]
UI = Path("java_console/ui/src/test/resources/com/rusefi/ui/widgets/tune")
MODEL = Path("java_console/models/src/test/resources/com/rusefi/autotune")
ENDPOINTS = ROOT / UI / "pane-ve.properties"


# Extracted from 144259ed99fa560ee138d9ce013854b602566c6a. CI has a shallow checkout.
PIN = "fb2cfb1e8700c56662be8ebc95a64178f045c9b6384cf8cf56028b3bae0256e8"


def pinned():
    digest = hashlib.sha256()
    files = sorted(p for p in (ROOT / MODEL).rglob("*") if p.is_file())
    for path in files + [ENDPOINTS]:
        digest.update(path.relative_to(ROOT).as_posix().encode())
        digest.update(hashlib.sha256(path.read_bytes()).digest())
    print(f"VE fixtures ({len(files)} model traces and pane expectations) SHA256 {digest.hexdigest()}")
    return digest.hexdigest() != PIN


def git(*args):
    return subprocess.check_output(["git", *args], cwd=ROOT)


def compare(ref, update):
    tree = git("rev-parse", "--verify", "--end-of-options", ref + "^{tree}").decode().strip()
    mismatches = []
    endpoints = {}
    checked = 0
    first_edits = {}
    for path in git("ls-tree", "-r", "--name-only", tree, str(UI)).decode().splitlines():
        relative = Path(path).relative_to(UI)
        if relative.parts[0] not in ("live-reference", "delay-parity"):
            continue
        source = git("show", f"{tree}:{path}")
        if relative.name.startswith("pane-"):
            if not relative.name.startswith(("pane-start-stop-burn-", "pane-second-start-", "pane-hand-edit-", "pane-trims-other-load-", "pane-restore-band-", "pane-keep-armed-", "pane-trims-unread-", "pane-restore-trim-free-")):
                edits = re.findall(r"^edit 1 t [^ ]+ (Rear|Front) c([0-9]+) r([0-9]+) .* -> ([0-9.]+)/", source.decode(), re.M)
                if not edits:
                    raise ValueError(f"Missing initial VE edit in {path}")
                first_edits[relative.stem + "-first"] = [
                    f"{(20 if bank == 'Front' else 0) + int(row) * 5 + int(col)}:{round(float(value) * 10)}"
                    for bank, col, row, value in edits
                ]
                continue
            # HD81 test image contains two 4x5 U16 tables in tenths starting at offset 18.
            data = re.search(r"^end ram (\[.*\])$", source.decode(), re.M)
            if data is None:
                raise ValueError(f"Missing final RAM in {path}")
            ram = bytes(n & 255 for n in ast.literal_eval(data[1]))
            endpoints[relative.stem] = struct.unpack_from("<40H", ram, 18)
        else:
            local = ROOT / MODEL / relative
            if not local.exists() or local.read_bytes() != source:
                mismatches.append(str(relative))
            checked += 1
    if checked != 87 or len(endpoints) != 16 or len(first_edits) != 4:
        raise ValueError("Unexpected number of VE model or pane traces")
    text = "".join(name + "=" + ",".join(map(str, cells)) + "\n" for name, cells in sorted(endpoints.items()))
    text += "".join(name + "=" + ",".join(edits) + "\n" for name, edits in sorted(first_edits.items()))
    if update:
        ENDPOINTS.parent.mkdir(parents=True, exist_ok=True)
        ENDPOINTS.write_text(text)
    elif not ENDPOINTS.exists() or ENDPOINTS.read_text() != text:
        mismatches.append(ENDPOINTS.name)
    print(f"Checked {checked} model traces and {len(endpoints)} pane endpoints against {ref}")
    print("First edit only:", ", ".join(sorted(first_edits)))
    for name in mismatches:
        print("Reference mismatch:", name, file=sys.stderr)
    return bool(mismatches)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("ref", nargs="?", default="ve-autotune")
    parser.add_argument("--update-endpoints", action="store_true", help="Replace the pane test data from Git")
    parser.add_argument("--pinned", action="store_true", help="Verify the checked-in fixtures without Git history")
    args = parser.parse_args()
    if args.pinned:
        if args.update_endpoints:
            parser.error("--pinned cannot update endpoints")
        sys.exit(pinned())
    sys.exit(compare(args.ref, args.update_endpoints))
