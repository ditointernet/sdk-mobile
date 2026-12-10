// Versão do SDK enviada como `sdk_version` nos eventos.
//
// Fica no código porque, pelo SwiftPM, o SDK é compilado dentro do app e não tem Info.plist
// próprio: ler o `CFBundleShortVersionString` devolvia a versão do app.
//
// Não edite à mão: `scripts/semantic-release/bump-version.sh ios` atualiza este número junto
// com os podspecs, e `scripts/check-version-pins.sh` falha se os dois divergirem.
let ditoSDKVersion = "3.8.1"
