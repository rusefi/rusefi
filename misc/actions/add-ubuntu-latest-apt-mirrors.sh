#!/usr/bin/env bash

# Run as root. With package arguments, retry a bounded download on an alternate
# official Ubuntu archive only after the runner-configured source attempt fails.
#
# "apt-get update" can succeed without reading any Ubuntu archive index when the
# runner's Ubuntu sources are missing or inactive. Each attempt therefore checks
# that the index is usable; the last resort writes a fresh Ubuntu source because
# rewriting the mirror host of inactive sources changes nothing.
set -euo pipefail

sources_dir="${APT_SOURCES_DIR:-/etc/apt}"
packages=("$@")

diagnostics_printed=false

print_diagnostics() {
    if [[ "$diagnostics_printed" == true ]]; then
        return
    fi
    diagnostics_printed=true
    {
        echo "::group::APT source diagnostics"
        local source
        for source in "$sources_dir"/sources.list "$sources_dir"/sources.list.d/* \
                "$sources_dir"/apt-mirrors.txt "$sources_dir"/mirrors/*; do
            if [[ -f "$source" ]]; then
                echo "--- $source"
                cat "$source"
            fi
        done
        echo "--- apt-cache policy"
        apt-cache policy || true
        echo "::endgroup::"
    } >&2
}

# Succeeds when the package index can satisfy the request: every requested
# package has an install candidate, or without packages an Ubuntu archive is loaded.
index_is_usable() {
    # Capture apt-cache output before matching: under "pipefail", "grep -q" exits
    # on the first match and apt-cache then dies of SIGPIPE, failing the pipeline.
    local package policy missing=()
    if ((${#packages[@]} == 0)); then
        policy="$(apt-cache policy)" || true
        if grep -q 'o=Ubuntu' <<<"$policy"; then
            return 0
        fi
        echo "APT update loaded no Ubuntu archive index" >&2
        return 1
    fi
    for package in "${packages[@]}"; do
        policy="$(apt-cache policy "$package")" || true
        if ! grep -Eq '^ +Candidate: [^(]' <<<"$policy"; then
            missing+=("$package")
        fi
    done
    if ((${#missing[@]})); then
        echo "APT update left no install candidate for: ${missing[*]}" >&2
        return 1
    fi
}

attempt() {
    timeout --kill-after=10s "${APT_UPDATE_TIMEOUT:-2m}" \
        apt-get -o APT::Update::Error-Mode=any -o Acquire::Retries=3 update || return $?
    if ! index_is_usable; then
        print_diagnostics
        return 2
    fi
    if ((${#packages[@]})); then
        timeout --kill-after=10s "${APT_DOWNLOAD_TIMEOUT:-3m}" \
            apt-get -o Acquire::Retries=3 --download-only install -y "${packages[@]}"
    fi
}

# Replaces unusable Ubuntu sources with the layout of a healthy hosted runner.
# No "Architectures:" field: it would limit the index to the baseline architecture,
# and on images installed from a variant such as amd64v3 apt then resolves the
# request by downgrading the installed toolchain.
fresh_source_tried=false

try_fresh_source() {
    if [[ "$fresh_source_tried" == true ]]; then
        return 1
    fi
    fresh_source_tried=true
    local codename keyring=/usr/share/keyrings/ubuntu-archive-keyring.gpg
    codename="$(. /etc/os-release && echo "${VERSION_CODENAME:-}")"
    if [[ -z "$codename" || ! -f "$keyring" ]]; then
        return 1
    fi
    local uris
    if [[ -s "$sources_dir/apt-mirrors.txt" ]]; then
        # the runner's own mirror list, regional mirror first
        uris="mirror+file:$sources_dir/apt-mirrors.txt"
    else
        case "$(dpkg --print-architecture)" in
            amd64|i386) uris=http://archive.ubuntu.com/ubuntu ;;
            *) uris=http://ports.ubuntu.com/ubuntu-ports ;;
        esac
    fi
    local fallback="$sources_dir/sources.list.d/rusefi-ubuntu-fallback.sources"
    mkdir -p "$(dirname "$fallback")"
    printf '%s\n' \
        "Types: deb" \
        "URIs: $uris" \
        "Suites: $codename $codename-updates $codename-backports $codename-security" \
        "Components: main universe restricted multiverse" \
        "Signed-By: $keyring" > "$fallback"
    echo "APT sources are unusable; retrying with a fresh $uris source for $codename" >&2
    if attempt; then
        exit 0
    fi
    # Do not leave a duplicate source behind for later steps.
    rm -f "$fallback"
    return 1
}

status=0
attempt || status=$?
if ((status == 0)); then
    exit 0
fi
if ((status == 2)); then
    # The update worked but no Ubuntu source is active: another mirror host cannot help.
    try_fresh_source || true
fi

for mirror in azure.archive.ubuntu.com archive.ubuntu.com; do
    if ! python3 - "$sources_dir" "$mirror" <<'PY'
import pathlib
import re
import sys

root = pathlib.Path(sys.argv[1])
mirror = sys.argv[2]
host = r"(?:[a-z0-9-]+\.)*ec2\.archive\.ubuntu\.com|(?:security|azure\.archive|archive)\.ubuntu\.com"
url = re.compile(rf"(?P<scheme>https?)://(?:{host})(?=/ubuntu/?(?:\s|$))", re.IGNORECASE)

def replace(text):
    return url.sub(lambda match: f"{match['scheme']}://{mirror}", text)

files = [root / "sources.list"]
files += sorted((root / "sources.list.d").glob("*.list"))
files += sorted((root / "sources.list.d").glob("*.sources"))
files += [root / "apt-mirrors.txt"]
files += sorted((root / "mirrors").glob("ubuntu*.list"))
files += sorted((root / "mirrors").glob("ubuntu*.mirrors"))

changed = False
for source in files:
    if not source.is_file():
        continue
    original = source.read_text()
    if source.suffix == ".sources":
        lines = original.splitlines(keepends=True)
        in_uris = False
        for index, line in enumerate(lines):
            if not line.strip():
                in_uris = False
            elif not line[0].isspace():
                in_uris = bool(re.match(r"^URIs\s*:", line, re.IGNORECASE))
            if in_uris:
                lines[index] = replace(line)
        updated = "".join(lines)
    elif source.name == "apt-mirrors.txt" or source.parent == root / "mirrors":
        updated = replace(original)
    else:
        updated = "".join(
            replace(line) if re.match(r"^\s*deb(?:-src)?\s", line) else line
            for line in original.splitlines(keepends=True)
        )
    if updated != original:
        source.write_text(updated)
        changed = True

sys.exit(0 if changed else 1)
PY
    then
        continue
    fi
    echo "APT acquisition failed or timed out; retrying with $mirror" >&2
    if attempt; then
        exit 0
    fi
done

try_fresh_source || true

echo "APT acquisition failed on the available mirrors" >&2
exit 1
