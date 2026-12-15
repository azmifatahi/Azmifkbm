#!/usr/bin/env bash
# Release helper — one command to ship an update that installed apps
# auto-download (GitHub Actions builds, signs and publishes the APK).
#
# Usage:  ./release.sh 1.4.0
set -euo pipefail
cd "$(dirname "$0")"

VERSION="${1:?usage: ./release.sh X.Y.Z}"
if ! [[ "$VERSION" =~ ^[0-9]+\.[0-9]+\.[0-9]+$ ]]; then
  echo "version must look like X.Y.Z (got: $VERSION)" >&2
  exit 1
fi
if ! git diff --quiet || ! git diff --cached --quiet; then
  echo "working tree is not clean — commit your changes first" >&2
  exit 1
fi

IFS='.' read -r MAJ MIN PAT <<< "$VERSION"
CODE=$(( MAJ * 10000 + MIN * 100 + PAT ))
sed -i "s/^VERSION_NAME=.*/VERSION_NAME=$VERSION/; s/^VERSION_CODE=.*/VERSION_CODE=$CODE/" gradle.properties
git add gradle.properties
git commit -m "release: v$VERSION"
git tag "v$VERSION"
BRANCH=$(git branch --show-current)
git push origin "$BRANCH" "v$VERSION"

echo "Pushed v$VERSION (branch + tag)."
echo "→ GitHub Actions now builds the signed APK and publishes the release;"
echo "  every installed app will auto-update to it."
