#!/usr/bin/env bash
#
# Back up the current branch by creating a new branch at the same commit,
# named <current-branch>-YYMMDDHHMM (local time). The current branch stays
# checked out; uncommitted changes are not part of the backup. The new branch
# is then pushed to the remote the current branch pushes to (default: origin).
#
# Usage: run from anywhere inside a git working tree.
#   backup-this-branch-by-creating-a-branch-with-YYMMDDHHMM-suffix.sh [remote]

set -euo pipefail

if ! branch=$(git symbolic-ref --quiet --short HEAD); then
  echo "Error: not on a branch (detached HEAD or not a git repository)." >&2
  exit 1
fi

backup="${branch}-$(date +%y%m%d%H%M)"

if git show-ref --verify --quiet "refs/heads/${backup}"; then
  echo "Error: branch '${backup}' already exists." >&2
  exit 1
fi

# Same remote git itself would push the current branch to, unless given.
remote="${1:-$(git config --get "branch.${branch}.pushRemote" \
  || git config --get remote.pushDefault \
  || git config --get "branch.${branch}.remote" \
  || echo origin)}"

if ! git remote get-url -- "${remote}" >/dev/null 2>&1; then
  echo "Error: remote '${remote}' does not exist." >&2
  exit 1
fi

git branch -- "${backup}"
echo "Created backup branch '${backup}' at $(git rev-parse --short HEAD)"

if ! git push -- "${remote}" "refs/heads/${backup}:refs/heads/${backup}"; then
  echo "Error: push to '${remote}' failed; local branch '${backup}' was kept." >&2
  exit 1
fi
echo "Pushed '${backup}' to '${remote}'"

if [ -n "$(git status --porcelain)" ]; then
  echo "Note: uncommitted changes are not included in the backup." >&2
fi
