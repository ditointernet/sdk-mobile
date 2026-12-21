### Funcionalidades

- feat(android): renew the push token every 7 days with TokenPing (NOT-5834) (ff1bc6f)

### Outros

- Merge remote-tracking branch 'origin/main' into docs/NOT-5551-migracao-anonimo (830b8c2)

### Funcionalidades

- feat(android): clearStoredCredential apaga a credencial guardada (NOT-5647) (bbaeabd)
- feat(android): token repetido vai como ping, sem novo cadastro (NOT-5637) (453a1d8)
- feat(android): push com o app aberto pode aparecer sem som (NOT-5639) (550c0c9)
- feat(android): chave do initialize guardada no aparelho e fila com dono (NOT-5647) (63b5b62)
- feat(android): token que falha por rede sai quando ela volta (NOT-5638) (af63786)
- feat(android): clique traz userId, logId e notificationName (NOT-5634) (aad9288)

### Correções

- fix(android): modo legado nao grava no disco nada que autentique (NOT-5647) (b081bc4)
- fix(android): troca de credencial nao reaproveita o Tracker ja fechado (NOT-5647) (36f1401)
- fix(android): troca de credencial fecha o Tracker antigo antes de zerar o usuario (NOT-5647) (f74b5a2)
- fix(android): token sai uma vez so por passada apos o identify pendente (NOT-5638) (c55175c)
- fix(android): falha de outra chave nao arma a espera da fila ativa (NOT-5647) (aef5497)
- fix(android): espera de evento de outra chave conta da entrada na fila (NOT-5647) (3b27d0d)
- fix(android): troca de marca reenvia identify e token na marca nova (NOT-5647) (4c7fe6f)
- fix(android): falha no reenvio do token respeita a espera da fila (NOT-5638) (1ed77b5)
- fix(android): initialize sem chave nao apaga a credencial guardada (NOT-5647) (440729f)
- fix(android): init sem httpClientBuilder recria o Tracker montado com ele (NOT-5632) (256560f)
- fix(android): init sem chave no manifest usa a credencial guardada (NOT-5647) (8c8f8d3)
- fix(android): ping do token com identify pendente nao trava o mutex (NOT-5638) (c6688f8)
- fix(android): init concorrente monta um Tracker so (NOT-5632) (6025b0e)
- fix(android): construtor da 3.9.0 do NotificationResult continua disponivel (NOT-5634) (c489fdf)
- fix(android): initialize com a mesma credencial mantem o Tracker (NOT-5632) (806336c)
- fix(android): toque no corpo abre o push certo (NOT-5631) (eaa8e5e)

### Outros

- Merge pull request #48 from ditointernet/feat/NOT-5631-android-toque-no-corpo (2693c5e)
- docs(android): exemplos de silent e unregister completos e callback do registerDevice (NOT-5704) (2c88d33)
- docs(android): unregister fora do logout, a sdk e playbook 4-b igual ao do rn (NOT-5704) (1b20b9d)
- docs(android): troca de marca espera o descadastro e recadastra o token (NOT-5704) (b949fad)
- Merge branch 'feat/NOT-5647-android-credencial-runtime' into feat/NOT-5704-docs-android (fb9a2e3)
- docs(android): troca de marca descadastra o token com a chave antiga antes do init (NOT-5647) (3a064de)
- docs(android): readme e migration refletem credencial em runtime e troca de marca (NOT-5704) (e622492)
- Merge branch 'feat/NOT-5647-android-credencial-runtime' into feat/NOT-5704-docs-android (0c17d89)
- docs(android): migrar de API_KEY + API_SECRET para X-Api-Key conta como troca de marca (NOT-5647) (99e6ffd)
- Merge branch 'feat/NOT-5638-android-token-fila' into feat/NOT-5647-android-credencial-runtime (9b085b7)
- Merge branch 'feat/NOT-5637-android-token-ping' into feat/NOT-5638-android-token-fila (10b2f55)
- Merge branch 'feat/NOT-5639-android-push-silencioso' into feat/NOT-5637-android-token-ping (232696c)
- Merge branch 'feat/NOT-5634-android-clique-tres-campos' into feat/NOT-5639-android-push-silencioso (8a73e34)
- Merge branch 'feat/NOT-5632-android-init-mantem-tracker' into feat/NOT-5634-android-clique-tres-campos (041287f)
- test(android): clique pelo botao e push sem os campos no NotificationResult (NOT-5634) (e20fecf)
- docs(android): kdoc de userId, logId e notificationName em portugues (NOT-5634) (6682448)
- docs(android): integracao do push para vendedores no Android (NOT-5704) (038b298)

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
