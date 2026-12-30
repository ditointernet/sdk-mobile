import XCTest
@testable import DitoSDK

#if DEBUG
/// Through 3.2.1 the login stored the reference returned by the old API (brand prefix + id), not the app's id.
/// All ids here are made up.
final class LegacyIdentifyReferenceTests: XCTestCase {

    private let userId = "cliente-teste-1"
    private let legacyReference = "abcdecliente-teste-1"

    override func setUp() {
        super.setUp()
        Dito.resetFacadeIsolationState()
        setupTestEnvironment()
        Dito.appKey = "unit-legacy-reference-app-key"
        Dito.signature = "unit-legacy-reference-signature"
        Dito.bundleId = "br.com.dito.sdk.unit.tests"
    }

    override func tearDown() {
        DitoNotification.testMobileIngestClient = nil
        Dito.resetFacadeIsolationState()
        teardownTestEnvironment()
        super.tearDown()
    }

    // MARK: - Helpers

    /// Writes the raw bytes 3.2.1 left in UserDefaults, without going through the current code.
    private func storeIdentify(id: String?, reference: String?, send: Bool = true) throws {
        let signup = #"{"platform_app_key":"k","sha1_signature":"s","user_data":{"email":"teste@example.com"}}"#
        var stored: [String: Any] = ["json": signup, "send": send]
        stored["id"] = id
        stored["reference"] = reference
        UserDefaults.standard.set(try JSONSerialization.data(withJSONObject: stored), forKey: "identify")
    }

    private func storedReference() throws -> String? {
        let data = try XCTUnwrap(UserDefaults.standard.data(forKey: "identify"))
        let object = try XCTUnwrap(JSONSerialization.jsonObject(with: data) as? [String: Any])
        return object["reference"] as? String
    }

    private func saveTrack(action: String, anonymous: Bool = false, userId: String? = nil) {
        let request = DitoEventRequest(
            platformAppKey: Dito.appKey,
            sha1Signature: Dito.signature,
            event: DitoEvent(action: action, customData: nil)
        )
        XCTAssertTrue(DitoTrackDataManager().save(event: request.toString, anonymous: anonymous, userId: userId))
    }

    private func tokenJson(_ token: String) -> String? {
        DitoTokenRequest(platformAppKey: Dito.appKey, sha1Signature: Dito.signature, token: token).toString
    }

    private func sentTracks(_ mock: MockMobileIngestClient) -> [String: [String]] {
        var byUser: [String: [String]] = [:]
        for request in mock.allActivityRequests {
            for activity in request.activities {
                if case .track(let track)? = activity.activity {
                    byUser[request.userID, default: []].append(track.event)
                }
            }
        }
        return byUser.mapValues { $0.sorted() }
    }

    private func track(_ action: String, client: MockMobileIngestClient) async {
        await withCheckedContinuation { (cont: CheckedContinuation<Void, Never>) in
            DitoTrack(client: client, onSent: {}).track(data: DitoEvent(action: action)) { _ in cont.resume() }
        }
    }

    private func register(_ token: String, client: MockMobileIngestClient) async {
        await withCheckedContinuation { (cont: CheckedContinuation<Void, Never>) in
            DitoNotification(client: client, onSent: {}).registerToken(token: token) { _ in cont.resume() }
        }
    }

    private func identify(_ id: String, client: MockMobileIngestClient) async -> Result<DitoOperationStatus, Error> {
        await withCheckedContinuation { cont in
            DitoIdentify(retry: DitoRetry(client: client), client: client).identify(id: id) { cont.resume(returning: $0) }
        }
    }

    private func waitForEmptyTrackQueue() async throws {
        let deadline = Date().addingTimeInterval(10)
        while !DitoTrackDataManager().fetchOfflinePersistedTracks().isEmpty, Date() < deadline {
            try await Task.sleep(nanoseconds: 25_000_000)
        }
        XCTAssertTrue(DitoTrackDataManager().fetchOfflinePersistedTracks().isEmpty)
    }

    // MARK: - Logged in since 3.2.1

    func testLegacyLogin_isIdentifiedWithTheAppId() throws {
        try storeIdentify(id: userId, reference: legacyReference)

        XCTAssertEqual(DitoIdentifyOffline.shared.identityState, .identified(userId))
        XCTAssertEqual(DitoTrackOffline().reference, userId)
        XCTAssertEqual(DitoNotificationOffline().reference, userId)
    }

    func testLegacyLogin_eventIsSentWithTheAppId() async throws {
        try storeIdentify(id: userId, reference: legacyReference)
        let mock = MockMobileIngestClient()

        await track("evento-online", client: mock)

        XCTAssertEqual(sentTracks(mock), [userId: ["evento-online"]])
    }

    func testLegacyLogin_failedEventIsQueuedWithTheAppId() async throws {
        try storeIdentify(id: userId, reference: legacyReference)
        let mock = MockMobileIngestClient()
        mock.shouldSucceed = false

        await track("evento-offline", client: mock)

        let deadline = Date().addingTimeInterval(10)
        while DitoTrackDataManager().fetchOfflinePersistedTracks().isEmpty, Date() < deadline {
            try await Task.sleep(nanoseconds: 25_000_000)
        }
        XCTAssertEqual(DitoTrackDataManager().fetchOfflinePersistedTracks().map(\.userId), [userId])
    }

    /// A device already on 3.8.0-3.9.0 confirmed the token for the wrong user: it has to go again for the right one.
    func testLegacyLogin_tokenConfirmedForTheReference_isRegisteredAgainWithTheAppId() async throws {
        try storeIdentify(id: userId, reference: legacyReference)
        UserDefaults.lastPushToken = "fcm-legado"
        UserDefaults.lastUserTokenRegister = ["user_id": legacyReference, "token": "fcm-legado"]
        UserDefaults.lastTokenConfirmedAt = Date()
        let mock = MockMobileIngestClient()

        await register("fcm-legado", client: mock)

        XCTAssertEqual(mock.allActivityRequests.map(\.userID), [userId])
        guard case .tokenRegister(let sent)? = mock.lastActivityRequest?.activities.first?.activity else {
            return XCTFail("esperado tokenRegister")
        }
        XCTAssertEqual(sent.token, "fcm-legado")
        XCTAssertEqual(UserDefaults.lastUserTokenRegister, ["user_id": userId, "token": "fcm-legado"])
    }

    func testLegacyLogin_queuedRegisterAndUnregister_areSentWithTheAppId() async throws {
        try storeIdentify(id: userId, reference: legacyReference)
        XCTAssertTrue(DitoNotificationRegisterDataManager().save(with: tokenJson("fcm-novo"), retry: 0))
        XCTAssertTrue(DitoNotificationUnregisterDataManager().save(with: tokenJson("fcm-velho"), retry: 0))
        let mock = MockMobileIngestClient()

        await DitoRetry(client: mock).runLoadOffline()

        XCTAssertEqual(mock.allActivityRequests.map(\.userID), [userId, userId])
    }

    /// 3.2.1 to 3.7.0 queued events without an owner; 3.8.0 to 3.9.0 recorded the reference as the owner.
    func testLegacyLogin_queuedEvents_withoutOwnerOrOwnedByTheReference_areSentWithTheAppId() async throws {
        try storeIdentify(id: userId, reference: legacyReference)
        saveTrack(action: "sem-dono")
        saveTrack(action: "dono-legado", userId: legacyReference)
        saveTrack(action: "outro-usuario", userId: "cliente-teste-2")
        saveTrack(action: "anonimo", anonymous: true)
        let mock = MockMobileIngestClient()

        await DitoRetry(client: mock).runLoadOffline()

        XCTAssertEqual(sentTracks(mock), [
            userId: ["dono-legado", "sem-dono"],
            "cliente-teste-2": ["outro-usuario"],
            "": ["anonimo"],
        ])
        XCTAssertTrue(DitoTrackDataManager().fetchOfflinePersistedTracks().isEmpty)
    }

    /// The new login replaces the stored reference before the queue goes out: `identify` itself starts the pass.
    func testLegacyLogin_identifyAgainBeforeTheQueueGoes_sendsItWithTheAppId() async throws {
        try storeIdentify(id: userId, reference: legacyReference)
        saveTrack(action: "dono-legado", userId: legacyReference)
        let mock = MockMobileIngestClient()

        _ = await identify(userId, client: mock)
        try await waitForEmptyTrackQueue()

        XCTAssertEqual(try storedReference(), userId)
        XCTAssertEqual(sentTracks(mock), [userId: ["dono-legado"]])
    }

    func testLegacyLogin_logoutBeforeTheQueueGoes_sendsItWithTheAppId() async throws {
        try storeIdentify(id: userId, reference: legacyReference)
        saveTrack(action: "dono-legado", userId: legacyReference)
        let mock = MockMobileIngestClient()

        Dito.logout()
        await DitoRetry(client: mock).runLoadOffline()

        XCTAssertEqual(sentTracks(mock), [userId: ["dono-legado"]])
    }

    func testLegacyLogin_anotherUserBeforeTheQueueGoes_sendsItWithTheAppId() async throws {
        for (logout, failFirst) in [(true, false), (false, false), (false, true)] {
            try storeIdentify(id: userId, reference: legacyReference)
            saveTrack(action: "dono-legado", userId: legacyReference)
            saveTrack(action: "novo-usuario", userId: "cliente-teste-2")
            let mock = MockMobileIngestClient()

            if logout { Dito.logout() }
            if failFirst {
                mock.shouldSucceed = false
                _ = await identify("cliente-teste-2", client: mock)
                XCTAssertEqual(DitoIdentifyOffline.shared.identityState, .pending)
                mock.reset()
            }
            _ = await identify("cliente-teste-2", client: mock)
            try await waitForEmptyTrackQueue()

            XCTAssertEqual(
                sentTracks(mock), [userId: ["dono-legado"], "cliente-teste-2": ["novo-usuario"]],
                "logout=\(logout) failFirst=\(failFirst)"
            )
        }
    }

    // MARK: - Token confirmed for the reference

    func testLegacyLogin_openingTheApp_registersTheTokenOnceWithTheAppId() async throws {
        try storeIdentify(id: userId, reference: legacyReference)
        UserDefaults.lastPushToken = "fcm-legado"
        UserDefaults.lastUserTokenRegister = ["user_id": legacyReference, "token": "fcm-legado"]
        UserDefaults.lastTokenConfirmedAt = Date()
        let mock = MockMobileIngestClient()

        await DitoNotification(client: mock, onSent: {}).pingTokenIfStale()
        await DitoNotification(client: mock, onSent: {}).pingTokenIfStale()

        XCTAssertEqual(mock.allActivityRequests.map(\.userID), [userId])
        guard case .tokenRegister(let sent)? = mock.lastActivityRequest?.activities.first?.activity else {
            return XCTFail("esperado tokenRegister")
        }
        XCTAssertEqual(sent.token, "fcm-legado")
        XCTAssertEqual(UserDefaults.lastUserTokenRegister, ["user_id": userId, "token": "fcm-legado"])
    }

    func testLegacyLogin_openingTheApp_registerFailing_isTriedAgainOnTheNextOpen() async throws {
        try storeIdentify(id: userId, reference: legacyReference)
        UserDefaults.lastPushToken = "fcm-legado"
        UserDefaults.lastUserTokenRegister = ["user_id": legacyReference, "token": "fcm-legado"]
        UserDefaults.lastTokenConfirmedAt = Date()
        let mock = MockMobileIngestClient()
        mock.shouldSucceed = false

        await DitoNotification(client: mock, onSent: {}).pingTokenIfStale()
        XCTAssertEqual(UserDefaults.lastUserTokenRegister?["user_id"], legacyReference)

        mock.shouldSucceed = true
        await DitoNotification(client: mock, onSent: {}).pingTokenIfStale()
        XCTAssertEqual(UserDefaults.lastUserTokenRegister, ["user_id": userId, "token": "fcm-legado"])
    }

    /// Only the current user's own reference: a confirmation of anyone else, or of another token, sends nothing.
    func testLegacyLogin_openingTheApp_otherConfirmations_sendNothing() async throws {
        try storeIdentify(id: userId, reference: legacyReference)
        UserDefaults.lastPushToken = "fcm-legado"
        let mock = MockMobileIngestClient()

        for confirmed in [["user_id": "cliente-teste-2", "token": "fcm-legado"],
                          ["user_id": legacyReference, "token": "fcm-outro"]] {
            UserDefaults.lastUserTokenRegister = confirmed
            await DitoNotification(client: mock, onSent: {}).pingTokenIfStale()
        }

        XCTAssertEqual(mock.activityCallCount, 0)
    }

    func testLegacyLogin_queuedClickWithoutIdentifier_isSentWithTheAppId_andPushUserIsKept() async throws {
        try storeIdentify(id: userId, reference: legacyReference)
        for (notification, pushUser) in [("n-sem-usuario", ""), ("n-com-usuario", "cliente-teste-2")] {
            let request = DitoNotificationOpenRequest(
                platformAppKey: Dito.appKey,
                sha1Signature: Dito.signature,
                data: DitoDataNotification(from: ["user_id": pushUser, "notification": notification])
            )
            XCTAssertTrue(DitoNotificationReadDataManager().save(with: request.toString))
        }
        let mock = MockMobileIngestClient()

        await DitoRetry(client: mock).runLoadOffline()

        XCTAssertEqual(Set(mock.allActivityRequests.map(\.userID)), [userId, "cliente-teste-2"])
        XCTAssertEqual(mock.activityCallCount, 2)
    }

    func testLegacyLogin_receiveIsSentWithThePushUser() async throws {
        try storeIdentify(id: userId, reference: legacyReference)
        let mock = MockMobileIngestClient()
        Dito.testNotificationReceivedIngestClient = mock

        await Dito.awaitNotificationReceivedDelivery(
            userInfo: ["notification": "n-receive", "log_id": "l-1", "user_id": userId],
            token: "fcm-legado"
        )

        XCTAssertEqual(mock.allActivityRequests.map(\.userID), [userId])
    }

    func testLegacyLogin_identifyAgainFailing_keepsTheUserIdentified() async throws {
        try storeIdentify(id: userId, reference: legacyReference)
        let mock = MockMobileIngestClient()
        mock.shouldSucceed = false

        let result = await identify(userId, client: mock)

        XCTAssertEqual(try? result.get(), .savedLocally)
        XCTAssertEqual(DitoIdentifyOffline.shared.identityState, .identified(userId))
    }

    // MARK: - Reading never writes

    /// The correction happens on read only, so it cannot overwrite an identify being saved at the same time.
    func testLegacyLogin_readingDoesNotRewriteTheStoredIdentify() throws {
        try storeIdentify(id: userId, reference: legacyReference)

        _ = DitoIdentifyOffline.shared.identityState

        XCTAssertEqual(try storedReference(), legacyReference)
    }

    func testLegacyLogin_readsConcurrentWithAnotherLogin_keepTheNewUser() throws {
        for round in 0..<50 {
            try storeIdentify(id: userId, reference: legacyReference)
            let newUser = "cliente-novo-\(round)"
            DispatchQueue.concurrentPerform(iterations: 16) { index in
                if index == 8 {
                    DitoIdentifyDataManager.shared.save(id: newUser, reference: newUser, json: nil, send: true)
                } else {
                    _ = DitoIdentifyOffline.shared.identityState
                }
            }
            XCTAssertEqual(DitoIdentifyOffline.shared.identityState, .identified(newUser))
        }
    }

    // MARK: - User switch and logout

    func testLegacyLogin_identifyOfAnotherUser_replacesIt() async throws {
        try storeIdentify(id: userId, reference: legacyReference)
        let mock = MockMobileIngestClient()

        _ = await identify("cliente-teste-2", client: mock)

        XCTAssertEqual(DitoIdentifyOffline.shared.identityState, .identified("cliente-teste-2"))
        XCTAssertEqual(try storedReference(), "cliente-teste-2")
    }

    func testLegacyLogin_identifyOfAnotherUserFailing_isPending() async throws {
        try storeIdentify(id: userId, reference: legacyReference)
        let mock = MockMobileIngestClient()
        mock.shouldSucceed = false

        _ = await identify("cliente-teste-2", client: mock)

        XCTAssertEqual(DitoIdentifyOffline.shared.identityState, .pending)
    }

    func testLegacyLogin_logout_isAnonymous() async throws {
        try storeIdentify(id: userId, reference: legacyReference)
        let mock = MockMobileIngestClient()

        Dito.logout()
        await track("depois-do-logout", client: mock)

        XCTAssertEqual(DitoIdentifyOffline.shared.identityState, .anonymous)
        XCTAssertEqual(sentTracks(mock), ["": ["depois-do-logout"]])
    }

    // MARK: - Unchanged states

    func testNewInstall_isAnonymous() {
        XCTAssertEqual(DitoIdentifyOffline.shared.identityState, .anonymous)
    }

    func testLoginOf390_isUnchanged() async throws {
        try storeIdentify(id: userId, reference: userId)
        UserDefaults.lastPushToken = "fcm-390"
        UserDefaults.lastUserTokenRegister = ["user_id": userId, "token": "fcm-390"]
        UserDefaults.lastTokenConfirmedAt = Date()
        let mock = MockMobileIngestClient()

        await register("fcm-390", client: mock)

        XCTAssertEqual(DitoIdentifyOffline.shared.identityState, .identified(userId))
        XCTAssertEqual(mock.activityCallCount, 0, "token já confirmado não é registrado de novo")
    }

    func testUnconfirmedIdentify_staysPending() throws {
        try storeIdentify(id: userId, reference: nil, send: false)
        XCTAssertEqual(DitoIdentifyOffline.shared.identityState, .pending)

        try storeIdentify(id: userId, reference: "", send: true)
        XCTAssertEqual(DitoIdentifyOffline.shared.identityState, .pending)
    }

    func testStoredIdentifyWithoutId_keepsTheReference() throws {
        for id in [nil, ""] as [String?] {
            try storeIdentify(id: id, reference: "referencia-sem-id")
            XCTAssertEqual(DitoIdentifyOffline.shared.identityState, .identified("referencia-sem-id"))
        }
        UserDefaults.identify = nil
    }
}
#endif
