require 'json'

package = JSON.parse(File.read(File.join(__dir__, 'package.json')))

# O podspec fica na raiz do pacote porque o autolinking do React Native só procura `*.podspec`
# ali: em `ios/`, o `pod install` do app não incluía o plugin.
Pod::Spec.new do |s|
  s.name             = 'DitoSdkModule'
  s.version          = package['version']
  s.summary          = 'Plugin React Native para integração com o CRM Dito'
  s.description      = 'Plugin React Native que fornece APIs unificadas para integração com o CRM Dito em iOS e Android'
  s.homepage         = 'https://github.com/ditointernet/sdk-mobile'
  s.license          = { :type => 'MIT' }
  s.author           = { 'Dito Internet' => 'dev@dito.com.br' }
  s.source           = { :git => 'https://github.com/ditointernet/sdk-mobile.git', :tag => "react-native-v#{s.version}" }
  s.source_files     = 'ios/*.{h,m,swift}'
  s.platform         = :ios, '16.0'
  s.swift_version    = '6.0'
  s.pod_target_xcconfig = { 'DEFINES_MODULE' => 'YES' }
  s.static_framework = true
  # O SwiftProtobuf e o Connect, que vêm com o DitoSDK, puxam as bibliotecas de compatibilidade
  # do Swift (swiftCompatibility56...). No runner do GitHub (Xcode 26.6, com o toolchain do
  # Metal instalado), o link do app só recebia o caminho do Metal.xctoolchain, que não as tem, e
  # falhava com `Undefined symbols __swift_FORCE_LOAD_$_swiftCompatibility56`.
  # `$(DT_TOOLCHAIN_DIR)` é sempre o toolchain do Xcode.
  s.user_target_xcconfig = { 'LIBRARY_SEARCH_PATHS' => '$(inherited) "$(DT_TOOLCHAIN_DIR)/usr/lib/swift/$(PLATFORM_NAME)"' }
  s.dependency 'React-Core'

  # O DitoSDK vem do Swift Package Manager, não do trunk do CocoaPods: o trunk ficou somente
  # leitura em 2026-12-02 com a 3.7.0, e as versões novas saem só pelo SwiftPM (tags `X.Y.Z`).
  # O piso 3.8.1 acompanha o plugin Flutter: a 3.8.0 pelo SwiftPM não achava os próprios
  # recursos (NOT-5760). scripts/check-version-pins.sh confere o piso contra o repositório.
  if defined?(spm_dependency)
    spm_dependency(s,
      url: 'https://github.com/ditointernet/sdk-mobile.git',
      requirement: { kind: 'upToNextMajorVersion', minimumVersion: '3.8.1' },
      products: ['DitoSDK'])
  else
    # React Native < 0.75 não tem `spm_dependency`. Fora do suportado (o peerDependencies pede
    # 0.76+): o app declara o pod pelo git no Podfile, como diz o README. Sem essa linha o
    # `pod install` falha aqui, porque o trunk não tem nenhuma versão >= 3.8.1.
    s.dependency 'DitoSDK', '>= 3.8.1', '< 4.0'
  end
end
