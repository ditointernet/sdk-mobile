#!/bin/bash
#
# Compila o plugin Flutter dentro de um app recém-criado, do jeito que um cliente o usa.
#
#   scripts/flutter-ci-app.sh android
#   scripts/flutter-ci-app.sh ios
#
# Por que um app descartável e não o flutter/sample_application: o sample exige
# DITO_API_KEY/DITO_API_SECRET no Gradle, depende de um google-services.json que não está
# no repositório e fixa a versão do AGP. Já o `flutter create` usa o template da versão do
# Flutter que está rodando, então o Flutter 3.38 gera um app com AGP 8 e o 3.50, com AGP 9.
# São esses templates que os apps dos clientes herdam.
#
# Variáveis opcionais:
#   CI_APP_DIR   onde criar o app (padrão: diretório temporário). Precisa não existir.
#   DITO_CI_SPM  "true" quando o job ligou o SPM (padrão: false, ou seja, CocoaPods).
#   DITO_CI_BUILT_IN_KOTLIN  "true" ou "false": grava android.builtInKotlin no
#                gradle.properties do app (AGP 9). Vazio (padrão), vale o do template.
#
# O SPM do iOS não é ligado aqui: ele vem de `flutter config --enable-swift-package-manager`,
# que o job roda antes deste script. DITO_CI_SPM só diz ao script qual dos dois esperar.

set -euo pipefail

platform="${1:-}"
case "$platform" in
  android|ios) ;;
  *)
    echo "uso: $0 <android|ios>" >&2
    exit 2
    ;;
esac

repo_root="$(cd "$(dirname "$0")/.." && pwd)"
plugin_dir="$repo_root/flutter"
app_dir="${CI_APP_DIR:-$(mktemp -d)/dito_ci_app}"
use_spm="${DITO_CI_SPM:-false}"
built_in_kotlin="${DITO_CI_BUILT_IN_KOTLIN:-}"

case "$built_in_kotlin" in
  ''|true|false) ;;
  *) echo "DITO_CI_BUILT_IN_KOTLIN deve ser true, false ou vazio (veio: $built_in_kotlin)" >&2; exit 2 ;;
esac

fail() {
  echo "❌ $1" >&2
  exit 1
}

# Num diretório que já existe, o `flutter create` só atualiza o projeto antigo, e o build
# testaria o template de outra versão do Flutter.
[ ! -e "$app_dir" ] || fail "$app_dir já existe: use um diretório novo."

# Pisos que o plugin declara. Um app novo nasce com valores menores, e o build falharia por
# isso e não por um defeito do plugin.
#   Android: minSdk 26, em flutter/android/build.gradle
#   iOS: 16.0, em flutter/ios/dito_sdk.podspec
android_min_sdk=26
ios_min_version=16.0

flutter --version

echo "▶ Criando app em $app_dir"
flutter create --platforms "$platform" --org br.com.dito.ci --project-name dito_ci_app "$app_dir"
cd "$app_dir"

echo "▶ Adicionando dito_sdk por path ($plugin_dir)"
flutter pub add dito_sdk --path "$plugin_dir"

if [ "$platform" = android ]; then
  gradle_file=android/app/build.gradle.kts
  [ -f "$gradle_file" ] || fail "$gradle_file não existe: o template do Flutter mudou."
  sed -i.bak -E "s/minSdk = flutter\.minSdkVersion/minSdk = $android_min_sdk/" "$gradle_file"
  rm -f "$gradle_file.bak"
  grep -q "minSdk = $android_min_sdk" "$gradle_file" \
    || fail "não consegui fixar minSdk = $android_min_sdk em $gradle_file: o template do Flutter mudou."

  # No AGP 9, `android.builtInKotlin` decide se o Kotlin vem do próprio AGP (true) ou do
  # plugin kotlin-android (false). O template do Flutter 3.50 já grava `false`; para testar
  # o `true`, a linha é trocada, ou acrescentada quando o template não a tem.
  if [ -n "$built_in_kotlin" ]; then
    props=android/gradle.properties
    [ -f "$props" ] || fail "$props não existe: o template do Flutter mudou."
    if grep -q "^android\.builtInKotlin=" "$props"; then
      sed -i.bak -E "s/^android\.builtInKotlin=.*/android.builtInKotlin=$built_in_kotlin/" "$props"
      rm -f "$props.bak"
    else
      echo "android.builtInKotlin=$built_in_kotlin" >> "$props"
    fi
    [ "$(grep -c "^android\.builtInKotlin=$built_in_kotlin\$" "$props")" = 1 ] \
      || fail "não consegui fixar android.builtInKotlin=$built_in_kotlin em $props."
    echo "▶ android.builtInKotlin=$built_in_kotlin"
  fi

  echo "▶ flutter build apk"
  flutter build apk
else
  pbxproj=ios/Runner.xcodeproj/project.pbxproj
  sed -i.bak -E "s/IPHONEOS_DEPLOYMENT_TARGET = [0-9.]+;/IPHONEOS_DEPLOYMENT_TARGET = $ios_min_version;/" "$pbxproj"
  rm -f "$pbxproj.bak"
  grep -q "IPHONEOS_DEPLOYMENT_TARGET = $ios_min_version;" "$pbxproj" \
    || fail "não consegui fixar IPHONEOS_DEPLOYMENT_TARGET = $ios_min_version em $pbxproj."

  # Com CocoaPods, o Podfile aparece no `pub add`, com a linha de plataforma comentada. Se
  # ele faltar, o `flutter build` o criaria com o iOS 13 e o `pod install` falharia pelo piso
  # do plugin, com um erro que esconde a causa; por isso falhar aqui. Com SPM ligado e
  # nenhum outro plugin em CocoaPods, ele pode nem existir, e aí não há o que ajustar.
  if [ "$use_spm" != true ] && [ ! -f ios/Podfile ]; then
    fail "ios/Podfile não foi gerado no modo CocoaPods: o template do Flutter mudou."
  fi
  if [ -f ios/Podfile ]; then
    sed -i.bak -E "s/^#? *platform :ios, '[0-9.]+'/platform :ios, '$ios_min_version'/" ios/Podfile
    rm -f ios/Podfile.bak
    grep -q "^platform :ios, '$ios_min_version'" ios/Podfile \
      || fail "não consegui fixar platform :ios, '$ios_min_version' no Podfile."
  fi

  echo "▶ flutter build ios --simulator"
  flutter build ios --simulator --no-codesign

  if [ "$use_spm" = true ]; then
    # Com SPM, o plugin tem de entrar pelo Package.swift. Se o Flutter cair no podspec (um
    # Package.swift inválido, por exemplo), o build passa do mesmo jeito, mas o app volta a
    # ter o Firebase do CocoaPods e o DitoSDK parado na 3.7.0 — por isso conferir aqui.
    if [ -f ios/Podfile.lock ] && grep -qE "^  - (Firebase|DitoSDK|dito_sdk)" ios/Podfile.lock; then
      fail "com SPM ligado, o Podfile.lock tem pods do Firebase ou do DitoSDK: o plugin entrou pelo CocoaPods."
    fi

    # O Xcode grava um Package.resolved no workspace e outro no projeto; o do workspace é o
    # que o `flutter build` usa (é o que o app versiona).
    resolved=ios/Runner.xcworkspace/xcshareddata/swiftpm/Package.resolved
    [ -f "$resolved" ] || fail "com SPM ligado, não achei $resolved."
    sdk_version="$(python3 -c '
import json, sys
pins = json.load(open(sys.argv[1])).get("pins", [])
print(next((p["state"].get("version", "") for p in pins if p["identity"] == "sdk-mobile"), ""))
' "$resolved")"
    [ -n "$sdk_version" ] || fail "o $resolved não tem o sdk-mobile: o plugin não entrou pelo SPM."
    # O piso vem do `from:` do Package.swift do plugin, com o mesmo `sed` do check_spm_pin em
    # scripts/check-version-pins.sh: escrito aqui também, ele ficaria velho na próxima troca.
    manifest="$plugin_dir/ios/dito_sdk/Package.swift"
    floor="$(sed -nE 's#.*\.package\(url: "https://github.com/ditointernet/sdk-mobile", from: "([^"]+)"\).*#\1#p' "$manifest" | head -n 1)"
    [ -n "$floor" ] || fail "não achei a dependência sdk-mobile (from: \"X.Y.Z\") em $manifest"
    [ "$(printf '%s\n' "$floor" "$sdk_version" | sort -V | head -n 1)" = "$floor" ] \
      || fail "o sdk-mobile resolveu na $sdk_version, abaixo do piso $floor do Package.swift."
    echo "✅ SPM: sem Firebase/DitoSDK no CocoaPods, sdk-mobile $sdk_version (piso $floor)"
  fi
fi

echo "✅ $platform compilou"
