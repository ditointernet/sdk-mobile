#
# To learn more about a Podspec see http://guides.cocoapods.org/syntax/podspec.html.
# Run `pod lib lint dito_sdk.podspec` to validate before publishing.
#
# SDK iOS local: configurar no Podfile do app (CocoaPods não permite :path no podspec).
# Ver flutter/sample_application/ios/Podfile.
#
Pod::Spec.new do |s|
  s.name             = 'dito_sdk'
  s.version          = '3.5.0'
  s.summary          = 'Dito iOS SDK Plugin for Flutter'
  s.description      = <<-DESC
Dito iOS SDK Plugin for Flutter
                       DESC
  s.homepage         = 'https://github.com/ditointernet/sdk-mobile'
  s.license          = { :file => '../LICENSE' }
  s.author           = { 'Dito Internet' => 'igor.duarte@dito.com.br' }
  s.source           = { :path => '.' }
  # Fontes e manifest de privacidade ficam na pasta que o SwiftPM exige
  # (dito_sdk/Sources/dito_sdk), compartilhada com dito_sdk/Package.swift.
  s.source_files = 'dito_sdk/Sources/dito_sdk/**/*.swift'
  s.resource_bundles = {'dito_sdk_privacy' => ['dito_sdk/Sources/dito_sdk/PrivacyInfo.xcprivacy']}
  s.dependency 'Flutter'
  # O DitoSDK vem do trunk do CocoaPods, que ficou somente leitura em 2026-12-02 com a 3.7.0
  # como última versão. Por isso a restrição fica parada em `~> 3.7` e `bump-version.sh` não
  # mexe mais nela: um piso maior pediria uma versão que só existe no SwiftPM, e o
  # `pod install` do app integrador não resolveria. Quem precisa do DitoSDK 3.8+ (token e
  # eventos sem login) usa o plugin pelo SwiftPM, via dito_sdk/Package.swift.
  # scripts/check-version-pins.sh confere em CI que a versão do repositório satisfaz esta
  # restrição.
  #
  # A NSE do app integrador linka o pod separado `DitoSDKNotificationService`, no target da
  # extension. Ele não entra aqui: uma app extension não pode linkar o Flutter.
  s.dependency 'DitoSDK', '~> 3.7'
  s.dependency 'Firebase/Messaging'
  s.platform = :ios, '16.0'

  # Flutter.framework does not contain a i386 slice.
  s.pod_target_xcconfig = { 'DEFINES_MODULE' => 'YES', 'EXCLUDED_ARCHS[sdk=iphonesimulator*]' => 'i386' }
  s.swift_version = '5.0'

end
