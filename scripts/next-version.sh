#!/usr/bin/env bash
#
# Prints the next plugin version, derived from the commits since the previous release.
#
# Replaces bumping `pluginVersion` in gradle.properties by hand every time -- which also meant keeping the
# version in sync with a duplicate that used to live in plugin.xml, and hand-editing CHANGELOG.md.
#
# Bump level, most significant match wins:
#   major   commit contains [major] or BREAKING CHANGE, or a conventional-commit `!:` marker
#   minor   commit contains [minor] or starts with feat:
#   patch   anything else (the default, so an unmarked fix or chore is still released)
#
# Add [skip release] to a commit message to suppress the release entirely; that is handled by the workflow,
# not here.
#
# Usage: scripts/next-version.sh [--level-only]
set -euo pipefail

cd "$(dirname "$0")/.."

current=$(grep -E '^[[:space:]]*pluginVersion' gradle.properties | sed 's/^[^=]*=//' | tr -d '[:space:]')
if [[ ! "$current" =~ ^[0-9]+\.[0-9]+\.[0-9]+ ]]; then
  echo "Could not read a semver pluginVersion from gradle.properties (found '$current')" >&2
  exit 1
fi

# Where to start looking. The repository had no tags when this was written, so each fallback matters:
#   1. the previous release tag
#   2. the previous automated bump commit
#   3. the whole history, which is safe because only explicit markers escalate past patch
base=""
if base_tag=$(git describe --tags --abbrev=0 2>/dev/null); then
  base="$base_tag"
elif base_commit=$(git rev-list -1 --grep='^chore(release):' HEAD 2>/dev/null) && [[ -n "$base_commit" ]]; then
  base="$base_commit"
fi

if [[ -n "$base" ]]; then
  log=$(git log --format=%B "${base}..HEAD")
else
  log=$(git log --format=%B)
fi

level=patch
if grep -qE '(\[major\]|BREAKING CHANGE|^[a-zA-Z]+(\([^)]*\))?!:)' <<<"$log"; then
  level=major
elif grep -qE '(\[minor\]|^feat(\([^)]*\))?:)' <<<"$log"; then
  level=minor
fi

if [[ "${1:-}" == "--level-only" ]]; then
  echo "$level"
  exit 0
fi

# Drop any pre-release suffix before arithmetic: 2.0.0-beta.1 bumps from 2.0.0.
core="${current%%-*}"
IFS='.' read -r major minor patch <<<"$core"

case "$level" in
  major)
    major=$((major + 1))
    minor=0
    patch=0
    ;;
  minor)
    minor=$((minor + 1))
    patch=0
    ;;
  patch)
    patch=$((patch + 1))
    ;;
esac

echo "${major}.${minor}.${patch}"
