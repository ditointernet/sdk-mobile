### Outros

- chore(release): android 3.11.0 (09dba0a)

### Funcionalidades

- feat(flutter): suporte a Swift Package Manager no iOS (NOT-5672) (44bf94c)

### Correções

- fix(flutter): piso do DitoSDK 3.8.1 no SPM e faixa do firebase-ios-sdk no README (NOT-5760) (6df3737)
- fix(flutter): unregisterDeviceToken no iOS responde só depois do envio (NOT-5745) (a4ec154)
- fix(flutter): aplica kotlin-android só sem o Kotlin embutido do AGP 9 (NOT-5674) (89ed228)
- fix(flutter): unregisterDeviceToken no Android responde só depois do envio (NOT-5742) (f3b2e7b)
- fix(flutter): explicita a main thread na trava de reentrada do delegate (NOT-5698) (d96126c)
- fix(flutter): usa namespace próprio no plugin Android (NOT-5673) (320c9cf)
- fix(flutter): corta o loop de delegates de notificação no iOS (f4c393f)

### Outros

- docs(flutter): guia de migração da 3.5.0 (SPM, AGP 9, unregister) e README com ^3.5.0 (NOT-5676) (aede987)
- Merge pull request #71 from ditointernet/fix/NOT-5745-flutter-ios-unregister-espera-envio (7c1ed4f)
- Merge pull request #69 from ditointernet/fix/NOT-5674-flutter-kotlin-condicional (f12796d)
- Merge pull request #68 from ditointernet/fix/NOT-5742-flutter-unregister-espera-envio (1f1fe1b)
- docs(flutter): documenta os requisitos de build Android do plugin (NOT-5674) (0f9f5bf)
- Merge pull request #65 from ditointernet/feat/NOT-5672-flutter-spm (288a850)
- Merge branch 'main' into release/flutter-spm-agp9 (c6015af)

### Outros

- chore(release): android 3.10.1 (bc6975a)
- Merge remote-tracking branch 'origin/main' into docs/NOT-5551-migracao-anonimo (830b8c2)

### Outros

- chore(release): android 3.10.0 (61ed641)
- Merge pull request #48 from ditointernet/feat/NOT-5631-android-toque-no-corpo (2693c5e)
- docs: comentarios das bridges dizem de onde saem log_id, notification_name e user_id (NOT-5634) (3430fea)

### Outros

- ci(ios): plugin React Native parado no DitoSDK 3.7 e ajustes do review (NOT-5549) (c073724)
- Merge remote-tracking branch 'origin/feat/NOT-5549-ios-anonimo' into ci/NOT-5549-ios-sem-trunk (53fbf6b)
- ci(ios): release sem pod trunk push e plugin Flutter parado no DitoSDK 3.7 (bf76a51)

### Correções

- fix(react-native): ios depende do DitoSDK publicado com versao fixada (NOT-5550) (22ad611)

### Outros

- Merge remote-tracking branch 'origin/main' into feat/NOT-5550-wrappers-versao-nativa (bfbd1b6)

### Outros

- chore(release): android 3.9.0 (9ef8213)

### Funcionalidades

- feat: rich mobile push, consolidado e validado em dispositivo (E3–E7) (#29) (b23d2ee)

### Outros

- chore(release): ios 3.7.0 (cf678ea)
- chore(release): android 3.8.0 (bad0db9)

### Funcionalidades

- feat: update Android and iOS SDK with new features and improvements  (#15) (6da26b7)

### Push rico: imagem, botões de ação e custom data

Requer SDK nativa nova nas duas plataformas: **Android 4.1.0** e **iOS 3.6.0**. Com uma
versão anterior as chaves chegam no payload mas nada as renderiza.

- `DitoSdk.parsePushPayload(data)` e o modelo `DitoPushPayload` / `DitoPushAction`, para ler
  imagem, botões e custom data de um `RemoteMessage.data`. É parsing puro: roda em background
  handler e em teste.
- `DitoNotificationClick` ganhou `actionId`, `actionLabel`, `customData` e `isActionClick`.
  Num clique em botão, `deeplink` já é o link do próprio botão.
- `DitoNotificationInfo` ganhou `image` e `customData`.
- O clique agora chega ao stream `onNotificationClick` **também quando nasce na notificação
  nativa**. Antes só o clique roteado por `handleNotificationClick` era emitido, e o toque em
  botão nunca passa por lá — o `PendingIntent` do botão vai para a Activity do SDK, então o
  `FirebaseMessaging.onMessageOpenedApp` não dispara.
- **iOS**: imagem e botões exigem uma Notification Service Extension no app, linkando o pod
  `DitoSDKNotificationService`. Sem ela o push degrada para título e corpo. Passo a passo no
  README.
- Sample app: nova seção "Último push recebido", com o payload cru e o parseado na tela.

### Toolchain

- Versão de Flutter fixada no CI (`3.44.5`) em vez de só `channel: stable`.
- `environment` coerente: `flutter: '>=3.38.0'` com `sdk: '>=3.10.7'`. O par anterior
  (`flutter: '>=3.24.0'`) descrevia uma combinação que não existe, já que Flutter 3.24 ship
  Dart 3.5. Não sobe o piso: o `sdk:` já o fixava em Dart 3.10.7.

## 3.4.0

### Novas funcionalidades

- `DitoNotificationOptions` e `setNotificationOptions` (ícones Android como resource ID `int?`, som, cor de destaque)
- Inbox local: `getNotifications`, `markNotificationAsRead`, modelo `DitoNotificationInfo`
- `setDebugMode`, `initializeWithApiKey`
- `handleNotificationReceived`, `handleNotificationClick`
- Stream estático `DitoSdk.onNotificationClick` com `DitoNotificationClick`
- Getter `isInitialized`

### Requisitos

- Flutter `>=3.24.0`, Dart `>=3.10.7`
- Android `minSdk` 26, iOS 16.0+
- Dependência nativa `DitoSDK` ~> 3.4.0 (CocoaPods / Maven)

### Correções

- fix(ios): safe AnyHashable-to-String cast in notification userInfo handling (#12)

### Outros

- chore: update Flutter version and SDK constraints in workflows and pubspec
- feat(notification): global callback for notification clicks and deeplinks
- Documentação README alinhada à API de instância e novos métodos

## [3.1.3] - 2025-02-05

### Correções
- Corrigido uso de `rethrow` em tratamento de exceções para seguir melhores práticas do Dart
- Corrigido uso de `initializing formals` em construtores

### Outros
- Removida `sample_application` do pacote publicável
- Adicionado `.pubignore` para exclusão de arquivos desnecessários
- Removida configuração de workspace do pubspec
- Excluída `sample_application` da análise de código do SDK
- Removidos builds de exemplo dos workflows de CI

### Outros

- chore(dependencies): update pubspec.lock with version downgrades and updated checksums (b0327de)
- chore(flutter): Add .pubignore and update pubspec files (c78643e)

### Outros

- chore(flutter): Exclude sample application from analysis (633e8fe)

### Outros

- refactor(flutter): Simplify error handling in DitoSdk methods (fe7db44)

### Funcionalidades

- feat(docs): Update README and configuration for background notification tracking in Android and iOS (fac2d56)
- feat(android): Enhance Firebase Messaging integration and update dependencies (08f6411)

### Correções

- fix(dependencies): downgrade flutter_lints version in pubspec.yaml files (b12c4e6)

### Outros

- chore(pubspec): update SDK constraints in pubspec.yaml files (4467436)
- chore(pubspec): remove pubspec.lock and add resolution directive (4155703)
- refactor(workflows): update example directory references in CI configurations (5fef648)

# Changelog

Todas as mudanças notáveis neste plugin serão documentadas neste arquivo.

## [1.0.0] - 2024-01-XX

### Adicionado
- Inicialização do SDK com `initialize(apiKey, apiSecret)`
- Identificação de usuários com `identify(id, name, email, customData)`
- Rastreamento de eventos com `track(action, data)`
- Registro de tokens de dispositivo com `registerDeviceToken(token)`
- Interceptação de push notifications via métodos estáticos
- Tratamento de erros robusto com mensagens descritivas
- Validação de parâmetros (API keys, emails, IDs, etc.)
- Documentação completa com exemplos
- App de exemplo demonstrando todas as funcionalidades

### Melhorado
- Mensagens de erro mais descritivas e úteis
- Documentação com guias de integração para push notifications
- Exemplos de código atualizados

## [0.0.1] - 2024-01-XX

### Adicionado
- Estrutura inicial do plugin Flutter
- Integração básica com SDKs nativas
