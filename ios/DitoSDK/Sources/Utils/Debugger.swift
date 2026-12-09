import Foundation

enum DebugStates {
  case none
  case path
  case verbose
}

let debugState: DebugStates = {
  // Pelo SwiftPM o `GlobalState.plist` está no bundle de recursos do pacote (`Bundle.module`),
  // não no do app. O podspec não inclui o arquivo, então pelo CocoaPods o comportamento
  // continua o de antes.
  #if SWIFT_PACKAGE
  let bundle = Bundle.module
  #else
  let bundle = Bundle.main
  #endif
  guard
    let path = bundle.path(
      forResource: "GlobalState",
      ofType: "plist"
    ),
    let dictionary = NSDictionary(contentsOfFile: path),
    let pathEnabled = dictionary["PathDebug"] as? Bool,
    let verboseEnabled = dictionary["VerboseDebug"] as? Bool
  else {
    return .none
  }

  if verboseEnabled { return .verbose } else if pathEnabled { return .path }
  return .none
}()

//Debugger.debug("Função XPTO", type: .path)
//Debugger.debug("valor da variável X = \(variavel)")

struct Debugger {

  func debug(_ info: String, type: DebugStates = .verbose) {

    switch debugState {
    case .verbose:
      DitoLogger.debug(info)
    case .path:
      if type == .path { DitoLogger.debug(info) }
    case .none:
      return
    }
  }
}
