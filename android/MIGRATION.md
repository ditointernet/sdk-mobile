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
