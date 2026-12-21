### Funcionalidades

- feat(ios): renew the push token every 7 days with TokenPing (NOT-5835) (2fa4a35)

### Correções

- fix(ios): marca de identify em andamento vale so para o processo atual (NOT-5785) (b9c5ea6)
- fix(ios): carrega os recursos do DitoSDK pelo Bundle.module no SPM (NOT-5760) (b087c59)

### Outros

- refactor(ios): remove o Debugger e o GlobalState.plist, que nada usava (NOT-5760) (02cafa5)

### Funcionalidades

- feat(ios): clique e recebimento de push com dispatch_id, channel e name (NOT-5653) (bad03f5)
- feat(ios): enviar token e TRACK sem login como aparelho anonimo (NOT-5549) (2366ab3)

### Correções

- fix(ios): clique da fila reenviado com a hora do toque (NOT-5549) (f827068)
- fix(ios): espera com relogio monotonico e passada de +5s apos falha da reconexao (NOT-5613) (4432818)
- fix(ios): identify repetido que falha mantem o usuario identificado (NOT-5549) (8ef2ba3)
- fix(ios): fila reenviada quando o Keychain volta e linha anonima sai junto com o identify (NOT-5653) (9d41e8c)
- fix(ios): dono da linha so com identify confirmado e clique da fila sem gate do identify (NOT-5653) (6f1aa2b)
- fix(ios): envio com sucesso encerra a espera da fila e espera usa relogio monotonico (NOT-5613) (dece532)
- fix(ios): register nao apaga o de outro usuario e identify sem device_id mantem o logado (NOT-5549) (fff7b15)
- fix(ios): fila de track guarda o dono e clique reenviado com o usuario do push (NOT-5653) (cd2d118)
- fix(ios): recebimento sem notification_id sai da fila sem envio e ajustes do review (NOT-5653) (52e5ba5)
- fix(ios): fila offline nao se esgota com o backend fora e ajustes do review (NOT-5613) (10e6987)
- fix(ios): device_id obrigatorio em todo envio e ajustes do review do token (NOT-5549) (3f56a38)
- fix(ios): receive reenviado mantem a hora da chegada e abrir o app esvazia a fila (NOT-5613) (54114c6)
- fix(ios): fila offline de TRACK mantem a hora do evento e reenvia ao voltar a rede (NOT-5613) (a6afcee)
- fix(ios): ajustes do review do envio anonimo de token e TRACK (NOT-5549) (492f778)

### Outros

- ci(ios): release sem pod trunk push e plugin Flutter parado no DitoSDK 3.7 (bf76a51)
- test(ios): le o limite do clique depois de gravado na fila (NOT-5549) (491113f)
- Merge pull request #45 from ditointernet/Gab-Agrela-dito/not-5671-ios-tags-spm (a37c2e9)
- docs(ios): explica que a versão do SPM é a tag sem prefixo (f9b4390)
- Merge remote-tracking branch 'origin/feat/NOT-5613-ios-fila-offline' into feat/NOT-5653-ios-push-clique-recebimento (833c1be)
- Merge remote-tracking branch 'origin/feat/NOT-5549-ios-anonimo' into feat/NOT-5613-ios-fila-offline (91a48d1)
- Merge remote-tracking branch 'origin/feat/NOT-5613-ios-fila-offline' into feat/NOT-5653-ios-push-clique-recebimento (ec2572f)
- Merge remote-tracking branch 'origin/feat/NOT-5549-ios-anonimo' into feat/NOT-5613-ios-fila-offline (f9aa9c1)
- Merge remote-tracking branch 'origin/feat/NOT-5613-ios-fila-offline' into feat/NOT-5653-ios-push-clique-recebimento (ac448f8)
- Merge remote-tracking branch 'origin/feat/NOT-5549-ios-anonimo' into feat/NOT-5613-ios-fila-offline (4fcae44)
- test(ios): slot anonimo do token sai junto com o register enviado ao usuario (NOT-5549) (f5a00fa)
- Merge remote-tracking branch 'origin/feat/NOT-5549-ios-anonimo' into feat/NOT-5613-ios-fila-offline (6a32668)
- refactor(ios): remove DitoNotification.notificationRead(with:) sem uso (NOT-5654) (82929e4)

### Funcionalidades

- feat: rich mobile push, consolidado e validado em dispositivo (E3–E7) (#29) (b23d2ee)

### Funcionalidades

- feat(ios): NSE de rich push e correções de CoreData, para release 3.6.0 (#31) (0f3577f)

### Funcionalidades

- feat: update Android and iOS SDK with new features and improvements  (#15) (6da26b7)

### Outros

- chore(release): ios 3.5.0 (9bbc077)
- chore(release): ios 3.4.1 (3fd1d14)

### Funcionalidades

- feat: update Android and iOS SDK with new features and improvements  (#15) (6da26b7)

### Outros

- chore(release): ios 3.4.1 (3fd1d14)

### Correções

- fix: update pod version (65bd272)

### Correções

- fix: podspec publish (#22) (1e22e21)
- fix(ios): implement notification receive tracking and offline handling (#21) (bf488b7)

### Outros

- chore(release): ios 3.3.3 (a7c81d1)
- chore(release): ios 3.3.2 (a969d08)
- Fix/android ios event callback (#18) (b64edde)

### Correções

- fix(ios): implement notification receive tracking and offline handling (#21) (bf488b7)

### Outros

- Fix/android ios event callback (#18) (b64edde)

### Correções

- fix(ios): update podspec file paths for DitoSDK (fae0320)

### Funcionalidades

- feat: Change request protocol to RPC & Enable notification central list (#16) (b4ed718)

### Correções

- fix(ios): declarar dependências CocoaPods do DitoSDK (#17) (fcc19fe)

### Outros

- chore(release): ios 3.3.0 (e927ba7)

### Funcionalidades

- feat: Change request protocol to RPC & Enable notification central list (#16) (b4ed718)

## [4.0.0](https://github.com/ditointernet/sdk-mobile/compare/ios-v3.2.1...ios-v4.0.0) (2026-05-06)

### Funcionalidades

- feat(ios): expor Dito.setNotificationOptions para personalização de push
- feat(ios): gerenciamento automático de badge no recebimento e clique de notificação

### Notas

- Personalização de som via APNs requer UNNotificationServiceExtension no app (limitação de plataforma)

### Breaking Changes

- Versão major incrementada (D-05)

---

### Outros

- chore(ios): Sample — persistência FCM em UserDefaults, log `os.Logger` sem `user_id`, gravação de payloads de debug (JSON/plist/txt) e documentação alinhada
- chore(release): flutter 3.2.3 (81f78d7)

## [3.2.0](https://github.com/ditointernet/sdk-mobile/compare/ios-v3.1.0...ios-v3.2.0) (2026-03-24)

### Funcionalidades

- feat: add User-Agent header with SDK version for Android and iOS (#14) (56b080e)
- feat(notification): add global callback for notification clicks and deeplinks (8e88d08)

### Outros

- chore: update iOS build configuration and dependencies (#13) (632a4b7)
- Fix/package.swift fixes (#10) (2728b16)
