# Dito SDK React Native Plugin

Plugin React Native oficial da Dito para integração com o CRM Dito, fornecendo APIs unificadas para iOS e Android.

## 📋 Visão Geral

O **Dito SDK React Native Plugin** é a biblioteca oficial da Dito para aplicações React Native, permitindo que você integre seu app com a plataforma de CRM e Marketing Automation da Dito.

Com o Dito SDK React Native Plugin você pode:

- 🔐 **Identificar usuários** e sincronizar seus dados com a plataforma
- 📊 **Rastrear eventos** e comportamentos dos usuários
- 🔔 **Gerenciar notificações push** via Firebase Cloud Messaging
- 💾 **Gerenciar dados offline** automaticamente

## 📱 Requisitos

| Requisito        | Versão Mínima |
| ---------------- | ------------- |
| React Native     | 0.76.0+       |
| React            | 18.0.0+       |
| TypeScript       | 5.0+          |
| Node.js          | 16+           |
| iOS              | 16.0+         |
| Android API      | 26+           |

## 📦 Instalação

### Via npm

```bash
npm install @ditointernet/dito-sdk
```

### Via yarn

```bash
yarn add @ditointernet/dito-sdk
```

### Linking Nativo

O plugin requer linking nativo. Siga as instruções de configuração para [iOS](../ios/README.md) e [Android](../android/README.md).

```bash
npm install @ditointernet/dito-sdk
# ou
yarn add @ditointernet/dito-sdk
```

**Nota para iOS**: o `pod install` instala o plugin, e o plugin pede o SDK iOS (`DitoSDK`) ao Swift Package Manager, a partir da 3.8.1 e até a próxima major. O app não precisa declarar o `DitoSDK` no `Podfile`.

### Migrando da 1.x para a 2.0

- **React Native 0.76+.** O `peerDependencies` passou de `>=0.72` para `>=0.76`, o mínimo que o Android já exigia na 1.x.
- **iOS com o SDK 3.8+.** O plugin pede o `DitoSDK` ao Swift Package Manager, a partir da 3.8.1. Se o seu `Podfile` declarava `pod 'DitoSDK'` à mão, remova a linha. Depois, rode `pod install` de novo.
- **O lado iOS do plugin passa a ser incluído no app.** Na 1.x o autolinking não achava o podspec do plugin, então os métodos nativos não existiam no iOS. Se o seu app chamava o plugin só no Android por causa disso, as chamadas no iOS agora funcionam.
- **Sem `identify`, o iOS também envia token e eventos como aparelho anônimo,** como o Android já fazia.
- **`unregisterDeviceToken` no iOS espera o envio,** como no Android: a Promise só resolve depois que o SDK processa o descadastro. Sem rede ela resolve do mesmo jeito, porque o SDK iOS guarda o descadastro para reenvio.
- A assinatura da API em JavaScript não mudou.

## ⚙️ Configuração Inicial

### 1. Configure as plataformas nativas

#### iOS

Execute `pod install` no diretório `ios/` do seu projeto React Native:

```bash
cd ios
pod install
cd ..
```

O plugin pede o SDK iOS (`DitoSDK`) ao Swift Package Manager com o `spm_dependency` do React Native, a partir da 3.8.1 e até a próxima major. O `pod install` resolve o pacote direto do repositório [`ditointernet/sdk-mobile`](https://github.com/ditointernet/sdk-mobile), sem passar pelo trunk do CocoaPods, que ficou somente leitura em 02/12/2026 com a 3.7.0. Não é preciso mudar o `Podfile` nem usar `use_frameworks!`.

Requisitos do iOS:

- React Native 0.76+ (o `spm_dependency`, que o plugin usa para pedir o pacote, existe a partir do 0.75)
- iOS 16.0 ou maior como mínimo do app: `platform :ios, '16.0'` no `Podfile` e o deployment target do target do app no Xcode (o template do React Native vem com 15.1)
- Xcode 16+

Para mais detalhes do SDK nativo, consulte o [iOS README](../ios/README.md).

> **Ainda no React Native 0.72–0.74?** Fora do suportado, mas há um caminho: sem `spm_dependency`, o plugin pede o `DitoSDK` 3.8.1+ ao CocoaPods, e o trunk não tem essa versão. Declare os pods pelo git no `Podfile` do app, com `use_frameworks! :linkage => :static` (sem frameworks o pod `DitoSDK` não compila, [NOT-5840](https://ditointernet.atlassian.net/browse/NOT-5840)). Sem essas linhas, o `pod install` falha dizendo que nenhuma versão do `DitoSDK` satisfaz `>= 3.8.1, < 4.0`.
>
> ```ruby
> pod 'DitoSDK', :git => 'https://github.com/ditointernet/sdk-mobile.git', :tag => 'ios-v3.8.1'
> pod 'DitoSDKNotificationService', :git => 'https://github.com/ditointernet/sdk-mobile.git', :tag => 'ios-v3.8.1'
> ```
>
> Esse caminho não é testado no CI e exige trocar a tag à mão a cada versão do SDK iOS.

#### Android

O plugin depende do artefato `br.com.dito:ditosdk` publicado no Maven Central, com versão fixada; o autolinking resolve tudo, sem passo extra no Gradle. Mínimo real no Android:

- React Native 0.76+ (a SDK nativa é compilada com Kotlin 2.0 e compileSdk 35; versões anteriores do RN não compilam com ela)
- Kotlin 2.0.21+ no app: a SDK traz `kotlin-stdlib` 2.1, que o Kotlin 1.9 não lê. O template do RN 0.77+ já vem assim; no RN 0.76, em `android/build.gradle`, use `kotlinVersion = "2.0.21"` e `classpath("org.jetbrains.kotlin:kotlin-gradle-plugin:$kotlinVersion")` (sem versão, o plugin fica no 1.9 que o RN 0.76 traz)
- `minSdkVersion = 26` em `android/build.gradle` do app (o template do RN 0.76 vem com 24)

Para configurar credenciais e push, siga o [Android README](../android/README.md).

A credencial gravada pelo `initialize`, o `userId`, o `logId` e o `notificationName` no clique e o `silent` do `DitoNotificationHandler` precisam da SDK Android a partir da 3.10.0. A versão que a bridge fixa (`DITO_ANDROID_SDK_VERSION` em `android/build.gradle` deste pacote) sobe junto com cada release da SDK Android. Para testar uma versão da SDK Android ainda não publicada, use a SDK local (seção abaixo).

Quando o push chega ou é tocado com o app fechado, o Android abre um processo novo em que o JavaScript ainda não rodou. Nesse processo a SDK nativa usa a credencial do `AndroidManifest.xml`, se houver. Sem ela, usa a chave móvel gravada no aparelho pelo último `DitoSdk.initialize()`, mas só se esse `initialize` foi no modo chave móvel (sem `apiSecret`). No modo legado (`apiKey` + `apiSecret`), nada que autentique é gravado, e o push com app fechado só é registrado com a credencial no manifesto.

Por isso, com a chave móvel, declarar a credencial no manifesto é opcional: sem ela, o push com app fechado só é registrado depois que o app rodou o `initialize` pelo menos uma vez nesta instalação (ver [Configure o AndroidManifest.xml](../android/README.md#1-configure-o-androidmanifestxml)). Se declarar, use a mesma credencial passada ao `initialize`, porque o manifesto tem prioridade. Com a chave móvel, declare só a `API_KEY`, sem a `API_SECRET`:

```xml
<application>
    <meta-data
        android:name="br.com.dito.API_KEY"
        android:value="your-mobile-key" />
</application>
```

Com `apiKey` + `apiSecret` (modo legado), declare também `br.com.dito.API_SECRET` com o secret; nesse modo o manifesto é o único caminho para o push com app fechado.

##### Expo com CNG (`expo prebuild`)

A SDK ainda não traz config plugin. Em projetos Expo com CNG, `android/` é gerado a cada `prebuild`, então o serviço de push e o manifesto (ver [Android](#android-1), logo após Tratamento de Erros) e o `MainApplication` (ver [O clique que abriu o app](#o-clique-que-abriu-o-app)) precisam de um config plugin do próprio app, senão somem no próximo `prebuild --clean`. Exemplo com `@react-native-firebase/messaging`, com o serviço Kotlin versionado em `plugins/with-dito-sdk/MyFirebaseMessagingService.kt`:

```javascript
// plugins/with-dito-sdk/index.js
const { AndroidConfig, withAndroidManifest, withDangerousMod, withMainApplication } = require('expo/config-plugins');
const fs = require('fs');
const path = require('path');

const RN_FIREBASE_SERVICE = 'io.invertase.firebase.messaging.ReactNativeFirebaseMessagingService';
const DITO_SERVICE = '.MyFirebaseMessagingService';

const withDitoManifest = (config) =>
  withAndroidManifest(config, (manifestConfig) => {
    const manifest = AndroidConfig.Manifest.ensureToolsAvailable(manifestConfig.modResults);
    const application = AndroidConfig.Manifest.getMainApplicationOrThrow(manifest);

    application.service = [
      ...(application.service ?? []).filter((service) => ![RN_FIREBASE_SERVICE, DITO_SERVICE].includes(service.$['android:name'])),
      { $: { 'android:name': RN_FIREBASE_SERVICE, 'tools:node': 'remove' } },
      {
        $: { 'android:name': DITO_SERVICE, 'android:exported': 'false' },
        'intent-filter': [{ action: [{ $: { 'android:name': 'com.google.firebase.MESSAGING_EVENT' } }] }],
      },
    ];

    manifestConfig.modResults = manifest;
    return manifestConfig;
  });

const withDitoMainApplication = (config) =>
  withMainApplication(config, (mainApplicationConfig) => {
    const { contents } = mainApplicationConfig.modResults;
    if (contents.includes('installNotificationClickListener')) return mainApplicationConfig;

    const importAnchor = /^(import com\.facebook\.react\.PackageList)/m;
    const onCreateAnchor = /(ApplicationLifecycleDispatcher\.onApplicationCreate\(this\))/;
    if (!importAnchor.test(contents) || !onCreateAnchor.test(contents)) {
      throw new Error('with-dito-sdk: o MainApplication gerado mudou de formato; ajuste os regex do plugin.');
    }

    mainApplicationConfig.modResults.contents = contents
      .replace(importAnchor, 'import br.com.dito.DitoSdkModule\n$1')
      .replace(onCreateAnchor, '$1\n    DitoSdkModule.installNotificationClickListener(this)');
    return mainApplicationConfig;
  });

const withDitoService = (config) =>
  withDangerousMod(config, [
    'android',
    async (dangerousConfig) => {
      const androidPackage = AndroidConfig.Package.getPackage(dangerousConfig);
      const { platformProjectRoot, projectRoot } = dangerousConfig.modRequest;
      const directory = path.join(platformProjectRoot, 'app/src/main/java', ...androidPackage.split('.'));
      const source = await fs.promises.readFile(path.join(projectRoot, 'plugins/with-dito-sdk/MyFirebaseMessagingService.kt'), 'utf8');

      await fs.promises.mkdir(directory, { recursive: true });
      await fs.promises.writeFile(path.join(directory, 'MyFirebaseMessagingService.kt'), source.replace(/^package .*$/m, `package ${androidPackage}`));

      return dangerousConfig;
    },
  ]);

module.exports = (config) => withDitoService(withDitoMainApplication(withDitoManifest(config)));
```

Registre o plugin em `app.json` (ou `app.config.js`) e gere de novo o projeto nativo:

```json
{
  "expo": {
    "plugins": ["@react-native-firebase/app", "@react-native-firebase/messaging", "./plugins/with-dito-sdk"]
  }
}
```

```bash
npx expo prebuild --platform android --clean
```

O plugin precisa ser em JavaScript (CommonJS): o Expo não transpila TypeScript de plugin referenciado por caminho. Se declarar a credencial no manifesto, acrescente o `meta-data` de `br.com.dito.API_KEY` no mesmo `withAndroidManifest`. O `minSdkVersion` 26 entra pelo `expo-build-properties` (`"android": { "minSdkVersion": 26 }`).

##### Testar com a SDK Android local (antes de um release)

1. `cd android && VERSION_NAME=99.0.0-local ./gradlew :dito-sdk:publishReleasePublicationToMavenLocal`
2. `touch react-native/android/.use_local_dito_android_sdk` (no pacote que o app usa; se instalou pelo npm, em `node_modules/@ditointernet/dito-sdk/android/`)
3. `export DITO_ANDROID_SDK_VERSION=99.0.0-local` antes de compilar o app

Com o marcador, `br.com.dito` só é resolvido do `mavenLocal()`; use uma versão que não exista no Maven Central para não confundir artefatos. Sem o marcador, a SDK vem de google()/mavenCentral(). O default de `DITO_ANDROID_SDK_VERSION` tem de ser a versão de `android/dito-sdk/build.gradle.kts` (`scripts/check-version-pins.sh` reprova o contrário).

### 2. Inicialize o SDK

```typescript
import DitoSdk from '@ditointernet/dito-sdk';

try {
  await DitoSdk.initialize({ apiKey: 'your-mobile-key' });
  console.log('SDK initialized successfully');
} catch (error) {
  console.error('Failed to initialize:', error.message);
}
```

## 📖 Métodos Disponíveis

### initialize

**Descrição**: Inicializa o Dito SDK com as credenciais fornecidas. Este método deve ser chamado antes de usar qualquer outro método do SDK.

**Assinatura**:
```typescript
static async initialize(options: {
  apiKey: string;
  apiSecret?: string;
}): Promise<void>
```

**Parâmetros**:
| Nome | Tipo | Obrigatório | Descrição |
|------|------|-------------|-----------|
| apiKey | string | Sim | Chave móvel fornecida pela Dito ou, no modo legado, a chave API |
| apiSecret | string | Não | Só no modo legado: segredo API fornecido pela Dito. Omita para usar a chave móvel |

**Retorno**: `Promise<void>`

**Possíveis Erros**:
- `DitoError` com código `INVALID_PARAMETERS`: Se `apiKey` for null ou vazio, ou se `apiSecret` for informado vazio
- `DitoError` com código `INITIALIZATION_FAILED`: Se a inicialização falhar
- `DitoError` com código `INVALID_CREDENTIALS`: Se as credenciais forem inválidas

**Modo chave móvel**: sem `apiSecret` (omitido ou `undefined`), a `apiKey` vai como chave móvel (`X-Api-Key`) junto com o identificador do app, nas duas plataformas. No Android a SDK usa o package name do app, o mesmo modo do manifesto só com `API_KEY`. No iOS a bridge chama `Dito.configure(apiKey:bundleId:)` com o bundle id do app (`Bundle.main.bundleIdentifier`).

```typescript
try {
  await DitoSdk.initialize({ apiKey: 'your-mobile-key' });
} catch (error) {
  console.error('Failed to initialize:', error.message);
}
```

**Modo legado** (`apiKey` + `apiSecret`): com `apiSecret`, o comportamento é o de sempre (`apiKey` + assinatura SHA1 do secret).

```typescript
// modo legado
await DitoSdk.initialize({
  apiKey: 'your-api-key',
  apiSecret: 'your-api-secret',
});
```

Atenção: um `apiSecret` `undefined` não dá erro, ele faz o initialize entrar no modo chave móvel sem avisar. Se o seu app monta o `apiSecret` a partir de uma variável de ambiente e ela faltar no build, é isso que acontece. Quem usa o modo legado deve conferir que o `apiSecret` existe antes de chamar o initialize. Já `apiSecret: ''` (string vazia) é rejeitado com `INVALID_PARAMETERS` antes de chegar ao nativo.

No iOS, depois de um `initialize` só com a chave, um `initialize` com chave e secret na mesma execução continua enviando com a chave anterior. Para trocar de modo, reinicie o app.

**Notas**:
- Chame uma vez ao abrir o app; chame de novo só para trocar de marca (ver [unregisterDeviceToken](#unregisterdevicetoken))
- Deve ser chamado antes de qualquer outro método do SDK

---

### identify

**Descrição**: Identifica um usuário no CRM Dito.

**Assinatura**:
```typescript
static async identify(options: {
  id: string;
  name?: string;
  email?: string;
  customData?: Record<string, any>;
}): Promise<void>
```

**Parâmetros**:
| Nome | Tipo | Obrigatório | Descrição |
|------|------|-------------|-----------|
| id | string | Sim | Identificador único do usuário |
| name | string? | Não | Nome do usuário |
| email | string? | Não | Email do usuário (deve ser válido se fornecido) |
| customData | Record<string, any>? | Não | Dados customizados adicionais |

**Retorno**: `Promise<void>`

**Possíveis Erros**:
- `DitoError` com código `NOT_INITIALIZED`: Se o SDK não foi inicializado
- `DitoError` com código `INVALID_PARAMETERS`: Se `id` for null ou vazio, ou se `email` for inválido

**Exemplo**:
```typescript
try {
  await DitoSdk.identify({
    id: 'user123',
    name: 'John Doe',
    email: 'john@example.com',
    customData: { type: 'premium', points: 1500 },
  });
} catch (error) {
  console.error('Error:', error.message);
}
```

**Notas**:
- Sem `identify`, eventos e registro de token são enviados como aparelho anônimo (no Android, a partir do SDK nativo 3.9; no iOS, a partir do SDK nativo 3.8); depois do `identify`, vão com o usuário
- O email é opcional, mas se fornecido deve ser válido

---

### track

**Descrição**: Rastreia um evento no CRM Dito.

**Assinatura**:
```typescript
static async track(options: {
  action: string;
  data?: Record<string, any>;
}): Promise<void>
```

**Parâmetros**:
| Nome | Tipo | Obrigatório | Descrição |
|------|------|-------------|-----------|
| action | string | Sim | Nome da ação do evento |
| data | Record<string, any>? | Não | Dados adicionais do evento |

**Retorno**: `Promise<void>`

**Possíveis Erros**:
- `DitoError` com código `NOT_INITIALIZED`: Se o SDK não foi inicializado
- `DitoError` com código `INVALID_PARAMETERS`: Se `action` for null ou vazio

**Exemplo**:
```typescript
try {
  await DitoSdk.track({
    action: 'purchase',
    data: { product: 'item123', price: 99.99 },
  });
} catch (error) {
  console.error('Error:', error.message);
}
```

**Notas**:
- Sem `identify`, eventos e registro de token são enviados como aparelho anônimo (no Android, a partir do SDK nativo 3.9; no iOS, a partir do SDK nativo 3.8); depois do `identify`, vão com o usuário
- Dados são sincronizados automaticamente em background

---

### registerDeviceToken

**Descrição**: Registra um token de dispositivo para receber push notifications.

**Assinatura**:
```typescript
static async registerDeviceToken(token: string): Promise<void>
```

**Parâmetros**:
| Nome | Tipo | Obrigatório | Descrição |
|------|------|-------------|-----------|
| token | string | Sim | Token FCM do dispositivo |

**Retorno**: `Promise<void>`

**Possíveis Erros**:
- `DitoError` com código `NOT_INITIALIZED`: Se o SDK não foi inicializado
- `DitoError` com código `INVALID_PARAMETERS`: Se `token` for null ou vazio

**Exemplo**:
```typescript
import messaging from '@react-native-firebase/messaging';

const token = await messaging().getToken();
if (token) {
  await DitoSdk.registerDeviceToken(token);
}
```

**Notas**:
- Deve ser chamado após obter o token FCM do Firebase
- O token deve ser atualizado sempre que o Firebase gerar um novo token

---

### unregisterDeviceToken

**Descrição**: Remove o registro de um token de dispositivo para parar de receber push notifications.

**Assinatura**:
```typescript
static async unregisterDeviceToken(token: string): Promise<void>
```

**Parâmetros**:
| Nome | Tipo | Obrigatório | Descrição |
|------|------|-------------|-----------|
| token | string | Sim | Token FCM do dispositivo a ser removido |

**Retorno**: `Promise<void>`

**Possíveis Erros**:
- `DitoError` com código `NOT_INITIALIZED`: Se o SDK não foi inicializado
- `DitoError` com código `INVALID_PARAMETERS`: Se `token` for null ou vazio
- `DitoError` com código `NETWORK_ERROR`: no Android, se o envio do descadastro falhar

**Exemplo**:
```typescript
const token = await messaging().getToken();
if (token) {
  await DitoSdk.unregisterDeviceToken(token);
}
```

**Notas**:
- Use este método quando o app não deve mais receber push naquele aparelho (por exemplo, o usuário desabilitou notificações ou o app decide descadastrar no logout). Na troca de marca, ele é obrigatório (ver a nota **Troca de marca** logo abaixo)
- No Android, a Promise só resolve depois do envio e rejeita com `NETWORK_ERROR` se ele falhar; um descadastro que falha não é reenviado. Antes desta versão, a Promise resolvia na hora, sem esperar o envio: quem chama com `await` sem `try/catch` precisa tratar a rejeição
- No iOS, a partir da 2.0.0, a Promise também só resolve depois que o SDK processa o descadastro (antes, resolvia na hora). Sem rede, o SDK guarda o descadastro para reenvio e a Promise resolve do mesmo jeito, sem rejeitar; o reenvio sai com a chave ativa naquele momento, então, na troca de marca sem rede, o token pode continuar cadastrado na marca anterior

**Troca de marca**: a SDK não descadastra o token da marca anterior. O app faz isso sozinho, só quando a marca muda (não no logout nem na troca de usuário da mesma marca):

1. compara a chave nova com a chave anterior, que o próprio app guarda no aparelho;
2. se mudou, chama `initialize` com a chave anterior. Com o app recém-aberto, a SDK ainda não foi inicializada, e sem isso o `unregisterDeviceToken` rejeita com `NOT_INITIALIZED`;
3. chama `await DitoSdk.unregisterDeviceToken(token)` dentro de um `try/catch`: uma falha não interrompe a troca, o app só a registra. A Promise só resolve depois do envio, porque o `initialize` com outra chave muda a chave usada pela SDK: no Android ele fecha a SDK em uso e cancela um envio que ainda não terminou, e no iOS o descadastro sairia com a chave nova. Se ela rejeitar no Android (sem rede, por exemplo), o descadastro não é reenviado e o token continua cadastrado na marca anterior;
4. chama `initialize` com a chave nova e guarda essa chave no aparelho para a próxima comparação. Onde guardar fica a critério do app;
5. chama `identify` e depois `registerDeviceToken(token)` de novo. No Android, o `unregisterDeviceToken` apaga o último token guardado, então o `identify` na marca nova não o reenvia sozinho.

```typescript
if (previousApiKey && previousApiKey !== newApiKey) {
  try {
    await DitoSdk.initialize({ apiKey: previousApiKey });
    await DitoSdk.unregisterDeviceToken(token);
  } catch (error) {
    console.warn('Falha ao descadastrar o token da marca anterior', error);
  }
}
await DitoSdk.initialize({ apiKey: newApiKey });
await saveApiKey(newApiKey);
await DitoSdk.identify({ id: userId });
await DitoSdk.registerDeviceToken(token);
```

`previousApiKey` é a última chave que o app guardou e `saveApiKey` é a forma do app de guardar a nova; nenhuma das duas é da SDK.

Limite no iOS: o `await` não garante a ordem, porque a Promise resolve antes do envio e o descadastro usa a chave que estiver ativa quando é processado. Com o `initialize` da marca nova logo em seguida, ele pode sair com a chave nova, e o token continua cadastrado na marca anterior.

A bridge não expõe `logout` nem `clearStoredCredential` da SDK Android; no Android, a credencial gravada passa a ser a do novo `initialize`. Detalhes do lado Android no [MIGRATION.md](../android/MIGRATION.md#limite-troca-de-marca-no-mesmo-aparelho).

## 🔔 Push Notifications

Para um guia completo de configuração de Push Notifications, consulte o [guia unificado](../docs/push-notifications.md).

### 🖼️ Push rico: imagem, botões de ação e custom data

Uma campanha pode trazer uma imagem, até dois botões de ação e custom data. As SDKs nativas
(Android 4.1.0, iOS 3.6.0) renderizam esses campos; do lado JavaScript, o que existe hoje é
o parsing do payload:

```typescript
import messaging from '@react-native-firebase/messaging';
import { parsePushPayload, hasRichContent } from '@ditointernet/dito-sdk';

messaging().onMessage(async (message) => {
  const payload = parsePushPayload(message.data);
  if (hasRichContent(payload)) {
    console.log('imagem:', payload.image);
    payload.actions.forEach((a) => console.log(a.id, a.label, a.link));
    console.log('custom data:', payload.customData);
  }
});
```

`actions` e `custom_data` viajam como **strings JSON** dentro do data map. `parsePushPayload`
é puro TypeScript e leniente: payload malformado devolve o campo vazio em vez de lançar.

| Campo de `DitoPushPayload` | Tipo | Origem |
|---|---|---|
| `image` | `string` | `data.image` |
| `actions` | `DitoPushAction[]` | `data.actions` (máx. 2, ordem significativa) |
| `customData` | `Record<string, string>` | `data.custom_data`, variáveis já substituídas |

No iOS, imagem e botões exigem uma Notification Service Extension no app, linkando o módulo
`DitoSDKNotificationService`. Sem ela o push degrada para título e corpo — **sem erro
nenhum**, e o mesmo push continua a aparecer completo no Android. É o sintoma clássico de
extension ausente, e num app híbrido é o passo esquecido com mais frequência: a extension
roda num processo próprio, sem bridge JS, e nada disso passa pelo JavaScript.

No React Native, a extension recebe o módulo pelo Swift Package Manager, no projeto do app,
e **não** pelo `Podfile`:

1. No Xcode, crie o target: **File → New → Target… → Notification Service Extension** (ex.: `DitoNotificationServiceExtension`), com deployment target 16.0 ou maior.
2. **File → Add Package Dependencies…**, com a URL `https://github.com/ditointernet/sdk-mobile.git` e a regra **Up to Next Major Version** a partir de **3.8.1**, a mesma que o plugin usa.
3. Na tela de produtos, marque **só** `DitoSDKNotificationService` e associe-o ao target da extension. Não adicione nada ao target do app: o plugin já traz o `DitoSDK`. Nunca linke o `DitoSDK` completo na extension, porque ele usa `UIApplication` e CoreData.
4. Troque o conteúdo do `NotificationService.swift` gerado por:

   ```swift
   import DitoSDKNotificationService

   class NotificationService: DitoNotificationService {}
   ```

Não declare `pod 'DitoSDKNotificationService'` para a extension no `Podfile`. O pacote do SDK
que o plugin traz pelo Swift Package Manager já contém um módulo com esse nome, e o pod
criaria um segundo no mesmo build.

O que a classe base faz está em [`ios/README.md`](../ios/README.md#3-herdar-da-classe-base).

### 👆 Clique em notificação e em botão de ação

`onNotificationClick` é o **único** lugar onde o JavaScript consegue distinguir um toque em
botão de um toque no corpo da notificação. No Android o `PendingIntent` do botão aponta para
a Activity da própria SDK, então o `onMessageOpenedApp` do `@react-native-firebase/messaging`
não dispara para ele.

```typescript
import DitoSdk, { isActionClick } from '@ditointernet/dito-sdk';

const subscription = DitoSdk.onNotificationClick((click) => {
  if (isActionClick(click)) {
    console.log('botão', click.actionId, '→', click.deeplink);
  }
  navigate(click.deeplink);
  console.log('custom data:', click.customData);
});

// ao desmontar
subscription.remove();
```

O `deeplink` do evento já é o destino certo: num toque em botão é o link do próprio botão,
resolvido para o sistema operacional pelo backend; num toque no corpo é o deeplink da
notificação. Não é preciso escolher entre destinos.

#### O clique que abriu o app

Um toque em notificação faz cold start do app, e o clique pode chegar ao nativo antes de
existir listener em JavaScript. Nesse caso ele fica guardado e sai por
`getInitialNotificationClick()`:

```typescript
const click = await DitoSdk.getInitialNotificationClick();
if (click) {
  navigate(click.deeplink);
}
```

O nativo só guarda o clique enquanto não há listener, e o entrega uma única vez — então cada
clique chega **ou** pelo stream **ou** por aqui, nunca nos dois e nunca duas vezes. Mesma
ideia do `getInitialMessage()` das bibliotecas de Firebase.

As duas APIs podem ser chamadas antes do `initialize()`, justamente porque o clique
antecede a inicialização nesse caminho.

No Android, o cold start tem uma janela anterior a essa: se a SDK nativa processar o clique
antes de o módulo React existir, nem o buffer é alcançado. Para fechá-la, chame do
`onCreate` da sua `Application`:

```kotlin
import br.com.dito.DitoSdkModule

class MainApplication : Application(), ReactApplication {
    override fun onCreate() {
        super.onCreate()
        DitoSdkModule.installNotificationClickListener(this)
    }
}
```

| Campo de `DitoNotificationClick` | Tipo | Observação |
|---|---|---|
| `deeplink` | `string` | destino já resolvido para esta interação |
| `notificationId`, `reference` | `string` | ids da notificação |
| `logId`, `notificationName`, `userId` | `string` | vazios só quando o push não traz `log_id`, `notification_name` ou `user_id` |
| `actionId`, `actionLabel` | `string` | vazios num toque no corpo |
| `customData` | `Record<string, string>` | custom data da campanha |

### 📥 Inbox

Os pushes recebidos ficam num inbox local, com imagem e custom data, o que permite
renderizar uma campanha rica depois que a notificação do sistema já saiu da tela.

```typescript
const notifications = await DitoSdk.getNotifications();
await DitoSdk.markNotificationAsRead(notifications[0].id);
```

`receivedAt` chega como `Date` nas duas plataformas. Diferente das APIs de clique, estas
duas exigem `initialize()` antes.

### Configuração Básica

1. Configure o Firebase no seu projeto React Native
2. Instale o plugin `@react-native-firebase/messaging`:

```bash
npm install @react-native-firebase/messaging
```

3. Configure o tratamento de notificações conforme mostrado abaixo.

## ⚠️ Tratamento de Erros

O plugin fornece mensagens de erro descritivas para facilitar o debugging:

- **INITIALIZATION_FAILED**: Falha na inicialização do SDK. Verifique suas credenciais e configuração.
- **INVALID_CREDENTIALS**: Credenciais inválidas fornecidas. Verifique seu apiKey e apiSecret.
- **NOT_INITIALIZED**: Método chamado antes da inicialização. Chame `initialize()` primeiro.
- **INVALID_PARAMETERS**: Parâmetros inválidos fornecidos. Verifique a documentação do método.
- **NETWORK_ERROR**: Erro de rede durante a operação. Verifique sua conexão com a internet.

Todas as mensagens de erro incluem detalhes adicionais sobre como resolver o problema.

**Exemplo de tratamento de erros**:

```typescript
import DitoSdk, { DitoErrorCode } from '@ditointernet/dito-sdk';

try {
  await DitoSdk.initialize({ apiKey: mobileKey });
} catch (error: any) {
  switch (error.code) {
    case DitoErrorCode.INITIALIZATION_FAILED:
      console.error('Failed to initialize SDK');
      break;
    case DitoErrorCode.INVALID_CREDENTIALS:
      console.error('Invalid credentials');
      break;
    default:
      console.error('Error:', error.message);
  }
}
```

### Android

O Android entrega o push a um único serviço com `com.google.firebase.MESSAGING_EVENT`, então o app deve ter só um. Nele, use o `DitoNotificationHandler` da SDK Android, que é o caminho recomendado: ele exibe a notificação (com imagem e botões), registra o recebimento, grava o push no inbox e cuida do token novo. Com o app fechado, ele inicializa a SDK pela credencial do manifesto ou, sem ela, pela chave móvel gravada pelo último `initialize`. `handleNotification(remoteMessage, silent = true)` exibe a notificação só na central, sem som, vibração nem heads-up.

```kotlin
import br.com.dito.ditosdk.notification.DitoNotificationHandler
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage

class MyFirebaseMessagingService : FirebaseMessagingService() {
    private val ditoHandler by lazy { DitoNotificationHandler(applicationContext) }

    override fun onMessageReceived(remoteMessage: RemoteMessage) {
        if (ditoHandler.canHandle(remoteMessage)) {
            ditoHandler.handleNotification(remoteMessage)
            return
        }
        // Processar outras notificações normalmente
    }

    override fun onNewToken(token: String) {
        ditoHandler.handleNewToken(token)
    }
}
```

#### Com `@react-native-firebase/messaging`

Se o app usa `@react-native-firebase/messaging`, a biblioteca já declara o próprio serviço. Nesse caso, estenda `ReactNativeFirebaseMessagingService` em vez de `FirebaseMessagingService` e registre a sua classe no manifesto removendo a da biblioteca (`tools:node="remove"`). O `onMessageReceived` do serviço da biblioteca não faz nada (as mensagens chegam ao JavaScript por um receiver próprio dela); estender serve para manter o `onNewToken`, que avisa o JavaScript quando o token muda. Como esse receiver também entrega ao JavaScript os pushes da Dito, o `onMessage` e o `setBackgroundMessageHandler` do app devem ignorar os que têm `data.channel === "DITO"` (exemplo depois do manifesto); senão, um app que exibe notificação ali mostra o push da Dito duas vezes. O serviço fica assim:

```kotlin
import br.com.dito.ditosdk.notification.DitoNotificationHandler
import com.google.firebase.messaging.RemoteMessage
import io.invertase.firebase.messaging.ReactNativeFirebaseMessagingService

class MyFirebaseMessagingService : ReactNativeFirebaseMessagingService() {
    private val ditoHandler by lazy { DitoNotificationHandler(applicationContext) }

    override fun onMessageReceived(remoteMessage: RemoteMessage) {
        if (ditoHandler.canHandle(remoteMessage)) {
            ditoHandler.handleNotification(remoteMessage)
            return
        }
        super.onMessageReceived(remoteMessage)
    }

    override fun onNewToken(token: String) {
        super.onNewToken(token)
        ditoHandler.handleNewToken(token)
    }
}
```

```xml
<service
    android:name="io.invertase.firebase.messaging.ReactNativeFirebaseMessagingService"
    tools:node="remove" />
<service
    android:name=".MyFirebaseMessagingService"
    android:exported="false">
    <intent-filter>
        <action android:name="com.google.firebase.MESSAGING_EVENT" />
    </intent-filter>
</service>
```

No JavaScript, os dois handlers da biblioteca ignoram o push da Dito, que o `DitoNotificationHandler` já exibiu:

```typescript
import messaging, { FirebaseMessagingTypes } from '@react-native-firebase/messaging';

const isDitoPush = (message: FirebaseMessagingTypes.RemoteMessage) =>
  message.data?.channel === 'DITO';

messaging().setBackgroundMessageHandler(async (message) => {
  if (isDitoPush(message)) return;
  // tratamento do app
});

messaging().onMessage(async (message) => {
  if (isDitoPush(message)) return;
  // tratamento do app
});
```

#### Alternativa: `DitoSdkModule.handleNotification`

A bridge também tem o método estático `DitoSdkModule.handleNotification(context, remoteMessage)`, com limites:

- só registra a leitura de um push cujo payload vem aninhado na chave `data`; não exibe a notificação nem grava no inbox
- sem a SDK inicializada, ele tenta inicializar pela `API_KEY` do manifesto ou, sem ela, pela credencial gravada pelo último `initialize`; se não conseguir, retorna `false`. A credencial só é gravada no modo chave móvel: no modo legado nada que autentique é gravado, e sem o manifesto o push com app fechado não é registrado
- como `false` também é a resposta para push que não é da Dito, um push da Dito que chega antes da SDK inicializada cai no tratamento do app

```kotlin
import br.com.dito.DitoSdkModule
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage

class MyFirebaseMessagingService : FirebaseMessagingService() {
    override fun onMessageReceived(remoteMessage: RemoteMessage) {
        if (DitoSdkModule.handleNotification(this, remoteMessage)) {
            return
        }
        // Processar outras notificações normalmente
    }
}
```

### iOS

No seu `UNUserNotificationCenterDelegate`, chame os métodos estáticos:

```swift
import DitoSdkModule
import UserNotifications

extension AppDelegate: UNUserNotificationCenterDelegate {
    func userNotificationCenter(
        _ center: UNUserNotificationCenter,
        willPresent notification: UNNotification,
        withCompletionHandler completionHandler: @escaping (UNNotificationPresentationOptions) -> Void
    ) {
        let request = notification.request

        // Verifica se a notificação é do canal Dito
        if DitoSdkModule.didReceiveNotificationRequest(request, fcmToken: fcmToken) {
            // Notificação foi processada pelo Dito SDK
        }

        completionHandler([[.banner, .list, .sound, .badge]])
    }

    func userNotificationCenter(
        _ center: UNUserNotificationCenter,
        didReceive response: UNNotificationResponse,
        withCompletionHandler completionHandler: @escaping () -> Void
    ) {
        // Verifica se a notificação é do canal Dito e processa o clique.
        // A variante com `response` é a que leva ao JavaScript o `actionId` do botão tocado.
        DitoSdkModule.didReceiveNotificationClick(response: response) { deeplink in
            // Processar deeplink se necessário
            // Navegar para deeplink
        }

        completionHandler()
    }
}
```

**Importante**: As notificações são processadas apenas se o campo `channel` nos dados da notificação for `"DITO"`. Os métodos do `DitoSdkModule` (iOS e Android) aceitam qualquer caixa; o `DitoNotificationHandler.canHandle` do Android só aceita `"DITO"` exato. Caso contrário, os métodos retornam `false` e a notificação deve ser processada normalmente pelo app.

## 💡 Exemplos Completos

### Exemplo Básico

```typescript
import React, { useEffect } from 'react';
import { View, Button, Alert } from 'react-native';
import DitoSdk from '@ditointernet/dito-sdk';

export default function App() {
  useEffect(() => {
    const initSDK = async () => {
      try {
        await DitoSdk.initialize({ apiKey: 'your-mobile-key' });
      } catch (error: any) {
        Alert.alert('Error', error.message);
      }
    };

    initSDK();
  }, []);

  const handleIdentify = async () => {
    try {
      await DitoSdk.identify({
        id: 'user123',
        name: 'John Doe',
        email: 'john@example.com',
        customData: { source: 'react_native_app' },
      });
      Alert.alert('Success', 'User identified');
    } catch (error: any) {
      Alert.alert('Error', error.message);
    }
  };

  const handleTrack = async () => {
    try {
      await DitoSdk.track({
        action: 'purchase',
        data: { product_id: 'item123', price: 99.99 },
      });
      Alert.alert('Success', 'Event tracked');
    } catch (error: any) {
      Alert.alert('Error', error.message);
    }
  };

  return (
    <View>
      <Button title="Identify User" onPress={handleIdentify} />
      <Button title="Track Event" onPress={handleTrack} />
    </View>
  );
}
```

## Troubleshooting

### Push não aparece ou clique não é registrado com o app fechado (Android)

**Solução**: o processo aberto pelo push não passa pelo `DitoSdk.initialize()` do JavaScript; a SDK nativa usa a credencial do manifesto ou, sem ela, a gravada no último `initialize`. Confirme que o app rodou o `initialize` pelo menos uma vez desde a instalação, ou adicione as credenciais no `AndroidManifest.xml` do seu app, com a mesma credencial usada no `initialize` (com a chave móvel, só a `API_KEY`):

```xml
<meta-data
    android:name="br.com.dito.API_KEY"
    android:value="your-mobile-key" />
```

Com `apiKey` + `apiSecret` (modo legado), declare também `br.com.dito.API_SECRET` com o secret. Nesse modo nada que autentique fica gravado, então sem o manifesto o push com app fechado nunca é registrado.

### Erro: "Dito SDK is not initialized"

**Solução**: Certifique-se de chamar `DitoSdk.initialize()` antes de usar qualquer outro método:

```typescript
await DitoSdk.initialize({ apiKey: 'your-mobile-key' });
```

### Push notifications não são interceptadas

**Solução**:
1. Verifique se o serviço de push chama o `DitoNotificationHandler` (Android) e se o delegate chama os métodos estáticos do `DitoSdkModule` (iOS)
2. Confirme que o campo `channel` na notificação é `"DITO"`
3. Confirme que só um serviço do app recebe `com.google.firebase.MESSAGING_EVENT` (ver seção Android de push)
4. No Android, certifique-se de que o `FirebaseMessagingService` está configurado
5. No iOS, verifique se o `UNUserNotificationCenterDelegate` está implementado

### Erro: "Invalid email format"

**Solução**: Verifique se o email fornecido está no formato correto (ex: `user@example.com`). O email é opcional, então você pode passar `undefined` se não tiver um email válido.

### Performance

O SDK foi otimizado para:
- Inicialização < 100ms
- Operações (identify, track, registerDeviceToken) < 16ms

Se você estiver enfrentando problemas de performance, verifique:
- Se o SDK está sendo inicializado apenas uma vez
- Se não há múltiplas chamadas simultâneas desnecessárias

### Problemas de Build

**Android:**
- Certifique-se de que o `minSdkVersion` é pelo menos 26
- Verifique se todas as dependências estão sincronizadas

**iOS:**
- Certifique-se de que o iOS deployment target é pelo menos 16.0
- Execute `pod install` no diretório `ios/` do seu projeto React Native
- O SDK iOS vem do Swift Package Manager, pedido pelo plugin; não declare `pod 'DitoSDK'` no `Podfile`
- React Native 0.76 com Xcode 16.3 ou maior: o pod `fmt` do próprio React Native falha com `call to consteval function ... is not a constant expression`. Não é da Dito; o contorno conhecido é compilar esse pod em C++17, no `post_install` do `Podfile`:

  ```ruby
  installer.pods_project.targets.select { |t| t.name == 'fmt' }.each do |t|
    t.build_configurations.each { |c| c.build_settings['CLANG_CXX_LANGUAGE_STANDARD'] = 'c++17' }
  end
  ```

### Eventos não aparecem no painel Dito

**Checklist**:
1. ✅ SDK inicializado (`DitoSdk.initialize()`)
2. ✅ Usuário identificado antes do evento, se ele deve ir com o usuário (sem `identify`, vai como aparelho anônimo)
3. ✅ Conexão com internet (ou aguardar sincronização offline)

```typescript
// ⚠️ evento antes da identificação vai como aparelho anônimo
await DitoSdk.track({ action: 'purchase', data: { product: 'item123' } });
await DitoSdk.identify({ id: userId, name: 'John', email: 'john@example.com' });

// ✅ identifique primeiro para o evento ir com o usuário
await DitoSdk.identify({ id: userId, name: 'John', email: 'john@example.com' });
await DitoSdk.track({ action: 'purchase', data: { product: 'item123' } });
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

- **[Integração assistida](../playbook/playbook-integracao.md)** — instala e configura a SDK num projeto: detecta a plataforma, entrevista, propõe um plano em fases e só depois aplica. Trata explicitamente o que quebra em app híbrido: credencial no manifest e no `Info.plist` mesmo inicializando por código, a Notification Service Extension no iOS, e o caso Expo managed.
- **[Teste de push local](../playbook/run-local-test.md)** — payload sintético injetado no app, sem depender do painel.
- **[Teste de push em produção](../playbook/run-prod-test.md)** — push real disparado do painel, com reconciliação aparelho ↔ painel.

## 🔗 Links Úteis

- 🌐 [Website Dito](https://www.dito.com.br)
- 📚 [Documentação Dito](https://developers.dito.com.br)
- 📖 [React Native Documentation](https://reactnative.dev/docs/getting-started)
- 📘 [TypeScript Documentation](https://www.typescriptlang.org/docs/)
- 🔥 [Firebase React Native Documentation](https://rnfirebase.io/)