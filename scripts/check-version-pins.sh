#!/bin/bash
#
# O plugin Flutter pede uma versão do SDK nativo em cada plataforma. Se essa versão não
# existir, nada resolve no app integrador — e o erro aparece só na máquina de quem tenta
# instalar, não em CI, porque nada no repositório compara os dois números.
#
# Aconteceu nas duas plataformas ao mesmo tempo: `flutter/ios/dito_sdk.podspec` pedia
# `DitoSDK (~> 3.6.0)` com o repositório em 3.5.0, e `flutter/android/build.gradle` fixava
# `br.com.dito:ditosdk:4.1.0` com o repositório em 4.0.0 — nenhuma das duas versões existia
# em lugar nenhum. Este script existe para que isso falhe aqui, em segundos.
#
# O que ele **não** verifica: se a versão já foi publicada no trunk do CocoaPods ou no Maven
# Central. Isso depende de rede e do release, e é assunto do pipeline de publicação.

set -euo pipefail

cd "$(dirname "$0")/.."

read_field() {
  sed -nE "s/.*$2[[:space:]]*=[[:space:]]*'([^']+)'.*/\1/p" "$1" | head -n 1
}

ios_version="$(read_field DitoSDK.podspec 's\.version')"
nse_version="$(read_field DitoSDKNotificationService.podspec 's\.version')"

fail() {
  echo "❌ $1" >&2
  exit 1
}

[ -n "$ios_version" ] || fail "não achei s.version em DitoSDK.podspec"
[ -n "$nse_version" ] || fail "não achei s.version em DitoSDKNotificationService.podspec"

# DitoSDK depende de DitoSDKNotificationService numa versão exata; se os dois divergirem, o
# pod publicado aponta para uma versão que nunca existiu.
if [ "$ios_version" != "$nse_version" ]; then
  fail "DitoSDK está em $ios_version e DitoSDKNotificationService em $nse_version; os dois têm de andar juntos"
fi

# A constante enviada como `sdk_version` tem de ser a versão publicada. Se o bump deixar de
# atualizá-la, os eventos saem dizendo a versão anterior, e nada mais acusa.
sdk_constant="$(sed -nE 's/^let ditoSDKVersion = "([^"]+)".*/\1/p' ios/DitoSDK/Sources/DitoSDKVersion.swift | head -n 1)"
[ -n "$sdk_constant" ] || fail "não achei ditoSDKVersion em ios/DitoSDK/Sources/DitoSDKVersion.swift"
if [ "$sdk_constant" != "$ios_version" ]; then
  fail "ditoSDKVersion está em $sdk_constant e DitoSDK.podspec em $ios_version; os dois têm de andar juntos"
fi

# `~> X.Y` aceita >= X.Y e < X+1.0. `~> X.Y.Z` aceita >= X.Y.Z e < X.Y+1.0.
check_ios_pin() {
  local podspec="$1" plugin="$2" constraint satisfied c_major c_minor c_patch i_major i_minor i_patch
  constraint="$(sed -nE "s/.*s\.dependency 'DitoSDK', '~> ([^']+)'.*/\1/p" "$podspec" | head -n 1)"
  [ -n "$constraint" ] || fail "não achei a dependência DitoSDK em $podspec"

  IFS='.' read -r c_major c_minor c_patch <<< "$constraint"
  IFS='.' read -r i_major i_minor i_patch <<< "$ios_version"

  satisfied=true
  [ "$i_major" = "$c_major" ] || satisfied=false
  if [ -n "${c_patch:-}" ]; then
    [ "$i_minor" = "$c_minor" ] || satisfied=false
    [ "${i_patch:-0}" -ge "$c_patch" ] || satisfied=false
  else
    [ "${i_minor:-0}" -ge "${c_minor:-0}" ] || satisfied=false
  fi

  if [ "$satisfied" != true ]; then
    fail "$podspec pede DitoSDK '~> $constraint', que a versão $ios_version do repositório não satisfaz"
  fi

  echo "✅ DitoSDK $ios_version satisfaz o '~> $constraint' pedido pelo plugin $plugin"
}

check_ios_pin flutter/ios/dito_sdk.podspec Flutter

# SwiftPM: `from: "X.Y.Z"` aceita >= X.Y.Z e < X+1.0.0. O piso é subido à mão (não pelo
# bump-version.sh), então o que pode dar errado é ele pedir uma versão que o repositório ainda
# não tem — e o `flutter build` do app integrador não resolveria o pacote.
check_spm_pin() {
  local manifest="$1" plugin="$2" floor f_major f_minor f_patch i_major i_minor i_patch
  floor="$(sed -nE 's#.*\.package\(url: "https://github.com/ditointernet/sdk-mobile", from: "([^"]+)"\).*#\1#p' "$manifest" | head -n 1)"
  [ -n "$floor" ] || fail "não achei a dependência sdk-mobile (from: \"X.Y.Z\") em $manifest"

  IFS='.' read -r f_major f_minor f_patch <<< "$floor"
  IFS='.' read -r i_major i_minor i_patch <<< "$ios_version"

  if [ "$i_major" != "$f_major" ] \
    || [ "${i_minor:-0}" -lt "${f_minor:-0}" ] \
    || { [ "${i_minor:-0}" = "${f_minor:-0}" ] && [ "${i_patch:-0}" -lt "${f_patch:-0}" ]; }; then
    fail "$manifest pede sdk-mobile 'from: $floor', que a versão $ios_version do repositório não satisfaz"
  fi

  echo "✅ DitoSDK $ios_version satisfaz o 'from: $floor' pedido pelo plugin $plugin (SwiftPM)"
}

check_spm_pin flutter/ios/dito_sdk/Package.swift Flutter

# React Native: o podspec do plugin pede o DitoSDK ao SwiftPM com `spm_dependency`
# (`upToNextMajorVersion` a partir de `minimumVersion`), a mesma regra do `from:` acima.
check_spm_podspec_pin() {
  local podspec="$1" plugin="$2" floor f_major f_minor f_patch i_major i_minor i_patch
  grep -q "url: 'https://github.com/ditointernet/sdk-mobile.git'" "$podspec" \
    || fail "não achei o spm_dependency do sdk-mobile em $podspec"
  grep -q "kind: 'upToNextMajorVersion'" "$podspec" \
    || fail "$podspec deveria pedir o sdk-mobile com kind: 'upToNextMajorVersion'"
  floor="$(sed -nE "s/.*minimumVersion: '([^']+)'.*/\1/p" "$podspec" | head -n 1)"
  [ -n "$floor" ] || fail "não achei minimumVersion em $podspec"

  IFS='.' read -r f_major f_minor f_patch <<< "$floor"
  IFS='.' read -r i_major i_minor i_patch <<< "$ios_version"

  if [ "$i_major" != "$f_major" ] \
    || [ "${i_minor:-0}" -lt "${f_minor:-0}" ] \
    || { [ "${i_minor:-0}" = "${f_minor:-0}" ] && [ "${i_patch:-0}" -lt "${f_patch:-0}" ]; }; then
    fail "$podspec pede sdk-mobile a partir de $floor, que a versão $ios_version do repositório não satisfaz"
  fi

  # O caminho sem `spm_dependency` (React Native < 0.75) pede ao CocoaPods o mesmo piso.
  grep -q "s.dependency 'DitoSDK', '>= $floor', '< $((f_major + 1)).0'" "$podspec" \
    || fail "$podspec: o s.dependency 'DitoSDK' do React Native antigo deveria pedir '>= $floor', '< $((f_major + 1)).0'"

  echo "✅ DitoSDK $ios_version satisfaz o 'minimumVersion: $floor' pedido pelo plugin $plugin (SwiftPM)"
}

check_spm_podspec_pin react-native/DitoSdkModule.podspec "React Native"

# Android: o pin do Gradle é exato, então não há folga — os dois números têm de ser iguais.
android_version="$(sed -nE 's/^version[[:space:]]*=.*\??:?[[:space:]]*"([^"]+)".*/\1/p' android/dito-sdk/build.gradle.kts | head -n 1)"
[ -n "$android_version" ] || fail "não achei version em android/dito-sdk/build.gradle.kts"

check_android_pin() {
  local gradle="$1" plugin="$2" pin
  pin="$(sed -nE 's/.*DITO_ANDROID_SDK_VERSION.*\?:[[:space:]]*"([^"]+)".*/\1/p' "$gradle" | head -n 1)"
  [ -n "$pin" ] || fail "não achei o default de DITO_ANDROID_SDK_VERSION em $gradle"

  if [ "$android_version" != "$pin" ]; then
    fail "$gradle fixa br.com.dito:ditosdk:$pin, e o repositório está em $android_version"
  fi

  echo "✅ br.com.dito:ditosdk $pin fixado pelo plugin $plugin é a versão do repositório"
}

check_android_pin flutter/android/build.gradle Flutter
check_android_pin react-native/android/build.gradle "React Native"

# Todo arquivo que bump-version.sh escreve tem de estar no `assets` do config de release,
# e todo `assets` tem de existir em disco. `@semantic-release/git` ignora asset inexistente
# em silêncio: o bump é gravado na árvore e descartado, e a tag sai apontando para a versão
# anterior. Foi o que aconteceu com o iOS 3.6.0, que nunca chegou ao trunk do CocoaPods.
missing="$(node -e '
const fs = require("fs");
const missing = [];
for (const p of ["android", "ios", "flutter", "react-native"]) {
  const cfg = require(`./.github/semantic-release/${p}.release.config.cjs`);
  const plugin = (name) => cfg.plugins.find((x) => Array.isArray(x) && x[0] === name);
  const git = plugin("@semantic-release/git");
  // O CHANGELOG é criado por @semantic-release/changelog, que roda antes do git no mesmo
  // release — ele não existir agora é normal e não indica asset errado.
  const generated = plugin("@semantic-release/changelog")?.[1]?.changelogFile;
  for (const asset of git?.[1]?.assets || []) {
    if (asset !== generated && !fs.existsSync(asset)) missing.push(`${p}: ${asset}`);
  }
}
process.stdout.write(missing.join("\n"));
')"

if [ -n "$missing" ]; then
  fail "asset de release que não existe em disco (o bump seria descartado em silêncio):
$missing"
fi

echo "✅ todos os assets dos configs de release existem"
