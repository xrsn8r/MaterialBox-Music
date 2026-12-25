#!/usr/bin/env bash
# Puts mpv for Windows where the desktop build picks it up. Runs in Git Bash, and needs gh and 7z.
set -euo pipefail
cd "$(dirname "$0")/.."
# shinchiro's builds, the usual mpv for Windows. The newest one that's at least two weeks old,
# so a broken daily build has had time to be noticed.
REPO=shinchiro/mpv-winbuild-cmake
CUTOFF=$(date -u -d '14 days ago' +%Y-%m-%dT%H:%M:%SZ)
TAG=$(gh release list --repo $REPO --limit 60 --json tagName,publishedAt --jq "[.[] | select(.publishedAt <= \"$CUTOFF\")][0].tagName")
if [ -z "$TAG" ] || [ "$TAG" = null ]; then echo "::error::No mpv build older than $CUTOFF"; exit 1; fi
ASSET=$(gh release view "$TAG" --repo $REPO --json assets --jq '.assets[].name' | grep -E '^mpv-x86_64-[0-9]{8}-git-[0-9a-f]+\.7z$' | head -1 || true)
if [ -z "$ASSET" ]; then echo "::error::No plain x86_64 mpv build in $TAG"; exit 1; fi
echo "Using $ASSET from $TAG"
gh release download "$TAG" --repo $REPO --pattern "$ASSET" --dir "$RUNNER_TEMP" --clobber
TO=desktop/app-resources/windows/mpv
mkdir -p "$TO"
7z x -y "$RUNNER_TEMP/$ASSET" -o"$TO" > /dev/null
test -f "$TO/mpv.exe"
