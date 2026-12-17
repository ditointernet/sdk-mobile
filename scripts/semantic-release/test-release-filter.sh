#!/bin/bash
# Teste dos filtros de release: bash scripts/semantic-release/test-release-filter.sh

set -euo pipefail

src_dir="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT

cd "$work"
git init -q -b main
git config user.name t
git config user.email t@t
git config commit.gpgsign false
mkdir -p scripts/semantic-release
cp "$src_dir"/*.sh scripts/semantic-release/

sdks="android ios flutter react-native"
scenario=0
failures=0

new_scenario() {
  scenario=$((scenario + 1))
  for sdk in $sdks; do
    git tag "${sdk}-v1.0.${scenario}"
  done
}

commit() {
  local msg="$1"
  shift
  local f
  for f in "$@"; do
    mkdir -p "$(dirname "$f")"
    echo "$RANDOM $scenario $msg" >>"$f"
  done
  git add -A
  git commit -q -m "$msg"
}

check() {
  local desc="$1" expected="$2" actual="$3"
  if [ "$expected" = "$actual" ]; then
    echo "ok   - $desc"
  else
    echo "FAIL - $desc"
    echo "       esperado: '$expected'"
    echo "       obtido:   '$actual'"
    failures=$((failures + 1))
  fi
}

analyze() { bash scripts/semantic-release/analyze.sh "$1" "$1-"; }
notes() { bash scripts/semantic-release/notes.sh "$1" "$1-"; }

commit "chore: base" android/a.kt ios/a.swift flutter/lib/a.dart react-native/src/a.ts
new_scenario

# 1. README do ios não gera versão
commit "docs(ios): readme" ios/README.md
check "ios: só README não gera versão" "" "$(analyze ios)"
check "ios: só README não gera notas" "" "$(notes ios)"

# 2. app de exemplo, testes, docs e .md profundos não geram versão
new_scenario
commit "chore(android): exemplo" android/example-app/Main.kt
commit "test(android): unit" android/dito-sdk/src/test/A.kt
commit "test(android): instrumented" android/dito-sdk/src/androidTest/A.kt
commit "docs(android): guia" android/docs/guia.txt android/MIGRATION.md
commit "chore(ios): exemplo" ios/SampleApplication/App.swift
commit "test(ios): unit" ios/DitoSDKTests/A.swift
commit "docs(ios): profundo" ios/DitoSDK/Sources/NOTES.md
commit "chore(flutter): exemplo" flutter/sample_application/lib/main.dart
commit "test(flutter): dart" flutter/test/a_test.dart
commit "test(flutter): android" flutter/android/src/test/A.kt
commit "chore(react-native): exemplo" react-native/example/App.tsx
commit "test(react-native): jest" react-native/__tests__/a.test.ts
commit "ci(react-native): lockfile" react-native/package-lock.json
commit "fix: só fora das SDKs" scripts/outro.sh README.md
for sdk in $sdks; do
  check "$sdk: exemplo/testes/docs não geram versão" "" "$(analyze "$sdk")"
done

# 3. tipo do commit continua decidindo o nível
new_scenario
commit "feat(android): nova api" android/dito-sdk/src/main/A.kt android/README.md
check "android: feat com código + README = minor" "minor" "$(analyze android)"
commit "fix(ios): bug" ios/DitoSDK/A.swift
check "ios: fix só código = patch" "patch" "$(analyze ios)"
commit "feat(flutter)!: quebra" flutter/lib/b.dart
check "flutter: feat! = major" "major" "$(analyze flutter)"

# 4. release de outra SDK que mexe no build.gradle do wrapper
new_scenario
commit "chore(release): android 9.9.9" flutter/android/build.gradle react-native/android/build.gradle android/CHANGELOG.md
check "flutter: build.gradle do wrapper = patch" "patch" "$(analyze flutter)"
check "react-native: build.gradle do wrapper = patch" "patch" "$(analyze react-native)"
check "android: só CHANGELOG não gera versão" "" "$(analyze android)"

# 5. README publicado no pub.dev/npm gera versão
new_scenario
commit "docs(flutter): readme" flutter/README.md
commit "docs(react-native): readme" react-native/README.md
check "flutter: README gera patch" "patch" "$(analyze flutter)"
check "react-native: README gera patch" "patch" "$(analyze react-native)"

# 6. feat só de docs não conta; notas listam só o que gerou versão
new_scenario
commit "feat(ios): documenta api" ios/API_REFERENCE.md
commit "fix(ios): corrige crash" ios/DitoSDK/B.swift
fix_hash="$(git rev-parse --short HEAD)"
check "ios: feat só docs + fix = patch" "patch" "$(analyze ios)"
expected_notes="$(printf '### Correções\n\n- fix(ios): corrige crash (%s)' "$fix_hash")"
check "ios: notas só com o fix" "$expected_notes" "$(notes ios)"

# 7. merge: só conta arquivo que difere de todos os pais
new_scenario
git checkout -q -b lateral
commit "fix(android): no ramo" android/dito-sdk/src/main/C.kt
git checkout -q main
commit "docs(android): readme na main" android/README.md
git merge -q --no-ff -m "chore: merge lateral" lateral
check "android: merge com código do ramo = patch" "patch" "$(analyze android)"
expected_notes="$(printf '### Correções\n\n- fix(android): no ramo (%s)' "$(git rev-parse --short lateral)")"
check "android: notas sem o commit de docs" "$expected_notes" "$(notes android)"

# 8. SDK sem tag: nada, exit 0
commit "feat(nova): codigo" nova/a.kt
check "nova: sem tag não gera versão" "0:" "$(analyze nova; echo "$?:")"
check "nova: sem tag não gera notas" "0:" "$(notes nova; echo "$?:")"

# 9. nomes com espaço
new_scenario
commit "test(ios): com espaço" "ios/DitoSDKTests/My Test.swift"
check "ios: teste com espaço no nome não gera versão" "" "$(analyze ios)"
commit "fix(ios): com espaço" "ios/DitoSDK/My File.swift"
check "ios: código com espaço no nome = patch" "patch" "$(analyze ios)"

# mescla $1 no branch atual resolvendo o conflito em $2
merge_resolving() {
  git merge -q "$1" >/dev/null 2>&1 || true
  git rev-parse -q --verify MERGE_HEAD >/dev/null || { echo "FAIL - merge sem conflito: $1 em $2"; exit 1; }
  echo "resolvido $3" >"$2"
  git add -A
  git commit -q -m "$3"
}

# 10. main mesclada num ramo com conflito só em .md, com o código já na tag
new_scenario
git checkout -q -b docs-ramo
commit "docs(android): migração no ramo" android/MIGRATION.md
git checkout -q main
commit "fix(android): código" android/dito-sdk/src/main/F.kt android/MIGRATION.md
new_scenario
git checkout -q docs-ramo
merge_resolving main android/MIGRATION.md "chore: merge main no ramo"
git checkout -q main
git merge -q --no-ff -m "chore: merge ramo de docs" docs-ramo
check "android: merge com conflito só em .md não gera versão" "" "$(analyze android)"
check "android: merge com conflito só em .md não gera notas" "" "$(notes android)"

# 11. conflito resolvido em código conta, mesmo com os dois lados já na tag
new_scenario
git checkout -q -b codigo-ramo
commit "chore(android): no ramo" android/dito-sdk/src/main/G.kt
git checkout -q main
commit "fix(android): na main" android/dito-sdk/src/main/G.kt
git checkout -q -b liberado
merge_resolving codigo-ramo android/dito-sdk/src/main/G.kt "chore: resolução já liberada"
new_scenario
git checkout -q main
merge_resolving codigo-ramo android/dito-sdk/src/main/G.kt "chore: resolve conflito em código"
resolve_hash="$(git rev-parse --short HEAD)"
git merge -q -s ours -m "chore: traz a tag" liberado
check "android: conflito resolvido em código = patch" "patch" "$(analyze android)"
check "android: notas com o merge que resolveu o conflito" "1" \
  "$(notes android | grep -cF -- "- chore: resolve conflito em código ($resolve_hash)")"

# 12. falha do git propaga (por último: corrompe o repo)
new_scenario
commit "feat(android): antes" android/dito-sdk/src/main/D.kt
commit "fix(android): depois" android/dito-sdk/src/main/E.kt
tree="$(git rev-parse "HEAD~1^{tree}")"
rm -f ".git/objects/${tree:0:2}/${tree:2}"
check "android: analyze sai ≠0 com repo corrompido" "1" "$(analyze android >/dev/null 2>&1 && echo 0 || echo 1)"
check "android: notes sai ≠0 com repo corrompido" "1" "$(notes android >/dev/null 2>&1 && echo 0 || echo 1)"

if [ "$failures" -gt 0 ]; then
  echo "$failures verificação(ões) falharam"
  exit 1
fi
echo "todas as verificações passaram"
