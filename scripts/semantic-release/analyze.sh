#!/bin/bash

set -euo pipefail

project_dir="${1:-}"
tag_prefix="${2:-}"

if [ -z "$project_dir" ] || [ -z "$tag_prefix" ]; then
  exit 0
fi

releasable="$(bash "$(dirname "$0")/releasable-commits.sh" "$project_dir" "$tag_prefix")"
if [ -z "$releasable" ]; then
  exit 0
fi
commits=()
while IFS= read -r c; do commits+=("$c"); done <<<"$releasable"

subjects="$(git log --no-walk=unsorted --format='%s' "${commits[@]}")"
if [ -z "$subjects" ]; then
  exit 0
fi

bodies="$(git log --no-walk=unsorted --format='%B%n' "${commits[@]}")"

if printf "%s\n" "$subjects" | grep -Eq '^[a-zA-Z]+(\([^)]+\))?!:'; then
  echo major
  exit 0
fi

if printf "%s\n" "$bodies" | grep -Eq 'BREAKING CHANGE(S)?:'; then
  echo major
  exit 0
fi

if printf "%s\n" "$subjects" | grep -Eq '^feat(\([^)]+\))?: '; then
  echo minor
  exit 0
fi

echo patch

