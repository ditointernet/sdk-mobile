### Outros

- chore(release): android 3.11.0 (09dba0a)

### Quebras

- feat(react-native)!: iOS resolve o DitoSDK 3.8.1+ pelo SwiftPM e exige React Native 0.76 (NOT-5718) (13c9266)

### Correções

- fix(react-native): unregisterDeviceToken no iOS só resolve depois do envio (NOT-5718) (3e627d6)
- fix(react-native): classe DitoSdkModule pública para o AppDelegate do app no iOS (NOT-5718) (d14e5cd)
- fix(react-native): link do app acha o swiftCompatibility56 no Xcode 26 com Metal (NOT-5718) (3e0aa6d)

### Outros

- ci(react-native): lint volta a rodar e reprova o CI quando falha (NOT-5842) (ef991a3)
- docs(react-native): piso RN 0.76 e Node 18 no README e no playbook (NOT-5718) (7686b04)

### Outros

- chore(release): android 3.10.1 (bc6975a)

### Funcionalidades

- feat(react-native): initialize so com a chave movel tambem no ios (NOT-5648) (b7025f8)
- feat(react-native): initialize so com a chave movel (NOT-5648) (9b9bcb5)
- feat(react-native): clique no JS traz userId, logId e notificationName (NOT-5635) (43109ee)

### Correções

- fix(react-native): unregisterDeviceToken so resolve depois do envio (NOT-5648) (0fa0e04)
- fix(react-native): push sem chave no manifest nao derruba o app (NOT-5648) (d39b4e1)
- fix(react-native): bridge expoe a SDK Android ao app (NOT-5636) (1c10f46)

### Outros

- Merge remote-tracking branch 'origin/main' into feat/NOT-5636-rn-bridge-expoe-sdk (8310ad1)
- Merge pull request #59 from ditointernet/feat/NOT-5705-docs-react-native (1920c22)
- docs(react-native): readme sem prazo da sdk android e pod ios na 3.7.0 (NOT-5705) (26c2531)
- docs(react-native): push da dito ignorado tambem no setBackgroundMessageHandler (NOT-5705) (98878b5)
- docs(react-native): unregisterDeviceToken no android rejeita quando o envio falha (NOT-5705) (60840de)
- docs(react-native): no ios, trocar de modo no initialize pede reiniciar o app (NOT-5648) (b55808b)
- docs(react-native): troca de marca inicializa a chave anterior antes do descadastro (NOT-5705) (003a26d)
- docs(react-native): troca de marca espera o descadastro e recadastra o token (NOT-5705) (1bd2174)
- Merge branch 'feat/NOT-5648-rn-initialize-so-chave' into feat/NOT-5705-docs-react-native (df838c3)
- docs(react-native): readme com chave movel, handler recomendado e sdk android 3.10.0 (NOT-5705) (aeb14c6)
- Merge branch 'feat/NOT-5648-rn-initialize-so-chave' into feat/NOT-5705-docs-react-native (70c2abc)
- docs(react-native): apiSecret undefined no initialize passa a usar a chave movel (NOT-5648) (2a2143e)
- docs(react-native): kdoc do ensureInitialized cita a chave gravada do initialize (NOT-5648) (3bf1f5a)
- Merge branch 'feat/NOT-5635-rn-clique-tres-campos' into feat/NOT-5648-rn-initialize-so-chave (5113f3f)
- docs(react-native): kdoc do evento de clique em pt-br (NOT-5635) (abd5596)
- docs(react-native): integracao do push para vendedores no React Native (NOT-5705) (e86ad65)

### Outros

- chore(release): android 3.10.0 (61ed641)
- Merge pull request #48 from ditointernet/feat/NOT-5631-android-toque-no-corpo (2693c5e)
- docs: comentarios das bridges dizem de onde saem log_id, notification_name e user_id (NOT-5634) (3430fea)

### Outros

- ci(ios): plugin React Native parado no DitoSDK 3.7 e ajustes do review (NOT-5549) (c073724)

### Correções

- fix(react-native): android fixa o ditosdk 3.9.0 publicado (NOT-5550) (d6a5be9)
- fix(react-native): android depende do ditosdk publicado no Maven Central (NOT-5620) (2adb21a)
- fix(react-native): ios depende do DitoSDK publicado com versao fixada (NOT-5550) (22ad611)

### Correções

- fix(react-native): publica no npm só o que o app usa (652e06a)

### Outros

- ci(react-native): publica no npm por trusted publishing, sem NPM_TOKEN (7ec76ad)

### Funcionalidades

- feat: rich mobile push, consolidado e validado em dispositivo (E3–E7) (#29) (b23d2ee)
