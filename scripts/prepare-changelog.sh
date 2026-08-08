#!/usr/bin/env bash
#
# Ensures CHANGELOG.md has a non-empty `## [Unreleased]` section before `patchChangelog` runs.
#
# `patchChangelog` moves whatever is under `[Unreleased]` into the new version's section. It was being
# filled in by hand for every release; if it is empty, this fills it from the commit subjects since the
# previous release so a release is never published with no notes.
#
# Hand-written entries always win: if the section already has content, nothing here touches it.
set -euo pipefail

cd "$(dirname "$0")/.."

CHANGELOG="CHANGELOG.md"
MARKER="## [Unreleased]"

# Same base resolution as next-version.sh: previous tag, then previous automated bump, then all history.
base=""
if base_tag=$(git describe --tags --abbrev=0 2>/dev/null); then
  base="$base_tag"
elif base_commit=$(git rev-list -1 --grep='^chore(release):' HEAD 2>/dev/null) && [[ -n "$base_commit" ]]; then
  base="$base_commit"
fi

section_has_content() {
  # Content between the Unreleased marker and the next `## [` heading.
  awk -v marker="$MARKER" '
    $0 == marker { inside = 1; next }
    inside && /^## \[/ { inside = 0 }
    inside && /[^[:space:]]/ { found = 1 }
    END { exit(found ? 0 : 1) }
  ' "$CHANGELOG"
}

if grep -qF "$MARKER" "$CHANGELOG" && section_has_content; then
  echo "CHANGELOG.md already has Unreleased notes; leaving them alone."
  exit 0
fi

if [[ -n "$base" ]]; then
  subjects=$(git log --no-merges --format='%s' "${base}..HEAD")
else
  subjects=$(git log --no-merges --format='%s' -n 20)
fi

# Drop our own release commits and any bot noise.
subjects=$(grep -vE '^(chore\(release\):|Merge |풀 리퀘스트 병합)' <<<"$subjects" || true)

if [[ -z "${subjects//[[:space:]]/}" ]]; then
  subjects="Maintenance release."
fi

entries=$(sed 's/^/- /' <<<"$subjects")

tmp=$(mktemp)
if grep -qF "$MARKER" "$CHANGELOG"; then
  # Insert the generated bullets directly after the existing (empty) marker.
  awk -v marker="$MARKER" -v entries="$entries" '
    { print }
    $0 == marker && !done { print ""; print "### Changed"; print entries; done = 1 }
  ' "$CHANGELOG" >"$tmp"
else
  # No marker at all: add one after the document title.
  awk -v marker="$MARKER" -v entries="$entries" '
    { print }
    /^# / && !done { print ""; print marker; print ""; print "### Changed"; print entries; done = 1 }
  ' "$CHANGELOG" >"$tmp"
fi

mv "$tmp" "$CHANGELOG"
echo "Filled CHANGELOG.md Unreleased section from commits since ${base:-the start of history}."
