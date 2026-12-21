# Dito Android SDK

SDK Android nativa da Dito para integração com o CRM Dito.

## 📋 Visão Geral

O **Dito Android SDK** é a biblioteca oficial da Dito para aplicações Android, permitindo que você integre seu app com a plataforma de CRM e Marketing Automation da Dito.

Com o Dito Android SDK você pode:

- 🔐 **Identificar usuários** e sincronizar seus dados com a plataforma
- 📊 **Rastrear eventos** e comportamentos dos usuários
- 🔔 **Gerenciar notificações push** via Firebase Cloud Messaging
- 🔗 **Processar deeplinks** de notificações
- 💾 **Gerenciar dados offline** automaticamente

## 📱 Requisitos

| Requisito        | Versão Mínima |
| ---------------- | ------------- |
| Android API      | 26+           |
| Kotlin           | 1.9+          |
| Gradle           | 7.0+          |
| Firebase Android SDK | 20.0+     |

## 📦 Instalação

### Via Gradle

#### 1. Garanta o repositório Maven Central no `settings.gradle.kts` (nível do projeto)

```kotlin
dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
    }
}
```

#### 2. Adicione a dependência no `build.gradle.kts` do módulo do app

```kotlin
dependencies {
    implementation("br.com.dito:ditosdk:<VERSAO>")
}
```

#### 3. Sincronize o projeto

```bash
./gradlew build
```

## ⚙️ Configuração Inicial

### 1. Configure o AndroidManifest.xml

Adicione suas credenciais da Dito no `AndroidManifest.xml`:

```xml
<application>
    <meta-data
        android:name="br.com.dito.API_KEY"
        android:value="sua-api-key" />
    <meta-data
        android:name="br.com.dito.API_SECRET"
        android:value="seu-api-secret" />
    <!-- Opcional. Só é lido do manifest, mesmo quando você inicializa por código. -->
    <meta-data
        android:name="br.com.dito.HIBRID_MODE"
        android:value="OFF" />
</application>
```

Se `API_SECRET` ficar de fora, a SDK usa autenticação `X-Api-Key` com a `API_KEY` e o
`packageName` do app. Com as duas, usa o modelo legado (`platform_api_key` +
assinatura SHA1 da secret).

> ### Flutter, React Native e híbridos: credencial no processo aberto pelo push
>
> Quando o app está encerrado e um push chega ou é tocado, a SDK sobe num **processo
> novo**, onde o Dart/JS que chamaria `Dito.init(...)` ainda não rodou. Nesse processo a
> SDK procura a credencial nesta ordem:
>
> 1. `br.com.dito.API_KEY` (e `API_SECRET`) do manifest;
> 2. a chave móvel do último `Dito.init(context, apiKey)` feito por código **sem**
>    `apiSecret` (modo `X-Api-Key`), que a SDK grava a partir da 3.10.0;
> 3. sem nenhuma das duas, não inicializa: o app abre normalmente, mas a entrega e o
>    clique não são registrados.
>
> O passo 2 só existe no modo chave móvel. No modo legado (`apiKey` + `apiSecret` em
> código), nada que autentique vai para o disco: a credencial fica só em memória e, com o
> app fechado, a SDK só inicializa com a chave no manifest.
>
> Por isso, no modo chave móvel, a chave no manifest não é obrigatória para quem
> inicializa por código, com uma ressalva: a chave gravada só existe depois que o app rodou
> o `init` por código pelo menos uma vez nesta instalação, e deixa de existir depois de um
> [`Dito.clearStoredCredential`](#clearstoredcredential). Se o manifest tiver chave, ela
> vence a gravada; não declare no manifest uma chave diferente da usada no código.
>
> | Toque | Sem credencial no manifest nem gravada |
> | --- | --- |
> | **num botão** de ação | o app abre; o clique não é registrado |
> | **no corpo** da notificação | o app abre; o clique não é registrado |
>
> Se usar a chave no manifest, confirme no **manifest mesclado**, não no fonte: um `android:value="${DITO_API_KEY}"` cujo placeholder não resolve
> chega como string vazia, e a SDK trata vazio igual a ausente:
>
> ```bash
> adb shell pm path <seu.package>          # pegue o caminho do base.apk
> adb pull <caminho> /tmp/app.apk
> apkanalyzer manifest print /tmp/app.apk | grep -A2 -i "br.com.dito"
> ```

### 2. Configure o Firebase

1. Baixe o arquivo `google-services.json` do Firebase Console
2. Adicione o arquivo ao diretório `app/` do seu projeto
3. Adicione o plugin do Google Services no `build.gradle.kts`:

```kotlin
plugins {
    id("com.google.gms.google-services")
}
```

### 3. Inicialize o SDK

```kotlin
import br.com.dito.ditosdk.Dito
import br.com.dito.ditosdk.Options
import android.app.Application

class MyApplication : Application() {
    override fun onCreate() {
        super.onCreate()

        val options = Options(retry = 5)
        options.debug = true // Opcional: habilitar logs de debug
        options.iconNotification = R.drawable.ic_notification // Opcional: ícone customizado para notificações

        Dito.init(this, options)
    }
}
```

## 📖 Métodos Disponíveis

### init

**Descrição**: Inicializa e configura o Dito SDK. Este método deve ser chamado no `Application.onCreate()`.

**Assinatura**:
```kotlin
fun init(context: Context?, options: Options?)
```

**Parâmetros**:
| Nome | Tipo | Obrigatório | Descrição |
|------|------|-------------|-----------|
| context | Context? | Sim | Contexto da aplicação |
| options | Options? | Não | Opções de configuração (retry, debug) |

**Retorno**: Nenhum

**Possíveis Erros**:
- `RuntimeException`: Lançado se `API_KEY` não estiver configurada no `AndroidManifest.xml` e não houver chave móvel gravada por um `init` em código anterior. Sem `API_SECRET`, a SDK usa a chave móvel (`X-Api-Key`)

**Exemplo**:
```kotlin
class MyApplication : Application() {
    override fun onCreate() {
        super.onCreate()

        val options = Options(retry = 5)
        options.debug = true

        Dito.init(this, options)
    }
}
```

**Notas**:
- Pode ser chamado de novo. Com a mesma credencial e as mesmas opções, o Tracker em uso é mantido, sem perder o que está em andamento, e a fila offline é enviada de novo. Com outra credencial, outro `retry` ou `debug`, ou com `httpClientBuilder` nas opções, o Tracker é trocado. Com a mesma credencial, `options` nulo mantém as opções em uso; com outra credencial, o Tracker novo nasce com as opções padrão
- Esta forma lê as credenciais do `AndroidManifest.xml`; para passar a credencial em código, use a forma abaixo

### init com credencial em código

**Descrição**: Inicializa a SDK com a credencial passada em código, sem `meta-data` no manifesto. É a forma usada pelas bridges (React Native, Flutter) e por apps que trocam de marca em tempo de execução.

A partir da 3.10.0, no modo chave móvel (sem `apiSecret`), a chave fica gravada no aparelho para o processo aberto por um push com o app fechado, quando o manifest não traz `br.com.dito.API_KEY`. Ela fica sem criptografia de propósito: é pública, a mesma que vai no APK de quem usa o manifest. No modo legado (`apiKey` + `apiSecret`), nada que autentique vai para o disco: a credencial fica só em memória, e o aparelho guarda só uma impressão digital da secret (SHA1 do hash), que serve para reconhecer a troca de marca e não autentica. Nesse modo, com o app fechado, o push só inicializa a SDK com a chave no manifest.

A chave gravada fica nas SharedPreferences `br.com.dito.ditosdk.credential`. Para tirá-la do backup do Android, exclua o arquivo `br.com.dito.ditosdk.credential.xml` (domínio `sharedpref`) nas regras de backup do app: `android:dataExtractionRules` a partir do Android 12 (em `cloud-backup` e `device-transfer`) e `android:fullBackupContent` antes. O exemplo completo está no [MIGRATION.md](MIGRATION.md#fila-offline-e-identify-separados-por-chave).

**Assinatura**:
```kotlin
fun init(context: Context?, apiKey: String, apiSecret: String = "", options: Options? = null)
```

**Parâmetros**:
| Nome | Tipo | Obrigatório | Descrição |
|------|------|-------------|-----------|
| context | Context? | Sim | Contexto da aplicação |
| apiKey | String | Sim | Chave da plataforma ou, sem `apiSecret`, a chave móvel (`X-Api-Key`) |
| apiSecret | String | Não | Secret do modelo antigo; vazio ou omitido usa a chave móvel com o `packageName` do app |
| options | Options? | Não | Opções de configuração (retry, debug) |

**Exemplo**:
```kotlin
Dito.init(this, apiKey = "your-mobile-key", options = Options(retry = 5))
```

**Possíveis Erros**:
- `RuntimeException`: Lançado se `apiKey` vier vazia (a credencial gravada antes não é apagada) ou se `context` for null

**Notas**:
- Chamar de novo com a mesma credencial e as mesmas opções mantém o Tracker em uso e a fila; com outra credencial ou outras opções, o Tracker é trocado (mesma regra da forma acima)
- Um `init` em código com credencial diferente da gravada é uma troca de marca: a SDK fecha o Tracker em uso, o que cancela um envio que ainda não terminou, e esquece o usuário e o token confirmados. O usuário identificado com a credencial anterior não é carregado, e até o próximo `identify` os eventos saem anônimos. A troca só da chave do manifest não passa por esse esquecimento
- A SDK não descadastra o token da marca anterior. Só quando a marca muda (não no [`logout`](#logout) nem na troca de usuário da mesma marca), o app segue esta ordem: compara a chave nova com a anterior, que ele próprio guarda no aparelho; se mudou, chama [`unregisterDevice`](#unregisterdevice) com a chave anterior ainda ativa e **espera o callback**; chama este `init` com a chave nova e depois `identify`; chama [`registerDevice`](#registerdevice) de novo. O `unregisterDevice` apaga o último token guardado, então o `identify` na marca nova não o reenvia sozinho. Detalhes no [MIGRATION.md](MIGRATION.md#limite-troca-de-marca-no-mesmo-aparelho)
- Migrar de `API_KEY` + `API_SECRET` para a chave móvel também conta como troca de marca (ver o [MIGRATION.md](MIGRATION.md#fila-offline-e-identify-separados-por-chave))
- Evento e clique que ficam na fila guardam a credencial com que entraram nela. Depois de um `init` com outra credencial, os de uma credencial de chave móvel que já têm usuário (evento anônimo, evento com identify aceito, clique com o usuário do push) saem com a credencial deles. Ficam na fila, sem gastar tentativa, o evento de usuário ainda sem identify aceito e tudo de uma credencial do modo legado, que não tem como autenticar a partir do disco: saem quando um `init` volta a usar aquela credencial, ou são descartados 30 dias depois de entrar na fila (o clique, 30 dias depois do clique). O identify pendente da credencial anterior espera ela voltar, e aí sai antes dos eventos, ou é substituído pelo próximo `identify`

---

### clearStoredCredential

**Descrição**: Apaga a credencial que o `init` em código gravou no aparelho e esquece o usuário e o token confirmados: o próximo `identify` sai de novo e reenvia o último token que a SDK guardou, se ainda houver um (depois de um `unregisterDevice`, não há). Quem cadastra o token é o `identify` ou o [`registerDevice`](#registerdevice), não o `init`. Disponível a partir da 3.10.0.

**Assinatura**:
```kotlin
fun clearStoredCredential(context: Context)
```

**Parâmetros**:
| Nome | Tipo | Obrigatório | Descrição |
|------|------|-------------|-----------|
| context | Context | Sim | Contexto da aplicação |

**Retorno**: Nenhum

**Exemplo**:
```kotlin
Dito.clearStoredCredential(applicationContext)
```

**Notas**:
- A SDK já inicializada continua com a credencial em uso. O que muda é o push com o app fechado: sem chave no manifest, ele deixa de inicializar a SDK, e a entrega e o clique desse push não são registrados
- Não descadastra o token. Na troca de marca, chame [`unregisterDevice`](#unregisterdevice) com a chave anterior ainda ativa e espere o callback antes do `init` com a chave nova; depois, `identify` e [`registerDevice`](#registerdevice) de novo (ver o [MIGRATION.md](MIGRATION.md#limite-troca-de-marca-no-mesmo-aparelho))

---

### identify

**Descrição**: Identifica um usuário no CRM Dito com dados individuais.

**Assinatura**:
```kotlin
fun identify(
    id: String,
    name: String? = null,
    email: String? = null,
    customData: Map<String, Any>? = null,
    callback: ((DitoOperationStatus?, Throwable?) -> Unit)? = null
)
```

**Parâmetros**:
| Nome | Tipo | Obrigatório | Descrição |
|------|------|-------------|-----------|
| id | String | Sim | Identificador único do usuário |
| name | String? | Não | Nome do usuário |
| email | String? | Não | Email do usuário |
| customData | Map<String, Any>? | Não | Dados customizados adicionais |
| callback | ((DitoOperationStatus?, Throwable?) -> Unit)? | Não | Chamado depois do envio: `SENT` ou o erro |

**Retorno**: Nenhum

**Possíveis Erros**: Nenhum (operações são assíncronas e executadas em background)

**Exemplo**:
```kotlin
Dito.identify(
    id = "user123",
    name = "João Silva",
    email = "joao@example.com",
    customData = mapOf(
        "tipo_cliente" to "premium",
        "pontos" to 1500
    )
)
```

**Notas**:
- Identifique o usuário antes de rastrear eventos: sem `identify`, o evento sai anônimo, ligado ao aparelho
- Dados são sincronizados automaticamente em background
- Suporta operações offline
- Depois do `identify` aceito, o token registrado por `registerDevice` é reenviado para o usuário quando ainda não foi confirmado para ele

---

### logout

**Descrição**: Limpa localmente os dados de identificação do usuário atual.

**Assinatura**:
```kotlin
Dito.logout()
```

**Parâmetros**: Nenhum

**Retorno**: Nenhum

**Possíveis Erros**: Nenhum (a operação é local)

**Exemplo**:
```kotlin
fun userDidLogout() {
    Dito.logout()
}
```

**Notas**:
- Remove os dados locais salvos por `identify`
- Remove a identidade local usada por `track`
- Não remove a configuração da SDK, opções de notificação, inbox de notificações ou token remoto de push. Na troca de marca, chame [`unregisterDevice`](#unregisterdevice) com a chave anterior ainda ativa e espere o callback antes do `init` com a chave nova
- Esquece o token confirmado: o próximo `identify` reenvia o token

---

### track

**Descrição**: Rastreia um evento no CRM Dito.

**Assinatura**:
```kotlin
fun track(
    action: String,
    data: Map<String, Any>? = null,
    callback: ((DitoOperationStatus?, Throwable?) -> Unit)? = null
)
```

**Parâmetros**:
| Nome | Tipo | Obrigatório | Descrição |
|------|------|-------------|-----------|
| action | String | Sim | Nome da ação do evento |
| data | Map<String, Any>? | Não | Dados adicionais do evento |
| callback | ((DitoOperationStatus?, Throwable?) -> Unit)? | Não | Chamado depois do envio: `SENT`, ou `SAVED_LOCALLY` quando o evento ficou na fila offline |

**Retorno**: Nenhum

**Possíveis Erros**: Nenhum (operações são assíncronas e executadas em background)

**Exemplo**:
```kotlin
Dito.track(
    action = "purchase",
    data = mapOf(
        "product" to "item123",
        "price" to 99.99,
        "currency" to "BRL"
    )
)
```

**Notas**:
- Identifique o usuário antes de rastrear eventos: sem `identify`, o evento sai anônimo, ligado ao aparelho
- Dados são sincronizados automaticamente em background
- Suporta operações offline

---

### registerDevice

**Descrição**: Registra um token FCM (Firebase Cloud Messaging) para receber push notifications.

**Assinatura**:
```kotlin
fun registerDevice(token: String?, callback: ((DitoOperationStatus?, Throwable?) -> Unit)? = null)
```

**Parâmetros**:
| Nome | Tipo | Obrigatório | Descrição |
|------|------|-------------|-----------|
| token | String? | Sim | Token FCM do dispositivo |
| callback | ((DitoOperationStatus?, Throwable?) -> Unit)? | Não | Chamado depois do envio: `SENT` ou o erro |

**Retorno**: Nenhum

**Possíveis Erros**: Nenhum. Se o token for null ou vazio, o método retorna sem enviar e **sem chamar o callback**; quem espera o callback deve tratar esse caso antes

**Exemplo**:
```kotlin
FirebaseMessaging.getInstance().token.addOnCompleteListener { task ->
    if (!task.isSuccessful) {
        Log.w(TAG, "Fetching FCM registration token failed", task.exception)
        return@addOnCompleteListener
    }

    val token = task.result
    Dito.registerDevice(token)
}
```

**Notas**:
- Deve ser chamado após obter o token FCM do Firebase
- O token deve ser atualizado sempre que o Firebase gerar um novo token
- Se o token for null ou vazio, o método retorna sem enviar e sem chamar o callback
- Token já confirmado para o mesmo usuário, ou para o aparelho anônimo quando não há usuário identificado, não gera novo cadastro: reabrir o app não gera outro `assinou-mobile-push` no perfil. Se a confirmação tem até 7 dias, nada é enviado e o callback vem com `SENT`; com mais de 7 dias (ou data no futuro, quando o relógio do aparelho voltou), sai como ping e renova a data. Token novo, outro usuário, o primeiro login depois do cadastro anônimo ou login depois do `logout` saem como cadastro
- A cada `init` e a cada volta do app ao primeiro plano (quando a primeira activity fica visível), se o último token registrado está confirmado para o usuário atual (ou para o aparelho anônimo, sem usuário identificado) há mais de 7 dias (ou com data no futuro, quando o relógio do aparelho voltou), a SDK o renova com um ping, sem novo cadastro. O ping que falha não vai para a fila: sai de novo no próximo `init` ou volta ao primeiro plano. `logout`, `unregisterDevice` do token confirmado e a troca de credencial apagam a confirmação, e não há ping até o próximo cadastro. Confirmação gravada por versão anterior, sem data, conta como vencida: sai um ping na primeira abertura depois da atualização
- Se o cadastro falhar com o identify do usuário já aceito, o token sai de novo nas passadas da fila offline, inclusive quando a rede volta, sem precisar de novo login

---

### unregisterDevice

**Descrição**: Remove o registro de um token FCM para parar de receber push notifications.

**Assinatura**:
```kotlin
fun unregisterDevice(token: String?, callback: ((DitoOperationStatus?, Throwable?) -> Unit)? = null)
```

**Parâmetros**:
| Nome | Tipo | Obrigatório | Descrição |
|------|------|-------------|-----------|
| token | String? | Sim | Token FCM do dispositivo a ser removido |
| callback | ((DitoOperationStatus?, Throwable?) -> Unit)? | Não | Chamado depois do envio: `SENT` ou o erro, sem reenvio |

**Retorno**: Nenhum

**Possíveis Erros**: Nenhum. Se o token for null ou vazio, o método retorna sem enviar e **sem chamar o callback**; quem espera o callback deve tratar esse caso antes

**Exemplo**:
```kotlin
FirebaseMessaging.getInstance().token.addOnSuccessListener { token ->
    if (!token.isNullOrEmpty()) {
        Dito.unregisterDevice(token) { _, error ->
            if (error != null) Log.e("Dito", "unregister falhou", error)
        }
    }
}
```

**Notas**:
- Use este método quando o app não deve mais receber push naquele aparelho (por exemplo, o usuário desabilitou notificações ou o app decide descadastrar no logout). Na troca de marca, ele é obrigatório (ver a ordem em [init com credencial em código](#init-com-credencial-em-código))
- Se o token for null ou vazio, o método retorna sem enviar e sem chamar o callback
- Na troca de marca, chame com a chave anterior ainda ativa e espere o callback antes do `init` com a chave nova, que fecha a SDK em uso e cancela um envio que ainda não terminou. Se o callback vier com erro, o descadastro não é reenviado. Depois do `init`, chame `identify` e [`registerDevice`](#registerdevice) de novo: este método apaga o último token guardado, e o `identify` não o reenvia sozinho. O `logout` não descadastra o token (ver o [MIGRATION.md](MIGRATION.md#limite-troca-de-marca-no-mesmo-aparelho))

---

### notificationRead

**Descrição**: Registra que uma notificação foi recebida (antes do clique).

**Assinatura**:
```kotlin
fun notificationRead(userInfo: Map<String, String>)
```

**Parâmetros**:
| Nome | Tipo | Obrigatório | Descrição |
|------|------|-------------|-----------|
| userInfo | Map<String, String> | Sim | Map contendo dados da notificação (deve conter "notification" e "reference") |

**Retorno**: Nenhum

**Possíveis Erros**: Nenhum (operações são assíncronas e executadas em background)

**Exemplo**:
```kotlin
class MyFirebaseMessagingService : FirebaseMessagingService() {
    override fun onMessageReceived(remoteMessage: RemoteMessage) {
        val data = remoteMessage.data

        val userInfo = mapOf(
            "notification" to (data["notification"] ?: ""),
            "reference" to (data["reference"] ?: ""),
            "log_id" to (data["log_id"] ?: ""),
            "notification_name" to (data["notification_name"] ?: ""),
            "user_id" to (data["user_id"] ?: "")
        )

        Dito.notificationRead(userInfo)
    }
}
```

**Notas**:
- Deve ser chamado quando uma notificação é recebida
- Funciona mesmo quando o app está em background
- O map deve conter pelo menos as chaves "notification" e "reference"

---

### notificationClick

**Descrição**: Processa o clique em uma notificação e retorna o deeplink se disponível.

**Assinatura**:
```kotlin
fun notificationClick(
    userInfo: Map<String, String>,
    callback: ((String) -> Unit)? = null
): NotificationResult
```

**Parâmetros**:
| Nome | Tipo | Obrigatório | Descrição |
|------|------|-------------|-----------|
| userInfo | Map<String, String> | Sim | Map contendo dados da notificação (deve conter "notification", "reference" e "deeplink") |
| callback | ((String) -> Unit)? | Não | Callback chamado com o deeplink |

**Retorno**: `NotificationResult` - Objeto com dados da notificação

**Possíveis Erros**: Nenhum (operações são assíncronas e executadas em background)

**Exemplo**:
```kotlin
val userInfo = mapOf(
    "notification" to "notif123",
    "reference" to "user123",
    "deeplink" to "https://app.example.com/product/123"
)

val result = Dito.notificationClick(userInfo) { deeplink ->
    // Processar deeplink
    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(deeplink))
    startActivity(intent)
}
```

**Notas**:
- Deve ser chamado quando o usuário clica em uma notificação
- O callback recebe o deeplink se disponível na notificação
- Retorna um objeto `NotificationResult` com informações da notificação
- No payload do push, o campo canônico é `link`. Se você estiver montando `userInfo` manualmente, copie `link` para `deeplink` antes de chamar `notificationClick`.

### Callback global (recomendado)

Se você está usando o fluxo padrão do SDK (notificação exibida pelo próprio SDK), você pode configurar um callback global uma única vez na inicialização:

```kotlin
val options = Options(retry = 5).apply {
    notificationClickListener = { deeplink ->
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(deeplink))
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        startActivity(intent)
    }
}

Dito.init(this, options)
```

Fluxo (alto nível):

```mermaid
sequenceDiagram
    participant User as Usuário
    participant OS as Android
    participant SDK as DitoSDK
    participant App as App

    User->>OS: Clica na notificação
    OS->>SDK: Abre NotificationOpenedActivity
    SDK->>SDK: Dito.notificationClick(userInfo)
    SDK->>App: notificationClickListener(deeplink)
```

Diagrama de componentes (visão geral):

```mermaid
graph LR
    subgraph Firebase
        FCM[Firebase Cloud Messaging]
        FCMConfig[google-services.json]
    end

    subgraph DitoSDK[Dito SDK]
        DitoCore[Dito Core]
        NotifHandler[Notification Handler]
        CallbackManager[Callback Manager]
    end

    subgraph App[Aplicação do Cliente]
        Init[Inicialização]
        Register[Registro de Token]
        Callback[Implementação de Callback]
        Nav[Sistema de Navegação]
    end

    FCMConfig --> FCM
    FCM --> NotifHandler
    Init --> DitoCore
    DitoCore --> Register
    NotifHandler --> CallbackManager
    CallbackManager --> Callback
    Callback --> Nav
```

Exemplo de navegação com handler de deeplink (opcional):

```kotlin
val options = Options(retry = 5).apply {
    notificationClickListener = { deeplink ->
        val intent = MyDeeplinkHandler.createIntent(this@MyApplication, deeplink)
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        startActivity(intent)
    }
}

Dito.init(this, options)
```

---

## 🔔 Push Notifications

Para um guia completo de configuração de Push Notifications, consulte o [guia unificado](../docs/push-notifications.md).

### 🖼️ Push rico: imagem, botões de ação e custom data

A partir da versão **3.6.0**, uma campanha pode trazer uma imagem, até dois botões de ação e
custom data. **Não é preciso configurar nada**: a SDK detecta as chaves no payload e
renderiza. Um push sem essas chaves renderiza exatamente como antes.

- A imagem é exibida com `BigPictureStyle`; se o download falhar, cai para `BigTextStyle` e
  a notificação aparece normalmente.
- Os botões viram `addAction`, no máximo dois, na ordem em que a campanha os definiu.
- O `DitoNotificationActionReceiver` **já vem declarado no manifest da SDK**. O app
  integrador não declara receiver, não adiciona permissão e não registra nada.

#### Lendo os campos no seu código

```kotlin
Dito.notificationReceivedListener = { userInfo ->
    val image = userInfo["image"] ?: ""
    val actions = Dito.parseNotificationActions(userInfo)   // List<DitoNotificationAction>
    val customData = Dito.parseNotificationCustomData(userInfo)
}
```

`actions` e `custom_data` chegam no data map como **strings JSON**; os dois helpers fazem o
parsing de forma defensiva e devolvem vazio em payload malformado, em vez de lançar.

#### Reagindo ao clique, inclusive em botão

```kotlin
Dito.notificationClickDataListener = { result ->
    if (result.actionId.isNotEmpty()) {
        Log.d("App", "botão ${result.actionId} (${result.actionLabel})")
    }
    abrirDeeplink(result.deepLink)   // já é o link do botão, quando foi um botão
}
```

`notificationClickDataListener` é disparado junto do `notificationClickListener` já
existente, que continua recebendo só o deeplink. O tracking é automático: o toque em botão
emite `click-notification` com `action_id` e `action_label` na custom data do evento — não é
um evento novo, então o CTR soma corpo e botão.

Apps que preferirem observar o broadcast diretamente podem declarar o mesmo `intent-filter`
(`br.com.dito.ditosdk.notification.NOTIFICATION_ACTION_CLICK`); ele é restrito ao próprio
pacote via `setPackage`.

#### O SDK não abre link nenhum

Vale para os dois toques, corpo e botão, e vale igual no iOS: **o SDK não abre o deeplink, não
abre o link do botão e não abre URL externa.** Um `https://` num botão não vai para o
navegador sozinho. O que o SDK faz é abrir o app — o `contentIntent` que você configurou, ou a
launch activity — e entregar o toque inteiro como extras desse Intent. Quem roteia é o app.

Por isso existem dois caminhos, e você escolhe um:

| Caminho | Quando usar |
|---|---|
| `notificationClickDataListener` | O normal. Recebe o `NotificationResult` completo assim que o toque acontece |
| Extras do Intent | Quando o roteamento vive na sua Activity, e não num listener global |

```kotlin
// onCreate / onNewIntent da activity que o push abre
val deeplink = intent.getStringExtra(Dito.DITO_DEEP_LINK) ?: ""
val actionId = intent.getStringExtra(Dito.DITO_ACTION_ID) ?: ""   // "" = toque no corpo
if (deeplink.isNotEmpty()) {
    if (actionId.isNotEmpty()) Log.d("App", "veio do botão $actionId")
    rotear(deeplink)   // abrir no navegador, navegar interno — decisão sua
}
```

O Intent carrega o toque completo, não só o deeplink:

| Extra | Conteúdo |
|---|---|
| `Dito.DITO_DEEP_LINK` | Link do toque. Num toque em botão, é o link **daquele** botão |
| `Dito.DITO_ACTION_ID` | Id do botão, ou `""` quando o toque foi no corpo |
| `Dito.DITO_ACTION_LABEL` | Rótulo do botão, ou `""` |
| `Dito.DITO_CUSTOM_DATA` | Custom data da campanha, como string JSON |
| `Dito.DITO_NOTIFICATION_ID` / `DITO_NOTIFICATION_REFERENCE` / `DITO_USER_ID` | Identificação da notificação |

#### API nova

| Membro | Descrição |
|---|---|
| `DitoNotificationAction` | Botão: `id`, `label`, `link` |
| `Dito.notificationClickDataListener` | Clique com `NotificationResult` completo |
| `Dito.parseNotificationActions(userInfo)` | Decodifica `actions` do data map |
| `Dito.parseNotificationCustomData(userInfo)` | Decodifica `custom_data` do data map |
| `NotificationResult.actionId` / `.actionLabel` / `.customData` | Contexto do clique |
| `NotificationResult.userId` / `.logId` / `.notificationName` | `user_id`, `log_id` e `notification_name` do push clicado; vazios quando o push não traz (a partir da 3.10.0) |
| `Dito.DITO_ACTION_ID` / `.DITO_ACTION_LABEL` / `.DITO_CUSTOM_DATA` | Extras do Intent que abre o app |
| `DitoNotificationInfo.image` / `.customData` | Campos ricos persistidos na inbox |

#### Quando o botão não aparece

A renderização depende do modo de entrega configurado para o brand no backend
(`firebase_notification_type`), não do app:

| Modo | Imagem | Botões | Custom data |
|---|---|---|---|
| `DATA` | ✅ | ✅ | ✅ |
| default | ✅ | ⚠️ só com o app em foreground | ✅ |
| `NOTIFICATION` | ✅ (renderizada pelo sistema) | ❌ | ❌ |

No modo default o bloco `notification` presente no payload faz o FCM exibir a notificação
sozinho quando o app está em background — o `onMessageReceived` nem é chamado, então a SDK
não tem como adicionar os botões. No modo `NOTIFICATION` o data map é removido do payload,
então nem custom data chega. Nos dois casos não há nada a corrigir no app.

### ⚠️ Integração com Múltiplos Serviços

Se você precisa integrar com **OneSignal, Braze, ou outros SDKs de notificação**, consulte o guia:
📖 **[Integração com Múltiplos Serviços de Notificação](docs/MULTIPLE_NOTIFICATION_SERVICES.md)**

O Android permite apenas UM `FirebaseMessagingService` por app. O guia acima mostra como criar um serviço delegador que funciona com múltiplos SDKs simultaneamente.

### Push com o app aberto sem interromper (`silent`)

`DitoNotificationHandler.handleNotification(remoteMessage, silent = true)` exibe a
notificação só na central, sem som, vibração nem heads-up. Serve ao app que não quer
interromper quem está com ele aberto; o padrão é `silent = false`, que exibe como sempre:

```kotlin
private val ditoHandler by lazy { DitoNotificationHandler(applicationContext) }

override fun onMessageReceived(remoteMessage: RemoteMessage) {
    if (ditoHandler.canHandle(remoteMessage)) {
        ditoHandler.handleNotification(remoteMessage, silent = appEmPrimeiroPlano())
        return
    }
    super.onMessageReceived(remoteMessage)
}
```

O `appEmPrimeiroPlano()` é do app: a SDK não sabe se o app está aberto. O `canHandle` só
aceita `channel` exatamente igual a `"DITO"`.

### Customização de Notificações com `DitoNotificationOptions` (recomendado)

A partir da versão 4.0.0, use `Dito.setNotificationOptions(DitoNotificationOptions(...))` para personalizar as notificações push. Pode ser chamado a qualquer momento após o `Dito.init()`.

```kotlin
import android.graphics.Color
import br.com.dito.ditosdk.Dito
import br.com.dito.ditosdk.notification.DitoNotificationOptions

Dito.setNotificationOptions(
    DitoNotificationOptions(
        smallIconResId = R.drawable.ic_notification,
        soundResourceName = "my_sound",
        accentColor = Color.parseColor("#FF5722"),
    )
)
```

| Parâmetro | Tipo | Descrição |
|-----------|------|-----------|
| `smallIconResId` | `Int?` | Recurso drawable monocromático para o ícone da notificação |
| `soundResourceName` | `String?` | Nome do arquivo de som em `res/raw/` (sem extensão) |
| `accentColor` | `Int?` | Cor de destaque da notificação (use `Color.parseColor(...)`) |

> **Depreciado**: `Options.iconNotification` foi depreciado. Substitua por `DitoNotificationOptions(smallIconResId = ...)`.

### Configuração Básica

1. Configure o Firebase no seu projeto

2. Configure o ícone de notificação:

O SDK usa o seguinte fallback para o ícone de notificação:
- `DitoNotificationOptions.smallIconResId` (se configurado via `setNotificationOptions`)
- `applicationInfo.icon` (ícone do app)
- `android.R.drawable.ic_dialog_info` (ícone padrão do Android)

**Nota**: O ícone deve ser um drawable monocromático (branco com transparência) seguindo as [diretrizes do Android](https://developer.android.com/develop/ui/views/notifications/badges#design_guidelines).

3. Crie um `FirebaseMessagingService`:

```kotlin
import br.com.dito.ditosdk.Dito
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage

class MyFirebaseMessagingService : FirebaseMessagingService() {
    override fun onMessageReceived(remoteMessage: RemoteMessage) {
        val data = remoteMessage.data

        val userInfo = mapOf(
            "notification" to (data["notification"] ?: ""),
            "reference" to (data["reference"] ?: ""),
            "log_id" to (data["log_id"] ?: ""),
            "notification_name" to (data["notification_name"] ?: ""),
            "user_id" to (data["user_id"] ?: "")
        )

        Dito.notificationRead(userInfo)

        // Processar notificação normalmente
        // ...
    }
}
```

4. Registre o serviço no `AndroidManifest.xml`:

```xml
<service
    android:name=".MyFirebaseMessagingService"
    android:exported="false">
    <intent-filter>
        <action android:name="com.google.firebase.MESSAGING_EVENT" />
    </intent-filter>
</service>
```

## ⚠️ Tratamento de Erros

### Erros de Inicialização

**Erro**: `RuntimeException: É preciso configurar API_KEY no AndroidManifest.`

**Causa**: `Dito.init(context, options)` sem `br.com.dito.API_KEY` no `AndroidManifest.xml` e sem chave móvel gravada por um `init` em código anterior.

**Solução**: Adicione as credenciais no `AndroidManifest.xml` (a `API_SECRET` só no modo legado) ou inicialize com a credencial em código:

```xml
<meta-data
    android:name="br.com.dito.API_KEY"
    android:value="sua-api-key" />
<meta-data
    android:name="br.com.dito.API_SECRET"
    android:value="seu-api-secret" />
```

### Erros Comuns

**Erro: Eventos não aparecem no painel Dito**

**Checklist**:
1. ✅ `API_KEY` (e `API_SECRET`, no modo legado) corretos no AndroidManifest.xml ou no `Dito.init` em código
2. ✅ SDK inicializado (`Dito.init()`) antes de usar outros métodos
3. ✅ Usuário identificado ANTES de rastrear: `Dito.identify(id, name, email, customData)`
4. ✅ Conexão com internet (ou aguardar sincronização offline)

```kotlin
// ❌ ERRADO - evento antes da identificação
Dito.track(action = "purchase", data = mapOf("product" to "item123"))
Dito.identify(id = userId, name = "John", email = "john@example.com")

// ✅ CORRETO - identifique primeiro
Dito.identify(id = userId, name = "John", email = "john@example.com")
Dito.track(action = "purchase", data = mapOf("product" to "item123"))
```

## 🐛 Troubleshooting

### Problemas de Build

**Erro**: "Could not find br.com.dito:ditosdk:<VERSAO>"

**Solução**:

- Verifique se `mavenCentral()` está configurado no `settings.gradle.kts`
- Confirme se a versão informada existe no Maven Central
- Force o refresh das dependências: `./gradlew --refresh-dependencies`

### Problemas de Notificações

**Erro: "Invalid notification (no valid small icon)"**

**Causa**: O SDK não conseguiu encontrar um ícone válido para a notificação.

**Solução**: Configure um ícone de notificação nas opções do SDK:

```kotlin
val options = Options(retry = 5)
options.iconNotification = R.drawable.ic_notification
Dito.init(this, options)
```

Se você não configurar um ícone customizado, o SDK usará o ícone do aplicativo ou um ícone padrão do Android como fallback.

**Notificações não são recebidas**

**Checklist**:
1. ✅ Firebase configurado (`google-services.json` adicionado)
2. ✅ `FirebaseMessagingService` registrado no `AndroidManifest.xml`
3. ✅ Token FCM registrado (`Dito.registerDevice(token)`)
4. ✅ Permissões de notificação solicitadas — `POST_NOTIFICATIONS` é **obrigatória no
   Android 13+**, e sem ela nada aparece, o que parece defeito de payload
5. ✅ Ícone de notificação configurado (opcional mas recomendado)
6. ✅ O payload traz `channel=DITO` — sem essa chave a SDK ignora a mensagem em
   silêncio (`DitoNotificationHandler.canHandle`)

**O clique não é registrado quando o app está encerrado**

Se o app inicializa por código (Flutter, React Native) no modo chave móvel, confirme que
ele rodou o `Dito.init(context, apiKey)` pelo menos uma vez desde a instalação e não
chamou `Dito.clearStoredCredential` depois, ou declare a `br.com.dito.API_KEY` no manifest
mesclado. No modo legado (`apiKey` + `apiSecret` em código), só a chave no manifest
resolve. Ver o aviso em [Configure o AndroidManifest.xml](#1-configure-o-androidmanifestxml).

### Inspecionar o payload que chegou

Com `Options.debug = true`, cada push produz **uma linha** no logcat com o prefixo
estável `DITO_PUSH_PAYLOAD`, e o `NotificationDisplayHelper` produz um
`DITO_PUSH_DISPLAY` dizendo o que conseguiu desenhar:

```bash
adb logcat -v time > /tmp/push.log     # capture tudo e filtre depois
grep -E "DITO_PUSH_PAYLOAD|DITO_PUSH_DISPLAY|E/AndroidRuntime" /tmp/push.log
```

Filtrar no pipe do `logcat` esconde crash e ANR, que é exatamente o que se precisa ver
quando algo falha. O formato é `key=value` com `data={...}` — **não** é JSON.

`DITO_PUSH_DISPLAY` é o que separa "processei o payload" de "consegui desenhar":
traz `image_downloaded`, `actions_count`, os labels de cada botão e o `custom_data`.

A evidência **autoritativa** do que a SDK construiu é o registro do
`NotificationManager`, não a árvore de UI:

```bash
adb shell dumpsys notification --noredact
# no bloco do seu package: android.title, android.text, android.template,
# android.pictureIcon e a lista actions={...}
```

Duas leituras que enganam e **não** são defeito: `android.picture=null` é normal — a
imagem grande fica em `android.pictureIcon` — e `android.largeIcon` aparece reduzido
porque o sistema redimensiona.

> **Identidade e credencial saem como `<redacted>`.** O logcat entra em bug report e
> em captura de suporte, então o dump redige `user_id`, `identifier`, `reference`,
> `token`, `api_key`, `api_secret` e `signature`. A credencial está na lista porque o
> channel-sender a envia **dentro do payload do push**.
>
> Campo que chegou **vazio** continua visível: "esta chave veio vazia" é normalmente o
> sinal que se está procurando.

## 💡 Exemplos Completos

### Exemplo Básico

```kotlin
import br.com.dito.ditosdk.Dito
import br.com.dito.ditosdk.Options
import android.app.Application

class MyApplication : Application() {
    override fun onCreate() {
        super.onCreate()

        val options = Options(retry = 5)
        options.debug = true

        Dito.init(this, options)
    }
}

// Identificar usuário após login
fun userDidLogin(userId: String, name: String, email: String) {
    Dito.identify(
        id = userId,
        name = name,
        email = email,
        customData = mapOf("source" to "android_app")
    )
}

// Rastrear evento de compra
fun userDidPurchase(productId: String, price: Double) {
    Dito.track(
        action = "purchase",
        data = mapOf(
            "product_id" to productId,
            "price" to price,
            "currency" to "BRL"
        )
    )
}
```

## 📄 Licença

Este projeto está licenciado sob uma licença proprietária. Veja [LICENSE](../LICENSE) para detalhes completos dos termos de licenciamento.

**Resumo dos Termos:**
- ✅ Permite uso das SDKs em aplicações comerciais
- ✅ Permite uso em aplicações próprias dos clientes
- ❌ Proíbe modificação do código fonte
- ❌ Proíbe cópia e redistribuição do código

## 🧭 Playbooks

Roteiros de execução com fases e gates, escritos para serem operados por um agente LLM
com acesso a shell e ao aparelho:

- **[Integração assistida](../playbook/playbook-integracao.md)** — instala e configura a SDK num projeto: detecta a plataforma, entrevista, propõe um plano em fases e só depois aplica. A Fase 4 valida a credencial no **manifest mesclado**, que é onde o `${DITO_API_KEY}` não resolvido passa despercebido.
- **[Teste de push local](../playbook/run-local-test.md)** — payload sintético injetado no app, sem depender do painel.
- **[Teste de push em produção](../playbook/run-prod-test.md)** — push real disparado do painel, com reconciliação aparelho ↔ painel.

## 🔗 Links Úteis

- 🌐 [Website Dito](https://www.dito.com.br)
- 📚 [Documentação Dito](https://developers.dito.com.br)
- 🔥 [Firebase Android Documentation](https://firebase.google.com/docs/android/setup)
- 🔔 [Firebase Cloud Messaging Android](https://firebase.google.com/docs/cloud-messaging/android/client)
- 📖 [Kotlin Documentation](https://kotlinlang.org/docs/home.html)
- 📦 [Gradle Documentation](https://docs.gradle.org/)
