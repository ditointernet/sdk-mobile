
# O trunk do CocoaPods ficou somente leitura em 2026-12-02; a última versão publicada lá é a
# 3.7.0. Este arquivo continua sendo atualizado pelo release (e é lido pelos plugins Flutter e
# React Native no modo local), mas versões novas saem só pelo SwiftPM. Não tente `pod trunk push`.
Pod::Spec.new do |s|
  s.name             = 'DitoSDK'
  s.version          = '3.8.1'
  s.summary          = 'SDK iOS para rastrear eventos, identificar usuários e sincronizar dados com o Dito CRM'
  s.homepage         = 'https://github.com/ditointernet/sdk-mobile'
  s.license          = { :type => 'MIT', :file => 'LICENSE' }
  s.author           = { 'igorduarte' => 'igor.duarte@dito.com.br' }
  s.source           = { :git => 'https://github.com/ditointernet/sdk-mobile.git', :tag => 'ios-v' + s.version.to_s }

  s.swift_version = "5.10"
  s.ios.deployment_target = '16.0'
  s.pod_target_xcconfig = { 'SWIFT_STRICT_CONCURRENCY' => 'minimal' }
  s.dependency 'Connect-Swift', '~> 0.14.0'

  # Extension-safe half (rich-push parsing + a UNNotificationServiceExtension
  # base class). A Notification Service Extension target depends on this pod
  # directly: the full SDK below uses UIApplication and CoreData and therefore
  # cannot be linked into an app extension.
  s.dependency 'DitoSDKNotificationService', s.version.to_s

  s.source_files = 'ios/DitoSDK/Sources/**/*', 'ios/DitoSDK/Persistence/*.{swift}'
  s.resources = 'ios/DitoSDK/Persistence/*.{xcdatamodeld}'
  s.exclude_files = 'ios/DitoSDK/Sources/Info.plist'
end
