#!/bin/bash
#
# Cria um app React Native limpo, instala o pacote como sai do `npm pack` e compila o iOS para
# o simulador, no modo padrão do template (sem `use_frameworks!`).
# Uso: scripts/react-native-ios-smoke.sh <diretório de trabalho vazio>
# RN_VERSION troca a versão do React Native do app (padrão: 0.76.9, o mínimo do peerDependencies);
# CLI_VERSION, a do @react-native-community/cli que cria o app (a mesma do smoke do Android).

set -euo pipefail

repo="$(cd "$(dirname "$0")/.." && pwd)"
rn_version="${RN_VERSION:-0.76.9}"
cli_version="${CLI_VERSION:-15.1.3}"
mkdir -p "$1"
work="$(cd "$1" && pwd)"
cd "$work"

tarball="$(cd "$repo/react-native" && npm pack --pack-destination "$work" --silent | tail -n 1)"

npx --yes @react-native-community/cli@"$cli_version" init DitoSmoke \
  --version "$rn_version" --skip-git-init --install-pods false --pm npm
cd DitoSmoke

npm install "$work/$tarball"

# O autolinking só acha o podspec na raiz do pacote. Se ele não achar, o `pod install` passa
# sem o plugin e o build compila um app sem a Dito, verde.
npx react-native config | node -e '
  const cfg = JSON.parse(require("fs").readFileSync(0, "utf8"));
  const ios = cfg.dependencies["@ditointernet/dito-sdk"]?.platforms?.ios;
  if (!ios || !ios.podspecPath) { console.error("❌ autolinking não achou o podspec iOS do plugin"); process.exit(1); }
  console.log("✅ autolinking iOS:", ios.podspecPath);
'

# O plugin pede iOS 16 (o DitoSDK também); o template vem com o mínimo do React Native.
sed -i.bak -E "s/^platform :ios, .*/platform :ios, '16.0'/" ios/Podfile
rm -f ios/Podfile.bak
grep -q "^platform :ios, '16.0'" ios/Podfile

# O fmt 11.0 que vem com o React Native 0.76 não compila em C++20 no Xcode 16.3+ (consteval).
# É um problema do React Native, que o app já tem sem a Dito; o contorno conhecido é compilar
# só esse pod em C++17.
# Vai depois do `react_native_post_install`, que põe C++20 em todos os pods.
ruby -e '
  p = "ios/Podfile"; s = File.read(p)
  fix = "    installer.pods_project.targets.select { |t| t.name == %q(fmt) }.each { |t| t.build_configurations.each { |c| c.build_settings[%q(CLANG_CXX_LANGUAGE_STANDARD)] = %q(c++17) } }\n"
  s.sub!(/^(\s*react_native_post_install\(.*?^\s*\)\n)/m) { $1 + fix } or abort "react_native_post_install não encontrado no Podfile"
  File.write(p, s)
'

cat > App.tsx <<'APP'
import React, { useEffect } from 'react';
import { Text } from 'react-native';
import DitoSdk from '@ditointernet/dito-sdk';

export default function App() {
  useEffect(() => {
    (async () => {
      await DitoSdk.initialize({ apiKey: 'key', apiSecret: 'secret' });
      await DitoSdk.track({ action: 'smoke', data: { ok: true } });
      await DitoSdk.registerDeviceToken('token');
    })().catch(() => {});
  }, []);
  return <Text>Dito smoke</Text>;
}
APP

npx tsc --noEmit

(cd ios && pod install)

grep -q 'DitoSdkModule' ios/Podfile.lock || { echo "❌ DitoSdkModule fora do Podfile.lock" >&2; exit 1; }
if grep -q "^  - DitoSDK " ios/Podfile.lock; then
  echo "❌ o DitoSDK veio do trunk do CocoaPods, não do SwiftPM" >&2
  exit 1
fi

xcodebuild -workspace ios/DitoSmoke.xcworkspace -scheme DitoSmoke -sdk iphonesimulator -showBuildSettings 2>/dev/null \
  | grep -E '^ *(TOOLCHAINS|TOOLCHAIN_DIR|DT_TOOLCHAIN_DIR) =' || true

# RCT_NO_LAUNCH_PACKAGER: a fase "Start Packager" abriria o Metro num Terminal.
RCT_NO_LAUNCH_PACKAGER=1 xcodebuild \
  -workspace ios/DitoSmoke.xcworkspace -scheme DitoSmoke -configuration Debug \
  -sdk iphonesimulator -destination 'generic/platform=iOS Simulator' ARCHS=arm64 \
  -derivedDataPath "$work/DerivedData" \
  -clonedSourcePackagesDirPath "$work/SourcePackages" \
  build | tee "$work/xcodebuild.log" | grep -E "error:|warning: .*DitoSdkModule|BUILD (SUCCEEDED|FAILED)" || true
if ! grep -q "BUILD SUCCEEDED" "$work/xcodebuild.log"; then
  # O erro do linker vem em várias linhas sem `error:` (Undefined symbols, referenced from...).
  grep -E -B2 -A12 "Undefined symbols|ld: |duplicate symbol" "$work/xcodebuild.log" | head -n 80 >&2 || true
  echo "❌ build iOS falhou; log em $work/xcodebuild.log" >&2
  exit 1
fi

# O DitoSDK resolvido pelo SwiftPM e o modelo do Core Data dentro do app: sem ele a fila
# offline não abre em runtime, mesmo com o build verde.
resolved=ios/DitoSmoke.xcworkspace/xcshareddata/swiftpm/Package.resolved
sdk_version="$(grep -A6 '"identity" : "sdk-mobile"' "$resolved" | sed -nE 's/.*"version" : "([^"]+)".*/\1/p')"
[ -n "$sdk_version" ] || { echo "❌ sdk-mobile fora do $resolved" >&2; exit 1; }
echo "✅ DitoSDK $sdk_version pelo SwiftPM"
app="$(find "$work/DerivedData/Build/Products" -maxdepth 2 -name 'DitoSmoke.app' | head -n 1)"
find "$app" -name 'DitoDataModel.momd' | grep -q . \
  || { echo "❌ DitoDataModel.momd fora do app ($app)" >&2; exit 1; }
echo "✅ DitoDataModel.momd dentro do app"
