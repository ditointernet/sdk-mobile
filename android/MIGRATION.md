# Android SDK — Migration Guide

## DitoNotificationOptions — migrando de `Options.iconNotification`

### Contexto

O campo `Options.iconNotification` foi **depreciado** em favor da nova API `DitoNotificationOptions`, que centraliza todas as opções visuais de notificação e possui precedência explícita sobre o campo legado.

### Antes (depreciado)

```kotlin
val options = Options(retry = 3).apply {
    iconNotification = R.drawable.ic_notification
}
Dito.initialize(context, apiKey, sha256Key, options)
```

### Depois (recomendado)

```kotlin
val options = Options(retry = 3)
Dito.initialize(context, apiKey, sha256Key, options)

Dito.setNotificationOptions(
    DitoNotificationOptions(smallIconResId = R.drawable.ic_notification)
)
```

### Regra de prioridade

Quando `DitoNotificationOptions.smallIconResId` está definido, ele **sempre** tem precedência sobre `Options.iconNotification`. O campo legado só é usado como fallback quando `DitoNotificationOptions` não foi configurado.

### Por que migrar?

- `Options.iconNotification` será removido em uma versão futura.
- `DitoNotificationOptions` permite customizar ícone grande, cor de acento e outros atributos visuais em um único lugar.
- A nova API pode ser chamada a qualquer momento após `initialize`, sem precisar reinicializar o SDK.

## Permissão `ACCESS_NETWORK_STATE`

A SDK passa a declarar `android.permission.ACCESS_NETWORK_STATE` no próprio manifesto, que entra no manifesto do app por merge. É uma permissão normal: não aparece prompt para o usuário.

Ela é usada para reenviar a fila offline assim que o aparelho volta a ter internet ou troca de rede (por exemplo, Wi-Fi → dados móveis), com o app aberto. Sem ela, um evento que falhou por falta de rede só é reenviado na próxima abertura do app ou no próximo `identify`.

Para remover, declare no manifesto do app:

```xml
<manifest xmlns:android="http://schemas.android.com/apk/res/android"
    xmlns:tools="http://schemas.android.com/tools">

    <uses-permission
        android:name="android.permission.ACCESS_NETWORK_STATE"
        tools:node="remove" />
</manifest>
```

A SDK continua funcionando; o reenvio volta a acontecer só na abertura do app e no `identify`.

## `Event.createdAt` passa a ser `null` por padrão

Antes, `createdAt` era preenchido na criação do `Event`, e um `Event` reusado em vários `Dito.track(...)` saía sempre com a hora da criação. Agora, como no iOS, ele fica `null` e a SDK usa a hora de cada `track`, sem alterar o objeto. Um `createdAt` preenchido pelo app continua sendo respeitado.

Quem lia `event.createdAt` logo após criar o `Event` passa a ver `null`.

## Envio sem login: aparelho anônimo (3.9.0)

A partir da 3.9.0, a SDK não espera mais o `identify` para enviar `track`, `registerDevice` e `unregisterDevice`. Sem usuário identificado, eles saem na hora como **aparelho anônimo**: o request vai com `user_id` vazio e com o `device_id` do aparelho (`Settings.Secure.ANDROID_ID`), e a Dito cria uma ficha por aparelho com `user_id = sha1(lower(trim(device_id)))`. Push para essa ficha funciona como para um usuário identificado.

Não é preciso mudar código. O que muda no comportamento:

| Situação | Até a 3.8.0 | A partir da 3.9.0 |
| --- | --- | --- |
| `track` ou `registerDevice` antes do `identify` | Ficava na fila até o login | Sai na hora como anônimo. O primeiro envio anônimo leva um IDENTIFY anônimo, uma vez só, com `device_model` e `sdk_version` |
| `identify` pendente ou em andamento | — | Nada sai como anônimo enquanto um `identify` estiver pendente: os eventos esperam e saem com o usuário |
| Depois do `identify` | — | O último token registrado é reenviado com o usuário logado. A ficha anônima mantém o token |
| Depois do `logout()` | — | Os eventos voltam a sair como anônimos, com o mesmo `user_id` do aparelho. O token não muda |
| Evento anônimo que falhou por falta de rede | — | É reenviado como anônimo, mesmo que haja um login antes do reenvio |

**Fila que já estava no aparelho:** os itens gravados por uma versão anterior não têm dono e **não** saem como anônimos. Eles continuam esperando o login e saem com o usuário logado. Se o usuário já estava identificado antes da atualização, saem com ele, sem novo login.

**Limitação conhecida:** a SDK guarda um único `identify` pendente. Se um `identify(A)` falhar por falta de rede e o app fizer `logout()` e `identify(B)` antes de a rede voltar, o `identify` de A não é reenviado. Os eventos de A que já estavam na fila continuam saindo como A.

## Fila offline e identify separados por chave

A partir da 3.10.0, a fila offline e o identify guardado passam a registrar com qual chave foram gravados (a do `AndroidManifest` ou a do `Dito.init` em código). Usar a mesma chave nos dois lugares continua funcionando como antes.

Trocar a chave entre versões do app (outra `API_KEY`, ou a migração de `API_KEY` + `API_SECRET` para X-Api-Key) passa a ser tratado como troca de marca:

- o usuário gravado com a chave anterior não é carregado: os eventos saem anônimos até o app chamar `identify` de novo;
- os eventos que ficaram na fila com a chave anterior são enviados com ela, e não com a nova. Os de usuário ainda sem identify aceito, e todos os de uma chave do modo `API_KEY` + `API_SECRET`, esperam essa chave voltar a ser a ativa e são descartados 30 dias depois de entrar na fila. O identify pendente dessa chave espera até o próximo `identify`, que o substitui.

No modo X-Api-Key (sem secret), a chave do `Dito.init` em código fica gravada no aparelho, para o processo aberto por um push com o app fechado. Ela é pública e fica sem criptografia de propósito. No modo `API_KEY` + `API_SECRET` em código, nada que autentique vai para o disco: a credencial fica só em memória, como antes, e o aparelho guarda só uma impressão digital da secret (SHA1 do hash), que serve para reconhecer a troca de marca e não autentica. Nesse modo, com o app fechado, o push só inicializa a SDK com a chave no `AndroidManifest`. Sem ela, o recebimento e o clique desse push não geram evento, mas o deeplink do clique continua funcionando.

A chave gravada fica nas SharedPreferences `br.com.dito.ditosdk.credential`. Para tirá-la do backup do Android, exclua o arquivo nas regras do app (`android:dataExtractionRules` a partir do Android 12, `android:fullBackupContent` antes):

```xml
<!-- res/xml/data_extraction_rules.xml -->
<data-extraction-rules>
    <cloud-backup>
        <exclude domain="sharedpref" path="br.com.dito.ditosdk.credential.xml" />
    </cloud-backup>
    <device-transfer>
        <exclude domain="sharedpref" path="br.com.dito.ditosdk.credential.xml" />
    </device-transfer>
</data-extraction-rules>

<!-- res/xml/backup_rules.xml -->
<full-backup-content>
    <exclude domain="sharedpref" path="br.com.dito.ditosdk.credential.xml" />
</full-backup-content>
```

`Dito.clearStoredCredential(context)` apaga a credencial gravada e esquece o usuário e o token confirmados. A SDK já inicializada continua com a credencial em uso; sem chave no `AndroidManifest`, o push com o app fechado deixa de inicializar a SDK. Um `Dito.init` em código com chave diferente da gravada também zera o token e o identify confirmados. A troca só da chave do `AndroidManifest` não passa por esse zeramento.

### Limite: troca de marca no mesmo aparelho

A SDK não descadastra o token da marca anterior. O app que troca de marca em tempo de execução faz isso sozinho, só quando a marca muda (não no `logout` nem na troca de usuário da mesma marca):

1. compara a chave nova com a chave anterior, que o próprio app guarda no aparelho;
2. se mudou, chama `Dito.unregisterDevice(token)` com a SDK ainda na chave anterior e espera o callback. O `Dito.init` com outra chave fecha a SDK em uso e cancela um envio que ainda não terminou. Se o callback vier com erro (sem rede, por exemplo), o descadastro não é reenviado e o token continua cadastrado na marca anterior;
3. chama `Dito.init` com a chave nova e depois `Dito.identify`;
4. chama `Dito.registerDevice(token)` de novo. O `unregisterDevice` apaga o último token guardado, então o `identify` na marca nova não o reenvia sozinho.

Para quem atualiza para a 3.10.0, a fila e o identify gravados antes dela contam como da chave em uso.
