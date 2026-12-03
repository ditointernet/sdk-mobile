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

`Dito.clearStoredCredential(context)` apaga a credencial gravada e esquece o usuário e o token confirmados. A SDK já inicializada continua com a credencial em uso; sem chave no `AndroidManifest`, o push com o app fechado deixa de inicializar a SDK. Um `Dito.init` em código com chave diferente da gravada também zera o token e o identify confirmados: o próximo `identify` reenvia o token na marca nova. A troca só da chave do `AndroidManifest` não passa por esse zeramento. Nem o `logout` nem a troca de chave descadastram o token: para trocar de marca, chame `Dito.unregisterDevice(token)` antes, com a marca anterior ainda inicializada.

Para quem atualiza para a 3.10.0, a fila e o identify gravados antes dela contam como da chave em uso.
