#!/bin/bash
# Imprime, na ordem do git log, os commits desde a última tag da SDK
# que alteram ao menos um arquivo publicável dentro de <dir>/.

set -euo pipefail

project_dir="${1:-}"
tag_prefix="${2:-}"

if [ -z "$project_dir" ] || [ -z "$tag_prefix" ]; then
  exit 0
fi

last_tag="$(git tag --merged HEAD --list "${tag_prefix}v*" --sort=-v:refname | head -n 1 || true)"
if [ -z "$last_tag" ]; then
  exit 0
fi

is_releasable() {
  case "$1" in
    flutter/README.md | react-native/README.md) return 0 ;;
    "$project_dir"/*.md) return 1 ;;
    "$project_dir"/docs/* | \
      android/example-app/* | ios/SampleApplication/* | flutter/sample_application/* | react-native/example/* | \
      android/dito-sdk/src/test/* | android/dito-sdk/src/androidTest/* | ios/DitoSDKTests/* | \
      flutter/test/* | flutter/android/src/test/* | react-native/__tests__/* | \
      react-native/package-lock.json)
      # O package-lock.json do RN só fixa as dependências de dev do CI: o npm pack não o publica.
      return 1
      ;;
  esac
  return 0
}

commits="$(git log "${last_tag}..HEAD" --format='%H' -- "$project_dir")"
[ -n "$commits" ] || exit 0

while read -r commit; do
  # Em merge, só conta o que difere de todos os pais.
  files="$(git -c core.quotePath=false diff-tree -r --no-commit-id --name-only --root --cc "$commit" -- "$project_dir")"
  while IFS= read -r file; do
    [ -n "$file" ] || continue
    if is_releasable "$file"; then
      echo "$commit"
      break
    fi
  done <<<"$files"
done <<<"$commits"
