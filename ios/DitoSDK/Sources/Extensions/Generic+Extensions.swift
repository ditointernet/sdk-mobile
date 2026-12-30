import Foundation

extension UserDefaults {

  private enum Keys {
    static let firstSave = "firstSave"
    static let identifyKey = "identify"
    static let legacyLogin = "legacyLogin"
    static let savingState = "savingState"
    static let notificationRegisterKey = "notificationRegister"
    static let lastPushToken = "lastPushToken"
    static let lastUserTokenRegister = "lastUserTokenRegister"
    static let lastTokenConfirmedAt = "lastTokenConfirmedAt"
    static let anonymousIdentifyMark = "anonymousIdentifyMark"
  }

  class var firstSave: Bool {
    get {
      UserDefaults.standard.bool(forKey: Keys.firstSave)
    }
    set {
      UserDefaults.standard.set(newValue, forKey: Keys.firstSave)
      UserDefaults.standard.synchronize()
    }
  }

  class var identify: IdentifyDefaults? {
    get {

      if let data = UserDefaults.standard.data(forKey: Keys.identifyKey) {
        do {
          let decoder = JSONDecoder()

          let decodedData = try decoder.decode(
            IdentifyDefaults.self,
            from: data
          )
          return decodedData

        } catch {
          DitoLogger.error("Unable to Decode Note (\(error))")
        }
      }
      return nil
    }
    set {
      // Before the stored login is replaced or removed.
      if let legacyLogin {
        UserDefaults.standard.set(["reference": legacyLogin.reference, "id": legacyLogin.id], forKey: Keys.legacyLogin)
      }

      if newValue == nil {
        UserDefaults.standard.removeObject(forKey: Keys.identifyKey)
      } else {

        do {
          let encoder = JSONEncoder()
          let endcodedData = try encoder.encode(newValue)
          UserDefaults.standard.set(
            endcodedData,
            forKey: Keys.identifyKey
          )
          UserDefaults.standard.synchronize()
        } catch {
          DitoLogger.error("Unable to Encode Note (\(error))")
        }
      }
    }
  }

  class var savingState: Double {
    get {
      UserDefaults.standard.double(forKey: Keys.savingState)
    }
    set {
      if newValue == -1 {
        UserDefaults.standard.removeObject(forKey: Keys.savingState)
      } else {
        UserDefaults.standard.set(newValue, forKey: Keys.savingState)
      }
      UserDefaults.standard.synchronize()
    }

  }

  class var notificationRegister: NotificationDefaults? {
    get {
      if let data = UserDefaults.standard.data(
        forKey: Keys.notificationRegisterKey
      ) {
        do {
          let decoder = JSONDecoder()

          let decodedData = try decoder.decode(
            NotificationDefaults.self,
            from: data
          )
          return decodedData

        } catch {
          DitoLogger.error("Unable to Decode Note (\(error))")
        }
      }
      return nil
    }
    set {

      if newValue == nil {
        UserDefaults.standard.removeObject(
          forKey: Keys.notificationRegisterKey
        )
      } else {

        do {
          let encoder = JSONEncoder()
          let endcodedData = try encoder.encode(newValue)
          UserDefaults.standard.set(
            endcodedData,
            forKey: Keys.notificationRegisterKey
          )
          UserDefaults.standard.synchronize()
        } catch {
          DitoLogger.error("Unable to Encode Note (\(error))")
        }
      }
    }
  }

  /// The login of 3.2.1 or earlier this device had: its reference and the app's id that reference stands for. Outlives
  /// a new identify and a logout, since events queued by 3.8.0 to 3.9.0 may still have the reference as their owner.
  class var legacyLogin: (reference: String, id: String)? {
    if let current = identify, let reference = current.legacyReference, let id = current.id {
      return (reference, id)
    }
    guard let saved = UserDefaults.standard.dictionary(forKey: Keys.legacyLogin) as? [String: String],
          let reference = saved["reference"], let id = saved["id"] else { return nil }
    return (reference, id)
  }

  /// The id to send for a user that came from the offline queue or from a push: the old reference becomes the app's id
  /// it stands for, and any other user is kept.
  class func currentUserId(for userId: String) -> String {
    guard let legacyLogin, userId == legacyLogin.reference else { return userId }
    return legacyLogin.id
  }

  #if DEBUG
  class func resetLegacyLoginForTests() {
    UserDefaults.standard.removeObject(forKey: Keys.legacyLogin)
  }
  #endif

  class var lastPushToken: String? {
    get {
      UserDefaults.standard.string(forKey: Keys.lastPushToken)
    }
    set {
      UserDefaults.standard.set(newValue, forKey: Keys.lastPushToken)
    }
  }

  /// Last token register or ping confirmed: ["user_id", "token"] for a logged-in user, ["anonymous", "token"] without one.
  class var lastUserTokenRegister: [String: String]? {
    get {
      UserDefaults.standard.dictionary(forKey: Keys.lastUserTokenRegister) as? [String: String]
    }
    set {
      UserDefaults.standard.set(newValue, forKey: Keys.lastUserTokenRegister)
    }
  }

  /// When `lastUserTokenRegister` was last confirmed; nil for confirmations stored by older SDK versions.
  class var lastTokenConfirmedAt: Date? {
    get {
      UserDefaults.standard.object(forKey: Keys.lastTokenConfirmedAt) as? Date
    }
    set {
      UserDefaults.standard.set(newValue, forKey: Keys.lastTokenConfirmedAt)
    }
  }

  class var anonymousIdentifyMark: [String: String]? {
    get {
      UserDefaults.standard.dictionary(forKey: Keys.anonymousIdentifyMark) as? [String: String]
    }
    set {
      UserDefaults.standard.set(newValue, forKey: Keys.anonymousIdentifyMark)
    }
  }

  class func clearIdentityState() {
    identify = nil
    lastUserTokenRegister = nil
    lastTokenConfirmedAt = nil
    savingState = -1
  }
}

extension Bundle {

  var appKey: String {
    return object(forInfoDictionaryKey: "AppKey") as? String ?? ""
  }

  var appSecret: String {
    return object(forInfoDictionaryKey: "AppSecret") as? String ?? ""
  }

  var appSecretDecoded: String {
    guard let encodedSecret = object(forInfoDictionaryKey: "AppSecret") as? String,
          let data = Data(base64Encoded: encodedSecret),
          let decodedSecret = String(data: data, encoding: .utf8) else {
      return ""
    }
    return decodedSecret
  }
}

extension Int {

  var toString: String {
    return String(self)
  }
}
