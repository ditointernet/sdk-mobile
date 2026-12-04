### Funcionalidades

- feat(android): clique e recebimento de push com dispatch_id, channel e name (NOT-5653) (f427ce1)
- feat(android): reenvia a fila offline quando a rede volta (NOT-5599) (444eaff)
- feat(android): enviar token e TRACK sem login como aparelho anonimo (NOT-5548) (d5fec16)

### Correções

- fix(android): fila esvazia apos envio ao vivo de track, recebimento e clique (NOT-5599) (001af68)
- fix(android): evento da fila so guarda o dono com identify ja confirmado (NOT-5653) (e80f2e8)
- fix(android): reenvio do identify espera o identify em andamento gravar (NOT-5548) (a96118b)
- fix(android): hora do track no Event, clique na fila sem identify e hora real do clique (NOT-5653) (61f7049)
- fix(android): identify antigo nao sobrescreve o novo no disco nem no envio (NOT-5548) (3965bd9)
- fix(android): createdAt no envio ao vivo e identify que falha no reenvio segura o dono (NOT-5653) (34dbcdd)
- fix(android): recebimento da fila com identify do dono e hora do clique na fila (NOT-5653) (0de73b5)
- fix(android): fila reenviada em rede sem validacao e hora da fila com milissegundos (NOT-5599) (eeedf74)
- fix(android): fila sem device_id com limite e reenviada quando o ANDROID_ID aparece (NOT-5548) (28bffe2)
- fix(android): identify que da certo encerra a espera da fila offline (NOT-5599) (687cad4)
- fix(android): fila guarda o dono e push reenviado com o usuario do push (NOT-5653) (71b0f2c)
- fix(android): fila offline resiste ao backend fora e reenvia com a hora do evento (NOT-5599) (ea47683)
- fix(android): device_id obrigatorio em todo envio e logout sem reconfirmar token (NOT-5548) (d83d41b)
- fix(android): limpar o par confirmado no logout, como no iOS (NOT-5548) (15c201c)
- fix(android): ajustes do review do envio anonimo (NOT-5548) (472793a)
- fix(android): ignorar identify em branco salvo no disco (NOT-5548) (746233c)

### Outros

- Merge branch 'feat/NOT-5599-android-reenvio-rede' of github.com:ditointernet/sdk-mobile into feat/NOT-5653-android-push-clique-recebimento (a5bfa2d)
- Merge branch 'feat/NOT-5548-android-anonimo' of github.com:ditointernet/sdk-mobile into feat/NOT-5599-android-reenvio-rede (a51c9c8)
- Merge branch 'feat/NOT-5599-android-reenvio-rede' of github.com:ditointernet/sdk-mobile into feat/NOT-5653-android-push-clique-recebimento (ae57db8)
- Merge branch 'feat/NOT-5548-android-anonimo' of github.com:ditointernet/sdk-mobile into feat/NOT-5599-android-reenvio-rede (7c9cd22)
- Merge remote-tracking branch 'origin/feat/NOT-5599-android-reenvio-rede' into feat/NOT-5653-android-push-clique-recebimento (73af557)
- Merge remote-tracking branch 'origin/feat/NOT-5548-android-anonimo' into feat/NOT-5599-android-reenvio-rede (94e9612)
- Merge remote-tracking branch 'origin/feat/NOT-5599-android-reenvio-rede' into feat/NOT-5653-android-push-clique-recebimento (7ed6fbc)
- Merge remote-tracking branch 'origin/feat/NOT-5599-android-reenvio-rede' (523efaa)
- Merge remote-tracking branch 'origin/feat/NOT-5548-android-anonimo' into feat/NOT-5599-android-reenvio-rede (d4de21b)

### Funcionalidades

- feat: rich mobile push, consolidado e validado em dispositivo (E3–E7) (#29) (b23d2ee)

### Funcionalidades

- feat(ios): NSE de rich push e correções de CoreData, para release 3.6.0 (#31) (0f3577f)

### Correções

- fix(android): redige credencial e identidade no dump de payload (#32) (9466550)

### Funcionalidades

- feat(android): rich push — imagem, botões e custom data, para release 3.6.0 (#30) (c897baf)

### Funcionalidades

- feat: update Android and iOS SDK with new features and improvements  (#15) (6da26b7)

### Outros

- Fix/android ios event callback (#18) (b64edde)

### Funcionalidades

- feat: Change request protocol to RPC & Enable notification central list (#16) (b4ed718)

### Outros

- chore(release): flutter 3.2.3 (81f78d7)

## [4.0.0](https://github.com/ditointernet/sdk-mobile/compare/android-v3.3.0...android-v4.0.0) (2026-05-06)

### Funcionalidades

- feat(android): adicionar `DitoNotificationOptions` data class para customização de notificações push
- feat(android): adicionar `Dito.setNotificationOptions(DitoNotificationOptions(...))` como nova API de configuração de notificações

### Depreciações

- deprecated: `Options.iconNotification` — use `DitoNotificationOptions(smallIconResId = ...)` via `Dito.setNotificationOptions(...)` em substituição

## [3.3.0](https://github.com/ditointernet/sdk-mobile/compare/android-v3.1.0...android-v3.3.0) (2026-03-24)

### Funcionalidades

- feat: add User-Agent header with SDK version for Android and iOS (#14) (56b080e)
- feat(notification): add global callback for notification clicks and deeplinks (8e88d08)

### Correções

- fix(tests): update GsonSerializerTest to assert absence of "data" field in serialized output (c60aac4)

### Outros

- chore: update iOS build configuration and dependencies (#13) (632a4b7)

## [3.1.0](https://github.com/ditointernet/sdk-mobile/compare/android-v3.0.1...android-v3.1.0) (2026-02-05)

### Melhorias

- Refatoração do gerenciamento de dados persistentes
- Melhorias no tratamento de erros de notificações
- Configuração otimizada para publicação no Maven Central

## [3.0.1](https://github.com/ditointernet/sdk-mobile/compare/android-v1.0.0...android-v3.0.1) (2025-01-XX)

### Funcionalidades

- feat(android): Add migration guide for transitioning from old Android SDK to new SDK (ba49a4f)

### Outros

- Enhance DitoNotificationHandler with error handling for notification processing and device token registration (64ce9f8)
- Update Android SDK publishing configuration to support Maven Central. Change group ID to 'br.com.dito' and adjust build scripts for proper credential handling (ee72ff0)
- Refactor DitoCoreDataManager to simplify access to the persistent container by removing the private setter (4e42a95)

## [1.0.0](https://github.com/ditointernet/sdk-mobile/releases/tag/android-v1.0.0) (2025-01-XX)

### Funcionalidades

- feat(android): Add migration guide for transitioning from old Android SDK to new SDK (ba49a4f)

### Outros

- Update Android SDK publishing process to use GitHub Packages instead of Maven Central (6b7eeb5)
