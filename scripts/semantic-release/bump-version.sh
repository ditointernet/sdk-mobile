#!/bin/bash

set -euo pipefail

project="${1:-}"
version="${2:-}"

if [ -z "$project" ] || [ -z "$version" ]; then
  exit 1
fi

case "$project" in
  ios)
    # Both podspecs must move together: DitoSDK depends on
    # DitoSDKNotificationService at an exact version, so a bump that touches only
    # one of them produces a dependency that was never published.
    for spec in DitoSDK.podspec DitoSDKNotificationService.podspec; do
      sed -i.bak -E "s/(s\\.version[[:space:]]*=[[:space:]]*')[^']+(')/\\1${version}\\2/" "$spec"
      sed -i.bak -E "s/(:tag[[:space:]]*=>[[:space:]]*')[^']+(' \\+ s\\.version\\.to_s)/\\1ios-v\\2/" "$spec"
      rm -f "$spec.bak"
    done
    # `sdk_version` dos eventos sai desta constante: pelo SwiftPM o SDK não tem Info.plist próprio.
    sed -i.bak -E "s/^(let ditoSDKVersion = \")[^\"]+(\")/\1${version}\2/" ios/DitoSDK/Sources/DitoSDKVersion.swift
    rm -f ios/DitoSDK/Sources/DitoSDKVersion.swift.bak
    # O piso do DitoSDK nos plugins NÃO acompanha este bump. O Flutter pelo CocoaPods
    # (flutter/ios/dito_sdk.podspec, `~> X.Y`) resolve pelo trunk, que ficou somente leitura
    # em 2026-12-02 com a 3.7.0: subir o piso deixaria o `pod install` sem resolver. Pelo
    # SwiftPM (flutter/ios/dito_sdk/Package.swift, `from:`, e react-native/DitoSdkModule.podspec,
    # `minimumVersion`) a regra já aceita as versões novas da mesma major, e o piso é subido à
    # mão quando o plugin passar a depender de algo novo. Mexer nesses arquivos também faria o
    # commit de release do iOS contar como mudança em flutter/ e react-native/ e disparar um
    # release dos plugins sem mudança nenhuma.
    ;;
  flutter)
    sed -i.bak -E "s/^version:[[:space:]]+.*/version: ${version}/" flutter/pubspec.yaml
    rm -f flutter/pubspec.yaml.bak
    # The plugin's iOS podspec carries the same version as the package.
    sed -i.bak -E "s/(s\\.version[[:space:]]*=[[:space:]]*')[^']+(')/\\1${version}\\2/" flutter/ios/dito_sdk.podspec
    rm -f flutter/ios/dito_sdk.podspec.bak
    ;;
  react-native)
    node -e "const fs=require('fs');const p='react-native/package.json';const j=JSON.parse(fs.readFileSync(p,'utf8'));j.version='${version}';fs.writeFileSync(p,JSON.stringify(j,null,2)+'\\n');"
    ;;
  android)
    # A versão real vem de VERSION_NAME na publicação, mas o default no build script é o
    # que vale para quem compila do repositório — e é o número que os plugins Flutter e React Native fixam.
    # Ficar de fora deste bump é o que deixou o plugin pedindo `ditosdk:4.1.0`, versão que
    # não existia nem no Maven Central nem no repositório: nenhum `flutter build apk` do
    # sample resolvia.
    sed -i.bak -E "s/(^version = System\\.getenv\\(\"VERSION_NAME\"\\) \\?: \")[^\"]+(\")/\\1${version}\\2/" \
      android/dito-sdk/build.gradle.kts
    rm -f android/dito-sdk/build.gradle.kts.bak
    for gradle in flutter/android/build.gradle react-native/android/build.gradle; do
      sed -i.bak -E "s/(DITO_ANDROID_SDK_VERSION\"\\) \\?: \")[^\"]+(\")/\\1${version}\\2/" "$gradle"
      rm -f "$gradle.bak"
    done
    ;;
  *)
    exit 1
    ;;
esac

