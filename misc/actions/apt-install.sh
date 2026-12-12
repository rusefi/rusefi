#!/usr/bin/env bash

# Run as root: sudo bash misc/actions/apt-install.sh <package>...
#
# The one way CI installs apt packages. Packages that are already installed need
# no network at all. Anything missing is fetched by
# add-ubuntu-latest-apt-mirrors.sh, which verifies the package index, bounds the
# download time and falls back to alternate Ubuntu mirrors, and is then installed
# from the local archive cache.
set -euo pipefail

export DEBIAN_FRONTEND=noninteractive

if (($# == 0)); then
    echo "Usage: $0 <package>..." >&2
    exit 2
fi

missing=()
for package in "$@"; do
    # Capture before matching: see the pipefail note in add-ubuntu-latest-apt-mirrors.sh.
    status="$(dpkg-query -W -f='${db:Status-Status}\n' "$package" 2>/dev/null)" || true
    if ! grep -qx installed <<<"$status"; then
        missing+=("$package")
    fi
done

if ((${#missing[@]} == 0)); then
    echo "apt-install: already installed: $*"
    exit 0
fi

echo "apt-install: installing ${missing[*]}"
bash "$(dirname "${BASH_SOURCE[0]}")/add-ubuntu-latest-apt-mirrors.sh" "${missing[@]}"
apt-get --no-download install -y "${missing[@]}"
