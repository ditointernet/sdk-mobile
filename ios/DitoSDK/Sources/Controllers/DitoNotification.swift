import DitoSDKNotificationService
import Foundation
import UserNotifications

class DitoNotification {

    var options: DitoNotificationOptions = DitoNotificationOptions()

    private let notificationOffline: DitoNotificationOffline
    private let mapper = ActivityMapper()
    private let client: MobileIngestClientProtocol
    private let onSent: () -> Void

    init(
        notificationOffline: DitoNotificationOffline = .init(),
        client: MobileIngestClientProtocol? = nil,
        onSent: @escaping () -> Void = Dito.flushOfflineQueue
    ) {
        self.notificationOffline = notificationOffline
        self.onSent = onSent
        #if DEBUG
        self.client = client ?? Self.testMobileIngestClient ?? MobileIngestClient.buildFromDitoConfig()
        #else
        self.client = client ?? MobileIngestClient.buildFromDitoConfig()
        #endif
    }

    func makeNotificationContent(title: String, body: String) -> UNMutableNotificationContent {
        let content = UNMutableNotificationContent()
        content.title = title
        content.body = body
        content.sound = options.soundName.map { UNNotificationSound(named: UNNotificationSoundName($0)) } ?? .default
        return content
    }

    func registerToken(
        token: String,
        completion: ((Result<DitoOperationStatus, Error>) -> Void)? = nil
    ) {
        #if DEBUG
        DitoLogger.information("📱 [REGISTER TOKEN] token=\(token.prefix(20))...")
        #endif

        UserDefaults.lastPushToken = token

        if notificationOffline.isSaving {
            #if DEBUG
            DitoLogger.debug("⏳ [REGISTER TOKEN] Aguardando identify completar...")
            #endif
            notificationOffline.setRegisterAsCompletion {
                DispatchQueue.global().async {
                    self.processToken(token: token, isRegister: true, completion: completion)
                }
            }
        } else {
            DispatchQueue.global().async {
                self.processToken(token: token, isRegister: true, completion: completion)
            }
        }
    }

    func unregisterToken(
        token: String,
        completion: ((Result<DitoOperationStatus, Error>) -> Void)? = nil
    ) {
        #if DEBUG
        DitoLogger.information("📴 [UNREGISTER TOKEN] token=\(token.prefix(20))...")
        #endif

        if UserDefaults.lastPushToken == token {
            UserDefaults.lastPushToken = nil
        }
        if UserDefaults.lastUserTokenRegister?["token"] == token {
            UserDefaults.lastUserTokenRegister = nil
            UserDefaults.lastTokenConfirmedAt = nil
        }

        if notificationOffline.isSaving {
            notificationOffline.setRegisterAsCompletion {
                DispatchQueue.global().async {
                    self.processToken(token: token, isRegister: false, completion: completion)
                }
            }
        } else {
            DispatchQueue.global().async {
                self.processToken(token: token, isRegister: false, completion: completion)
            }
        }
    }

    func registerLastToken() {
        guard let token = UserDefaults.lastPushToken else { return }
        if case .identified(let userId) = notificationOffline.identityState,
           UserDefaults.lastUserTokenRegister == ["user_id": userId, "token": token] {
            return
        }
        // A queued register of this token with an owner is sent by the retry; sending here too would duplicate it.
        if let pending = notificationOffline.getNotificationRegister, pending.anonymous != true,
           pending.retry < DitoRetry.maxRetries,
           Self.token(of: pending.json) == token {
            return
        }
        registerToken(token: token)
    }

    private static func token(of json: String?) -> String? {
        json?.convertToObject(type: DitoTokenRequest.self)?.token
    }

    #if DEBUG
    static var wallNow: () -> Date = Date.init
    #else
    static let wallNow: () -> Date = Date.init
    #endif
    static let pingInterval: TimeInterval = 7 * 24 * 60 * 60
    private static let pingLock = NSLock()
    private static var pingTask: Task<Bool, Never>?

    /// The value stored in `lastUserTokenRegister` once `token` is confirmed for `state`; nil while pending.
    static func confirmation(of token: String, for state: DitoIdentityState) -> [String: String]? {
        switch state {
        case .identified(let userId):
            return ["user_id": userId, "token": token]
        case .anonymous:
            return ["anonymous": "true", "token": token]
        case .pending:
            return nil
        }
    }

    /// Records the send only if the identity and the last token are still the ones it was sent for.
    static func markConfirmed(token: String, sentAs state: DitoIdentityState, current: DitoIdentityState) {
        guard current == state, UserDefaults.lastPushToken == token,
              let confirmation = confirmation(of: token, for: state) else { return }
        UserDefaults.lastUserTokenRegister = confirmation
        UserDefaults.lastTokenConfirmedAt = wallNow()
    }

    /// True when `confirmed` was recorded by 3.8.0 to 3.9.0 for the legacy reference of the user now in `state`: the
    /// token went to the wrong user, and this one never had it.
    private static func isLegacyConfirmation(
        _ confirmed: [String: String]?, of token: String, for state: DitoIdentityState
    ) -> Bool {
        guard let legacyLogin = UserDefaults.legacyLogin, state == .identified(legacyLogin.id) else { return false }
        return confirmed == confirmation(of: token, for: .identified(legacyLogin.reference))
    }

    /// Pings the last token when its confirmation for the current identity is older than `pingInterval`, or dated
    /// in the future (clock set back); joins a ping already in flight. False only when the ping failed: a failure
    /// is not queued, the next call tries again. A token confirmed for a legacy reference is registered instead: a
    /// ping alone would not subscribe the user.
    @discardableResult
    func pingTokenIfStale() async -> Bool {
        let task = DitoNotification.pingLock.withLock { () -> Task<Bool, Never>? in
            if let running = DitoNotification.pingTask { return running }
            guard let token = UserDefaults.lastPushToken else { return nil }
            let state = notificationOffline.identityState
            guard let confirmation = DitoNotification.confirmation(of: token, for: state),
                  let confirmed = UserDefaults.lastUserTokenRegister else { return nil }
            let register = DitoNotification.isLegacyConfirmation(confirmed, of: token, for: state)
            guard register || confirmed == confirmation else { return nil }
            if !register, let confirmedAt = UserDefaults.lastTokenConfirmedAt,
               (0...DitoNotification.pingInterval).contains(DitoNotification.wallNow().timeIntervalSince(confirmedAt)) {
                return nil
            }
            let ping = Task { await self.sendPing(token: token, as: state, register: register) }
            DitoNotification.pingTask = ping
            return ping
        }
        return await task?.value ?? true
    }

    /// An unregister sent while a ping is in flight could reach the ingest first and be undone by the ping.
    private static func waitForPing() async {
        let ping = pingLock.withLock { pingTask }
        _ = await ping?.value
    }

    private func sendPing(token: String, as state: DitoIdentityState, register: Bool) async -> Bool {
        defer { DitoNotification.pingLock.withLock { DitoNotification.pingTask = nil } }
        let request = makeTokenRequest(token: token)
        let activity = register
            ? mapper.mapFromTokenRequest(request, isRegister: true)
            : mapper.mapTokenPing(request)
        do {
            if case .identified(let userId) = state {
                try await client.activity(mapper.buildRequest(userId: userId, activities: [activity]))
            } else {
                try await client.sendAnonymous([activity], mapper: mapper)
            }
            Self.markConfirmed(token: token, sentAs: state, current: notificationOffline.identityState)
            // A register of this token left in the queue by an older version would repeat the one just sent.
            if register, notificationOffline.identityState == state,
               let pending = notificationOffline.getNotificationRegister, pending.anonymous != true,
               Self.token(of: pending.json) == token {
                notificationOffline.deleteRegister(ifMatching: pending)
            }
            DitoLogger.information("✅ [TOKEN PING] Sucesso")
            return true
        } catch {
            DitoLogger.error(error.localizedDescription)
            return false
        }
    }

    private func processToken(
        token: String,
        isRegister: Bool,
        completion: ((Result<DitoOperationStatus, Error>) -> Void)?
    ) {
        // A queued opposite operation on this token would undo this one when the retry sends it.
        if isRegister {
            if let pending = notificationOffline.getNotificationUnregister, Self.token(of: pending.json) == token {
                notificationOffline.deleteUnregister(id: pending.id)
            }
        } else if let pending = notificationOffline.getNotificationRegister, Self.token(of: pending.json) == token {
            notificationOffline.deleteRegister(ifMatching: pending)
        }
        let label = isRegister ? "REGISTER TOKEN" : "UNREGISTER TOKEN"
        let tokenRequest = makeTokenRequest(token: token)
        let state = notificationOffline.identityState
        guard state != .pending else {
            saveTokenOffline(tokenRequest, isRegister: isRegister, anonymous: false)
            DitoLogger.warning("⚠️ [\(label)] Usuário não identificado - salvando offline")
            completion?(.success(.savedLocally))
            return
        }
        Task {
            // Already registered for this identity: a register adds another subscription event, so only a stale
            // confirmation is renewed, by a ping. One confirmed for a legacy reference goes there too, to be registered
            // only once when the app opening is already doing it.
            let confirmed = UserDefaults.lastUserTokenRegister
            if isRegister, confirmed == DitoNotification.confirmation(of: token, for: state)
                || DitoNotification.isLegacyConfirmation(confirmed, of: token, for: state) {
                let pinged = await pingTokenIfStale()
                completion?(.success(pinged ? .sent : .savedLocally))
                return
            }
            if !isRegister {
                await DitoNotification.waitForPing()
            }
            let activity = mapper.mapFromTokenRequest(tokenRequest, isRegister: isRegister)
            do {
                if case .identified(let userId) = state {
                    try await client.activity(mapper.buildRequest(userId: userId, activities: [activity]))
                } else {
                    try await client.sendAnonymous([activity], mapper: mapper)
                }
                if isRegister {
                    DitoNotification.markConfirmed(token: token, sentAs: state, current: notificationOffline.identityState)
                }
                if isRegister, let pending = notificationOffline.getNotificationRegister {
                    let pendingToken = DitoNotification.token(of: pending.json)
                    // Same token: already registered, unless the queued one belongs to another identity (a login
                    // or user switch during the send). Other token: dropped only if it isn't the last one.
                    let sameOwner = state == .anonymous
                        ? pending.anonymous == true
                        : notificationOffline.identityState == state
                    let sameTokenSent = pendingToken == token && sameOwner
                    if sameTokenSent || (pendingToken != token && pendingToken != UserDefaults.lastPushToken) {
                        notificationOffline.deleteRegister(ifMatching: pending)
                    }
                }
                DitoLogger.information("✅ [\(label)] Sucesso")
                completion?(.success(.sent))
                DitoRetry.endFailureBackoff()
                onSent()
            } catch {
                if let anonymous = offlineOwner(startedAs: state, token: token, isRegister: isRegister) {
                    saveTokenOffline(tokenRequest, isRegister: isRegister, anonymous: anonymous)
                }
                DitoLogger.error(error.localizedDescription)
                completion?(.success(.savedLocally))
            }
        }
    }

    /// Whether a failed send is queued as anonymous, or nil to drop it. Dropped when a later call superseded it
    /// (a register of a token no longer the last one, an unregister of a token registered again). A send started
    /// anonymous stays anonymous, except a register of the last token after a login: the identify confirmation
    /// re-sends it (`registerLastToken`).
    private func offlineOwner(startedAs state: DitoIdentityState, token: String, isRegister: Bool) -> Bool? {
        guard isRegister == (token == UserDefaults.lastPushToken) else { return nil }
        guard state == .anonymous else { return false }
        guard isRegister else { return true }
        switch notificationOffline.identityState {
        case .anonymous:
            return true
        case .pending:
            return false
        case .identified:
            return nil
        }
    }

    private func saveTokenOffline(_ request: DitoTokenRequest, isRegister: Bool, anonymous: Bool) {
        if isRegister {
            notificationOffline.notificationRegister(request, anonymous: anonymous)
        } else {
            notificationOffline.notificationUnregister(request, anonymous: anonymous)
        }
    }

    /// - Parameter data: extra custom data for the click event. For an action
    ///   button tap it carries `action_id` / `action_label` (D-03).
    func notificationClick(
        notificationId: String,
        identifier: String,
        data: [String: String] = [:],
        logId: String = "",
        notificationName: String = ""
    ) {
        #if DEBUG
        let action = data[DitoRichPushKeys.actionId].map { " action=\($0)" } ?? ""
        DitoLogger.information("👆 [NOTIFICATION CLICK] id=\(notificationId)\(action)")
        #endif

        guard !notificationId.isEmpty else { return }

        let clickedAt = Date().formatToISO
        Task {
            await processNotificationClick(
                notificationId: notificationId,
                identifier: identifier,
                data: data,
                logId: logId,
                notificationName: notificationName,
                clickedAt: clickedAt
            )
        }
    }

    private func processNotificationClick(
        notificationId: String,
        identifier: String,
        data: [String: String],
        logId: String,
        notificationName: String,
        clickedAt: String?
    ) async {
        guard !identifier.isEmpty else {
            DitoLogger.warning("⚠️ [NOTIFICATION CLICK] identifier vazio; operação cancelada")
            return
        }
        let identifier = UserDefaults.currentUserId(for: identifier)
        let activity = mapper.mapNotificationClick(
            notificationId: notificationId,
            identifier: identifier,
            data: data,
            logId: logId,
            notificationName: notificationName,
            clickedAt: clickedAt
        )
        do {
            try await client.activity(mapper.buildRequest(userId: identifier, activities: [activity]))
            DitoLogger.information("✅ [NOTIFICATION CLICK] Sucesso")
        } catch {
            DitoLogger.error(error.localizedDescription)
            // Keep the rich-push context so a replayed click still reports
            // which button was tapped.
            var customData = data
            let actionId = customData.removeValue(forKey: DitoRichPushKeys.actionId) ?? ""
            let actionLabel = customData.removeValue(forKey: DitoRichPushKeys.actionLabel) ?? ""
            let notificationData = DitoDataNotification(
                identifier: identifier,
                reference: "",
                notification: notificationId,
                notificationLogId: logId,
                userId: identifier,
                deviceType: "",
                channel: "mobile",
                notificationName: notificationName,
                title: "",
                message: "",
                link: "",
                logId: logId,
                customData: customData,
                actionId: actionId,
                actionLabel: actionLabel
            )
            let openRequest = makeNotificationRequest(data: notificationData, clickedAt: clickedAt)
            Task {
                self.notificationOffline.notificationRead(openRequest)
            }
        }
    }

    private func makeTokenRequest(token: String) -> DitoTokenRequest {
        DitoTokenRequest(
            platformAppKey: Dito.appKey.isEmpty ? Dito.apiKey : Dito.appKey,
            sha1Signature: Dito.signature,
            token: token
        )
    }

    private func makeNotificationRequest(data: DitoDataNotification, clickedAt: String?) -> DitoNotificationOpenRequest {
        DitoNotificationOpenRequest(
            platformAppKey: Dito.appKey.isEmpty ? Dito.apiKey : Dito.appKey,
            sha1Signature: Dito.signature,
            data: data,
            clickedAt: clickedAt
        )
    }
}

#if DEBUG
extension DitoNotification {
    static var testMobileIngestClient: MobileIngestClientProtocol?
}
#endif
