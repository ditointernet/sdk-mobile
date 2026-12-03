Pod::Spec.new do |s|
  s.name             = 'DitoSdkModule'
  s.version          = '1.0.0'
  s.summary          = 'Plugin React Native para integração com o CRM Dito'
  s.description      = 'Plugin React Native que fornece APIs unificadas para integração com o CRM Dito em iOS e Android'
  s.homepage         = 'https://github.com/ditointernet/sdk-mobile'
  s.license          = { :type => 'MIT', :file => '../LICENSE' }
  s.author           = { 'Dito Internet' => 'dev@dito.com.br' }
  s.source           = { :path => '.' }
  s.source_files = '*.{h,m,swift}'
  s.public_header_files = '*.h'
  s.dependency 'React-Core'
  # O DitoSDK vem do trunk do CocoaPods, que ficou somente leitura em 2026-12-02 com a 3.7.0
  # como última versão. Por isso a restrição fica parada em `~> 3.7` e `bump-version.sh` não
  # mexe mais nela: um piso maior pediria uma versão que só existe no SwiftPM, e o
  # `pod install` do app integrador não resolveria. scripts/check-version-pins.sh confere em
  # CI que a versão do repositório satisfaz esta restrição.
  s.dependency 'DitoSDK', '~> 3.7'
  s.platform = :ios, '16.0'
  s.swift_version = '6.1'
  s.pod_target_xcconfig = { 'DEFINES_MODULE' => 'YES', 'VALID_ARCHS[sdk=iphonesimulator*]' => 'x86_64' }
  s.static_framework = true
end
