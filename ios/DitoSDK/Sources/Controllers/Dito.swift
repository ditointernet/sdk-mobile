import DitoSDKNotificationService
import Foundation
import UIKit
import UserNotifications

public enum DitoOperationStatus {
  case sent
  case savedLocally
}

enum DitoOperationError: LocalizedError {
  case invalidIdentifier

  var errorDescription: String? {
    switch self {
    case .invalidIdentifier:
      return "id is required and cannot be empty"
    }
  }
}

public class Dito {
  public static let shared = Dito()
  static var appKey: String = ""
  static var appSecret: String = ""
  static var signature: String = ""
  static var apiKey: String = ""
  static var bundleId: String = ""
  private static var notificationOptions = DitoNotificationOptions()
  public static var notificationReceivedListener: (([AnyHashable: Any]) -> Void)? = nil
  #if DEBUG
  static var testURLSessionConfiguration: URLSessionConfiguration? = nil
  static var testNotificationReceivedIngestClient: MobileIngestClientProtocol?
  static var testIdentifyTrackIngestClient: MobileIngestClientProtocol?
  #endif
  private var reachability = try! Reachability()
  private var backingRetry: DitoRetry?
  private let retryLock = NSLock()
  private var reconnectRetry: DispatchWorkItem?
  var retry: DitoRetry {
    retryLock.lock()
    defer { retryLock.unlock() }
    if let existing = backingRetry {
      return existing
    }
    #if DEBUG
    let created = DitoRetry(client: Dito.testIdentifyTrackIngestClient)
    #else
    let created = DitoRetry()
    #endif
    backingRetry = created
    return created
  }

  /// Turns SDK logging on or off, payload dumping included.
  ///
  /// The dump used to be reachable only through the `DitoPushDebugLog` Info.plist key, so calling
  /// this was not enough to get it — which left the one instrument a delivery investigation needs
  /// switched off in the very app being investigated.
  ///
  /// This only affects the host app's process. The Notification Service Extension runs separately
  /// and cannot be reached from here: it still needs the Info.plist key in the extension's own
  /// bundle.
  public static func enableDebugMode(_ enabled: Bool = true) {
    DitoLogger.isDebugEnabled = enabled
    DitoPushDebugLog.isEnabled = enabled
  }

  public static func setNotificationOptions(_ options: DitoNotificationOptions) {
    Dito.notificationOptions = options
  }

  init() {
    if Dito.appKey.isEmpty && Dito.appSecret.isEmpty && Dito.signature.isEmpty && Dito.apiKey.isEmpty {
      let rawKey = Bundle.main.appKey
      let rawSecret = Bundle.main.appSecret
      guard !rawKey.isEmpty else { return }
      if rawSecret.isEmpty {
        Dito.apiKey = rawKey
        Dito.bundleId = Bundle.main.bundleIdentifier ?? ""
      } else {
        Dito.appKey = rawKey
        let data = rawSecret.data(using: .utf8) ?? Data()
        Dito.appSecret = data.base64EncodedString()
        Dito.signature = rawSecret.sha1
      }
    }
  }

  public func configure() {
    // Synchronous on purpose: an identify called right after configure() must not lose its mark.
    Dito.clearStaleIdentifyMarkOnce()
    DispatchQueue.main.async {
      // configure() runs on every receive; remove first so each observer is registered only once.
      NotificationCenter.default.removeObserver(self, name: .reachabilityChanged, object: nil)
      NotificationCenter.default.addObserver(
        self,
        selector: #selector(self.reachabilityChanged(_:)),
        name: .reachabilityChanged,
        object: nil
      )
      NotificationCenter.default.removeObserver(
        self,
        name: UIApplication.willEnterForegroundNotification,
        object: nil
      )
      NotificationCenter.default.addObserver(
        self,
        selector: #selector(self.applicationWillEnterForeground(_:)),
        name: UIApplication.willEnterForegroundNotification,
        object: nil
      )
      NotificationCenter.default.removeObserver(
        self,
        name: UIApplication.protectedDataDidBecomeAvailableNotification,
        object: nil
      )
      NotificationCenter.default.addObserver(
        self,
        selector: #selector(self.applicationWillEnterForeground(_:)),
        name: UIApplication.protectedDataDidBecomeAvailableNotification,
        object: nil
      )

      do {
        try self.reachability.startNotifier()
      } catch let error {
        DitoLogger.error(error.localizedDescription)
      }
    }
  }

  private static let staleIdentifyMarkLock = NSLock()
  private static var didClearStaleIdentifyMark = false

  /// Drops the identify-in-progress mark left by a previous process, once per process.
  ///
  /// The mark lives in UserDefaults and survives the app being killed, but the closures waiting
  /// for that identify live in memory and die with it. Reopening the app within 60 s of an
  /// interrupted identify left `isSaving == true`, and register/unregister/track waited for an
  /// identify that would never finish. Only the first configure() clears it: configure() also runs
  /// on every receive, and clearing then would cut a real identify of this process.
  static func clearStaleIdentifyMarkOnce() {
    staleIdentifyMarkLock.lock()
    defer { staleIdentifyMarkLock.unlock() }
    guard !didClearStaleIdentifyMark else { return }
    didClearStaleIdentifyMark = true
    DitoIdentifyDataManager.shared.deleteIdentifyStamp()
  }

  public static func configure(appKey: String, appSecret: String) {
    let shared = Dito.shared
    Dito.appKey = appKey
    let data = appSecret.data(using: .utf8) ?? Data()
    Dito.appSecret = data.base64EncodedString()
    Dito.signature = appSecret.sha1
    shared.configure()
    pingTokenIfStale()
  }

  public static func configure(apiKey: String, bundleId: String) {
    let shared = Dito.shared
    Dito.apiKey = apiKey
    Dito.bundleId = bundleId
    shared.configure()
    pingTokenIfStale()
  }

  static func pingTokenIfStale() {
    Task {
      await DitoNotification().pingTokenIfStale()
    }
  }

  nonisolated public static func sha1(for email: String) -> String {
    return email.sha1
  }

  /// Identifies a user in Dito CRM with individual parameters
  /// - Parameters:
  ///   - id: Unique user identifier
  ///   - name: User's name (optional)
  ///   - email: User's email (optional)
  ///   - customData: Additional custom data as dictionary (optional)
  nonisolated public static func identify(
    id: String,
    name: String? = nil,
    email: String? = nil,
    customData: [String: Any]? = nil,
    completion: ((Result<DitoOperationStatus, Error>) -> Void)? = nil
  ) {
    let user = createUser(name: name, email: email, customData: customData)
    DispatchQueue.main.async {
      #if DEBUG
      let identifyController = DitoIdentify(retry: Dito.shared.retry, client: Dito.testIdentifyTrackIngestClient)
      #else
      let identifyController = DitoIdentify(retry: Dito.shared.retry)
      #endif
      identifyController.identify(id: id, data: user, completion: completion)
    }
  }

  private static func createUser(
    name: String?,
    email: String?,
    customData: [String: Any]?
  ) -> DitoUser {
    DitoUser(
      name: name,
      email: email,
      customData: customData
    )
  }

  /// Identifies a user in Dito CRM with DitoUser object
  /// - Parameters:
  ///   - id: Unique user identifier
  ///   - data: DitoUser object with user data
  /// - Warning: This method is deprecated. Use `identify(id:name:email:customData:)` instead.
  @available(*, deprecated, message: "Use identify(id:name:email:customData:) instead for consistency with Android SDK")
  nonisolated public static func identify(
    id: String,
    data: DitoUser,
    completion: ((Result<DitoOperationStatus, Error>) -> Void)? = nil
  ) {
    DispatchQueue.main.async {
      #if DEBUG
      let dtIdentify = DitoIdentify(retry: Dito.shared.retry, client: Dito.testIdentifyTrackIngestClient)
      #else
      let dtIdentify = DitoIdentify(retry: Dito.shared.retry)
      #endif
      dtIdentify.identify(id: id, data: data, completion: completion)
    }
  }

  nonisolated public static func logout() {
    DitoIdentifyOffline.shared.logout()
  }

  /// Tracks an event in Dito CRM with individual parameters
  /// - Parameters:
  ///   - action: Event action name
  ///   - data: Additional event data as dictionary (optional)
  nonisolated public static func track(
    action: String,
    data: [String: Any]? = nil,
    completion: ((Result<DitoOperationStatus, Error>) -> Void)? = nil
  ) {
    let event = createEvent(action: action, customData: data)
    DispatchQueue.main.async {
      #if DEBUG
      let trackController = DitoTrack(client: Dito.testIdentifyTrackIngestClient)
      #else
      let trackController = DitoTrack()
      #endif
      trackController.track(data: event, completion: completion)
    }
  }

  private static func createEvent(
    action: String,
    customData: [String: Any]?
  ) -> DitoEvent {
    DitoEvent(
      action: action,
      customData: customData
    )
  }

  /// Tracks an event in Dito CRM with DitoEvent object
  /// - Parameter event: DitoEvent object with event data
  /// - Warning: This method is deprecated. Use `track(action:data:)` instead.
  @available(*, deprecated, message: "Use track(action:data:) instead for consistency with Android SDK")
  nonisolated public static func track(
    event: DitoEvent,
    completion: ((Result<DitoOperationStatus, Error>) -> Void)? = nil
  ) {
    DispatchQueue.main.async {
      #if DEBUG
      let trackController = DitoTrack(client: Dito.testIdentifyTrackIngestClient)
      #else
      let trackController = DitoTrack()
      #endif
      trackController.track(data: event, completion: completion)
    }
  }

  /// Registers a Firebase Cloud Messaging (FCM) token for push notifications
  /// - Parameter token: The FCM token obtained from Firebase Messaging
  nonisolated public static func registerDevice(
    token: String,
    completion: ((Result<DitoOperationStatus, Error>) -> Void)? = nil
  ) {
    DispatchQueue.main.async {
      let notificationController = DitoNotification()
      notificationController.options = Dito.notificationOptions
      notificationController.registerToken(token: token, completion: completion)
    }
  }

  /// Unregisters a Firebase Cloud Messaging (FCM) token
  /// - Parameter token: The FCM token to unregister
  nonisolated public static func unregisterDevice(
    token: String,
    completion: ((Result<DitoOperationStatus, Error>) -> Void)? = nil
  ) {
    DispatchQueue.main.async {
      let notificationController = DitoNotification()
      notificationController.options = Dito.notificationOptions
      notificationController.unregisterToken(token: token, completion: completion)
    }
  }

  /// Called when a notification arrives (before click)
  /// - Parameters:
  ///   - userInfo: The notification data dictionary
  ///   - token: FCM token for the device
  nonisolated public static func notificationReceived(
    userInfo: [AnyHashable: Any],
    token: String,
    completion: ((Result<Void, Error>) -> Void)? = nil
  ) {
    // Dump do payload no processo do app, par da linha `source:"nse"` que a extensão emite. Fica
    // aqui, na entrada pública, para cobrir todo app que usa a API atual.
    DitoPushDebugLog.dump(event: .received, source: .app, userInfo: userInfo)
    let received = createNotificationReceived(from: userInfo)
    sendNotificationReceivedActivities(received, token: token, completion: completion)
    Dito.notificationReceivedListener?(userInfo)
  }

  /// Called when a notification arrives (before click)
  /// - Parameters:
  ///   - userInfo: The notification data dictionary
  ///   - token: FCM token for the device
  /// - Warning: This method is deprecated. Use `notificationReceived(userInfo:token:)` instead.
  @available(*, deprecated, message: "Use notificationReceived(userInfo:token:) instead for consistency")
  nonisolated public static func notificationReceived(
    with userInfo: [AnyHashable: Any],
    token: String,
    completion: ((Result<Void, Error>) -> Void)? = nil
  ) {
    notificationReceived(userInfo: userInfo, token: token, completion: completion)
  }

  /// Called when a notification arrives (before click) - DEPRECATED
  /// - Parameters:
  ///   - userInfo: The notification data dictionary
  ///   - token: FCM token for the device
  /// - Warning: This method is deprecated. Use `notificationReceived(userInfo:token:)` instead.
  @available(*, deprecated, message: "Use notificationReceived(userInfo:token:) instead. The name 'notificationRead' is inconsistent with Android's 'notificationReceived'.")
  nonisolated public static func notificationRead(
    userInfo: [AnyHashable: Any],
    token: String,
    completion: ((Result<Void, Error>) -> Void)? = nil
  ) {
    notificationReceived(userInfo: userInfo, token: token, completion: completion)
  }

  /// Called when a notification arrives (before click) - DEPRECATED
  /// - Parameters:
  ///   - userInfo: The notification data dictionary
  ///   - token: FCM token for the device
  /// - Warning: This method is deprecated. Use `notificationReceived(userInfo:token:)` instead.
  @available(*, deprecated, message: "Use notificationReceived(userInfo:token:) instead. The name 'notificationRead' is inconsistent with Android's 'notificationReceived'.")
  nonisolated public static func notificationRead(
    with userInfo: [AnyHashable: Any],
    token: String,
    completion: ((Result<Void, Error>) -> Void)? = nil
  ) {
    notificationReceived(userInfo: userInfo, token: token, completion: completion)
  }

  private static func createNotificationReceived(from userInfo: [AnyHashable: Any]) -> DitoNotificationReceived {
    DitoNotificationReceived(with: userInfo)
  }

  public static func shouldDeliverReceiveNotification(
    notification: String,
    logId: String
  ) -> Bool {
    !DitoNotificationReceiveTracker.wasDelivered(notification: notification, logId: logId)
  }

  private static func sendNotificationReceivedActivities(
    _ received: DitoNotificationReceived,
    token: String,
    completion: ((Result<Void, Error>) -> Void)? = nil
  ) {
    let receivedAt = Date()
    Dito.shared.configure()
    _ = DitoCoreDataManager.shared.persistentContainer
    DitoNotificationCoreDataManager.shared.insert(
      notificationId: received.notification,
      title: received.title,
      message: received.message,
      link: received.deeplink,
      image: received.image,
      customData: received.customData
    )

    guard !received.userId.isEmpty else {
      DitoLogger.warning(
        "receive-ios-notification não enviado: user_id ausente no payload (topo ou data)"
      )
      completion?(.success(()))
      return
    }

    // O ingest descarta em silêncio um Receipt sem notification_id.
    guard !received.notification.isEmpty else {
      DitoLogger.warning("receive-ios-notification não enviado: notification ausente no payload")
      completion?(.success(()))
      return
    }

    // Reivindicação, não consulta: a marcação só acontece depois do `await` da rede, e em primeiro
    // plano dois callbacks disparam este caminho para o mesmo push.
    guard DitoNotificationReceiveTracker.claimDelivery(
      notification: received.notification,
      logId: received.logId
    ) else {
      #if DEBUG
      DitoLogger.debug("receive-ios-notification já entregue ou em vôo para notification=\(received.notification)")
      #endif
      completion?(.success(()))
      return
    }

    Task {
      await deliverNotificationReceivedActivities(
        received: received,
        token: token,
        receivedAt: receivedAt,
        completion: completion
      )
    }
  }

  private static func deliverNotificationReceivedActivities(
    received: DitoNotificationReceived,
    token: String,
    receivedAt: Date,
    completion: ((Result<Void, Error>) -> Void)? = nil
  ) async {
    var backgroundTask: UIBackgroundTaskIdentifier = .invalid
    if !Dito.isRunningUnitTests {
      await MainActor.run {
        backgroundTask = UIApplication.shared.beginBackgroundTask(withName: "DitoReceiveNotification") {
          if backgroundTask != .invalid {
            UIApplication.shared.endBackgroundTask(backgroundTask)
            backgroundTask = .invalid
          }
        }
      }
    }

    defer {
      if backgroundTask != .invalid {
        Task { @MainActor in
          UIApplication.shared.endBackgroundTask(backgroundTask)
        }
      }
    }

    let mapper = ActivityMapper()
    #if DEBUG
    let ingestClient: MobileIngestClientProtocol =
      Dito.testNotificationReceivedIngestClient ?? MobileIngestClient.buildFromDitoConfig()
    #else
    let ingestClient: MobileIngestClientProtocol = MobileIngestClient.buildFromDitoConfig()
    #endif
    let userId = UserDefaults.currentUserId(for: received.userId)
    let identifyActivity = mapper.mapFromDitoUser(userData: DitoUser(), userId: userId)
    let receiptActivity = mapper.mapPushReceipt(
      notificationId: received.notification,
      logId: received.logId,
      notificationName: received.notificationName,
      identifier: userId,
      token: token,
      receivedAt: receivedAt.formatToISO
    )

    do {
      try await ingestClient.activity(mapper.buildRequest(
        userId: userId,
        activities: [identifyActivity, receiptActivity]
      ))
      DitoNotificationReceiveTracker.markDelivered(
        notification: received.notification,
        logId: received.logId
      )
      DitoLogger.information("✅ [NOTIFICATION RECEIVED] receive-ios-notification enviado")
      completion?(.success(()))
    } catch {
      DitoLogger.error(error.localizedDescription)
      // A entrega não aconteceu: devolve a reivindicação para que a fila offline — ou uma nova
      // chegada do mesmo push — possa tentar de novo.
      DitoNotificationReceiveTracker.releaseClaim(
        notification: received.notification,
        logId: received.logId
      )
      let pending = DitoNotificationReceivePending(
        userId: userId,
        token: token,
        notification: received.notification,
        logId: received.logId,
        notificationName: received.notificationName,
        receivedAt: receivedAt.formatToISO
      )
      DitoNotificationOffline().notificationReceive(pending)
      Dito.flushOfflineQueue()
      completion?(.success(()))
    }
  }

  public func getNotifications() -> [DitoNotificationInfo] {
    DitoNotificationCoreDataManager.shared.getAll().map { record in
      DitoNotificationInfo(
        id: record.id ?? "",
        notificationId: record.notificationId ?? "",
        title: record.title ?? "",
        message: record.message ?? "",
        link: record.link ?? "",
        receivedAt: record.receivedAt ?? Date(),
        isRead: record.isRead,
        image: record.image ?? "",
        customData: DitoNotificationCoreDataManager.decode(record.customData)
      )
    }
  }

  public func markNotificationAsRead(id: String) {
    DitoNotificationCoreDataManager.shared.markAsRead(id: id)
  }

  /// Called when a notification is clicked
  /// - Parameters:
  ///   - userInfo: The notification data dictionary
  ///   - actionIdentifier: `UNNotificationResponse.actionIdentifier` when an action
  ///     button was tapped. The system's default/dismiss identifiers are ignored.
  ///   - callback: Optional callback with the deeplink to open. For a button tap
  ///     this is the button's own already-iOS-resolved link.
  /// - Returns: DitoNotificationReceived object with notification data
  @discardableResult
  nonisolated public static func notificationClick(
    userInfo: [AnyHashable: Any],
    actionIdentifier: String? = nil,
    callback: ((String) -> Void)? = nil
  ) -> DitoNotificationReceived {
    var notificationReceived = DitoNotificationReceived(with: userInfo)
    let tappedAction = resolveTappedAction(actionIdentifier, in: notificationReceived)
    notificationReceived.actionId = tappedAction?.id ?? ""
    notificationReceived.actionLabel = tappedAction?.label ?? ""

    DitoPushDebugLog.dump(event: .clicked, source: .app, userInfo: userInfo)

    let clickData = notificationReceived.clickCustomData
    DispatchQueue.main.async {
      let notificationController = DitoNotification()
      notificationController.options = Dito.notificationOptions
      notificationController.notificationClick(
        notificationId: notificationReceived.notification,
        identifier: notificationReceived.identifier,
        data: clickData,
        logId: notificationReceived.logId,
        notificationName: notificationReceived.notificationName
      )
    }
    if !notificationReceived.notification.isEmpty {
      DitoNotificationCoreDataManager.shared.markAsReadByNotificationId(notificationReceived.notification)
    }
    callback?(notificationReceived.resolvedLink)
    return notificationReceived
  }

  /// Called when a notification is clicked, taking the response straight from
  /// `userNotificationCenter(_:didReceive:withCompletionHandler:)`.
  ///
  /// This is the recommended entry point: it maps `response.actionIdentifier`
  /// back to the button declared by the payload.
  @discardableResult
  nonisolated public static func notificationClick(
    response: UNNotificationResponse,
    callback: ((String) -> Void)? = nil
  ) -> DitoNotificationReceived {
    notificationClick(
      userInfo: response.notification.request.content.userInfo,
      actionIdentifier: response.actionIdentifier,
      callback: callback
    )
  }

  /// Maps a raw `actionIdentifier` onto a button from the payload.
  ///
  /// Returns `nil` for a tap on the notification body or a dismissal, so those
  /// keep reporting a plain click with no action in the data map.
  nonisolated private static func resolveTappedAction(
    _ actionIdentifier: String?,
    in notificationReceived: DitoNotificationReceived
  ) -> DitoPushAction? {
    guard
      let actionIdentifier,
      actionIdentifier != UNNotificationDefaultActionIdentifier,
      actionIdentifier != UNNotificationDismissActionIdentifier
    else { return nil }
    return notificationReceived.actions.first { $0.id == actionIdentifier }
  }

  /// Called when a notification is clicked
  /// - Parameters:
  ///   - userInfo: The notification data dictionary
  ///   - callback: Optional callback with deeplink
  /// - Returns: DitoNotificationReceived object with notification data
  /// - Warning: This method is deprecated. Use `notificationClick(userInfo:callback:)` instead.
  ///
  /// Forwards to the current implementation instead of carrying a second body:
  /// the duplicate had already drifted — the campaign's custom data never reached
  /// the click event through this path.
  @available(*, deprecated, message: "Use notificationClick(userInfo:callback:) instead for consistency")
  @discardableResult
  nonisolated public static func notificationClick(
    with userInfo: [AnyHashable: Any],
    callback: ((String) -> Void)? = nil
  ) -> DitoNotificationReceived {
    notificationClick(userInfo: userInfo, callback: callback)
  }
}

//MARK: - Network Connection
extension Dito {

  static var reconnectRetryDelay: TimeInterval = 5

  static var isRunningUnitTests: Bool {
    ProcessInfo.processInfo.environment["XCTestConfigurationFilePath"] != nil
  }

  static func flushOfflineQueue() {
    if !isRunningUnitTests {
      shared.retry.loadOffline()
    }
  }

  static var isOnline: Bool {
    shared.reachability.connection != .unavailable
  }

  // A stable connection never fires reachabilityChanged, so opening the app is what flushes the queue;
  // also run on the first unlock, as every request needs the device_id from the Keychain.
  // Offline it would only burn a retry per row (rows are dropped after maxRetries).
  @objc func applicationWillEnterForeground(_ note: Notification) {
    guard reachability.connection != .unavailable else { return }
    retry.loadOffline()
    Dito.pingTokenIfStale()
  }

  @objc func reachabilityChanged(_ note: Notification) {
    reconnectRetry?.cancel()
    reconnectRetry = nil
    if self.reachability.connection != .unavailable {
      DitoRetry.cancelScheduledPass()
      let reconnectedAt = DitoRetry.now()
      retry.loadOffline(ignoringBackoff: true)
      // Reachability may report the network before it works: if the pass above failed for that, try again.
      let work = DispatchWorkItem {
        if self.reachability.connection != .unavailable {
          self.retry.loadOffline(ignoringFailuresSince: reconnectedAt)
        }
      }
      reconnectRetry = work
      DispatchQueue.main.asyncAfter(deadline: .now() + Dito.reconnectRetryDelay, execute: work)
    }
  }
}

#if DEBUG
extension Dito {
  static func awaitNotificationReceivedDelivery(
    userInfo: [AnyHashable: Any],
    token: String,
    receivedAt: Date = Date()
  ) async {
    let received = createNotificationReceived(from: userInfo)
    _ = DitoCoreDataManager.shared.persistentContainer
    DitoNotificationCoreDataManager.shared.insert(
      notificationId: received.notification,
      title: received.title,
      message: received.message,
      link: received.deeplink,
      image: received.image,
      customData: received.customData
    )
    await deliverNotificationReceivedActivities(received: received, token: token, receivedAt: receivedAt)
  }

  static func invalidateRetryCacheForTests() {
    shared.retryLock.lock()
    shared.backingRetry = nil
    shared.retryLock.unlock()
  }

  static func resetFacadeIsolationState() {
    NotificationCenter.default.removeObserver(shared, name: .reachabilityChanged, object: nil)
    NotificationCenter.default.removeObserver(shared, name: UIApplication.willEnterForegroundNotification, object: nil)
    NotificationCenter.default.removeObserver(
      shared,
      name: UIApplication.protectedDataDidBecomeAvailableNotification,
      object: nil
    )
    shared.reachability.stopNotifier()
    shared.reachability.debug_connectionOverride = nil
    shared.reconnectRetry?.cancel()
    shared.reconnectRetry = nil
    DitoRetry.resetForTests()
    shared.retryLock.lock()
    shared.backingRetry = nil
    shared.retryLock.unlock()
    appKey = ""
    appSecret = ""
    signature = ""
    apiKey = ""
    bundleId = ""
    testURLSessionConfiguration = nil
    testNotificationReceivedIngestClient = nil
    testIdentifyTrackIngestClient = nil
  }

  /// Makes the next configure() behave as the first of a new process.
  static func resetStaleIdentifyMarkForTests() {
    staleIdentifyMarkLock.lock()
    didClearStaleIdentifyMark = false
    staleIdentifyMarkLock.unlock()
  }

  static func setReachabilityConnectionOverrideForTests(_ connection: Reachability.Connection?) {
    shared.reachability.debug_connectionOverride = connection
  }

  static func postReachabilityChangedNotificationForTests() {
    NotificationCenter.default.post(name: .reachabilityChanged, object: shared.reachability)
  }
}
#endif
