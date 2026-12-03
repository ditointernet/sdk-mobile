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

lines="$(git log --no-walk=unsorted --format='%h %s' "${commits[@]}")"
if [ -z "$lines" ]; then
  exit 0
fi

breaking="$(printf "%s\n" "$lines" | grep -E '^[0-9a-f]+ [a-zA-Z]+(\([^)]+\))?!:' || true)"
features="$(printf "%s\n" "$lines" | grep -E '^[0-9a-f]+ feat(\([^)]+\))?: ' || true)"
fixes="$(printf "%s\n" "$lines" | grep -E '^[0-9a-f]+ fix(\([^)]+\))?: ' || true)"

others="$(printf "%s\n" "$lines" | grep -Ev '^[0-9a-f]+ (feat|fix)(\([^)]+\))?: ' | grep -Ev '^[0-9a-f]+ [a-zA-Z]+(\([^)]+\))?!:' || true)"

emit_section() {
  local title="$1"
  local content="$2"
  if [ -z "$content" ]; then
    return 0
  fi
  printf "### %s\n\n" "$title"
  printf "%s\n" "$content" | sed -E 's/^([0-9a-f]+) (.*)$/- \2 (\1)/'
  printf "\n"
}

emit_section "Quebras" "$breaking"
emit_section "Funcionalidades" "$features"
emit_section "Correções" "$fixes"
emit_section "Outros" "$others"

