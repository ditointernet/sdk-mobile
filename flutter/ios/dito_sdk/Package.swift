// swift-tools-version: 5.9
// The swift-tools-version declares the minimum version of Swift required to build this package.

// Manifesto SwiftPM do plugin. Com `flutter config --enable-swift-package-manager`, o Flutter
// usa este arquivo no lugar de `../dito_sdk.podspec`, que continua valendo para quem está no
// CocoaPods. Os dois têm de declarar as mesmas fontes e o mesmo piso de iOS.
//
// Sem dependência de `FlutterFramework`: ela só existe a partir do Flutter 3.41, e o mínimo do
// plugin é o 3.38. Sem ela o Flutter injeta o framework no build, inclusive no 3.50.

import PackageDescription

let package = Package(
    name: "dito_sdk",
    platforms: [
        .iOS("16.0")
    ],
    products: [
        .library(name: "dito-sdk", targets: ["dito_sdk"])
    ],
    dependencies: [
        // O DitoSDK 3.8 (token e eventos sem login) saiu só pelo SwiftPM: o trunk do CocoaPods
        // ficou somente leitura em 2026-12-02 com a 3.7.0. O `from:` aceita qualquer 3.x a
        // partir deste piso, então versões novas do SDK chegam sem mexer aqui. O piso é a 3.8.1
        // porque na 3.8.0 o SDK não achava os próprios recursos quando vinha pelo SwiftPM: a fila
        // offline ficava desligada e o sdk_version saía errado (NOT-5760).
        //
        // O piso NÃO acompanha o release do iOS (scripts/semantic-release/bump-version.sh):
        // reescrever este arquivo a cada release do iOS geraria um release do plugin sem
        // mudança nenhuma. Suba à mão quando o plugin passar a depender de algo novo do SDK.
        // scripts/check-version-pins.sh confere em CI que o piso existe no repositório.
        .package(url: "https://github.com/ditointernet/sdk-mobile", from: "3.8.1"),
        // Faixa larga de propósito: o app tem de resolver um único firebase-ios-sdk junto com
        // o FlutterFire (firebase_messaging 15.x usa o Firebase 11, 16.x o 12, 17.x o 13).
        // Um piso maior quebraria o build dos apps que ainda estão no FlutterFire 3.
        .package(url: "https://github.com/firebase/firebase-ios-sdk", "11.0.0"..<"14.0.0"),
    ],
    targets: [
        .target(
            name: "dito_sdk",
            dependencies: [
                .product(name: "DitoSDK", package: "sdk-mobile"),
                .product(name: "FirebaseCore", package: "firebase-ios-sdk"),
                .product(name: "FirebaseMessaging", package: "firebase-ios-sdk"),
            ],
            resources: [
                .process("PrivacyInfo.xcprivacy")
            ]
        )
    ]
)
