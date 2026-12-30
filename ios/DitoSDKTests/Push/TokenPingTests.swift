import UIKit
import XCTest
@testable import DitoSDK

#if DEBUG
final class TokenPingTests: XCTestCase {

    private let base = Date(timeIntervalSince1970: 1_800_000_000)
    private let week: TimeInterval = 7 * 24 * 60 * 60

    override func setUp() {
        super.setUp()
        Dito.resetFacadeIsolationState()
        TestHelpers.resetAllState()
        Dito.appKey = "unit-token-ping-app-key"
        Dito.signature = "unit-token-ping-signature"
        Dito.bundleId = "br.com.dito.sdk.unit.tests"
        DeviceIdProvider.setForTests("device-token-ping-1")
    }

    override func tearDown() {
        DitoNotification.testMobileIngestClient = nil
        Dito.resetFacadeIsolationState()
        TestHelpers.resetAllState()
        super.tearDown()
    }

    // MARK: - Helpers

    private func identify(_ userId: String) {
        XCTAssertTrue(DitoIdentifyDataManager.shared.save(id: userId, reference: userId, json: nil, send: true))
    }

    private func confirm(_ token: String, as state: DitoIdentityState, at date: Date?) {
        UserDefaults.lastPushToken = token
        UserDefaults.lastUserTokenRegister = DitoNotification.confirmation(of: token, for: state)
        UserDefaults.lastTokenConfirmedAt = date
    }

    private func setNow(_ date: Date) {
        DitoNotification.wallNow = { date }
    }

    private enum Sent: Equatable {
        case register(String)
        case ping(String)
        case unregister(String)
    }

    private func tokenActivities(_ mock: MockMobileIngestClient) -> [(userId: String, sent: Sent)] {
        mock.allActivityRequests.flatMap { request in
            request.activities.compactMap { activity -> (userId: String, sent: Sent)? in
                switch activity.activity {
                case .tokenRegister(let reg)?: return (request.userID, .register(reg.token))
                case .tokenPing(let ping)?: return (request.userID, .ping(ping.token))
                case .tokenUnregister(let unreg)?: return (request.userID, .unregister(unreg.token))
                default: return nil
                }
            }
        }
    }

    @discardableResult
    private func registerAndWait(_ sut: DitoNotification, token: String) async -> DitoOperationStatus? {
        await withCheckedContinuation { (cont: CheckedContinuation<DitoOperationStatus?, Never>) in
            sut.registerToken(token: token) { cont.resume(returning: try? $0.get()) }
        }
    }

    private func waitUntil(timeout: TimeInterval = 10, _ condition: () -> Bool) async {
        let deadline = Date().addingTimeInterval(timeout)
        while !condition(), Date() < deadline {
            try? await Task.sleep(nanoseconds: 25_000_000)
        }
        XCTAssertTrue(condition(), "timeout à espera da condição")
    }

    // MARK: - Mapper

    func testMapTokenPing_buildsPingWithTokenAndFcmProvider() {
        let request = DitoTokenRequest(platformAppKey: "k", sha1Signature: "s", token: "fcm-map-ping")

        let activity = ActivityMapper().mapTokenPing(request)

        XCTAssertEqual(activity.type, .activityRegister)
        XCTAssertFalse(activity.id.isEmpty)
        XCTAssertTrue(activity.hasTimestamp)
        guard case .tokenPing(let ping)? = activity.activity else {
            return XCTFail("esperado tokenPing, obtido \(String(describing: activity.activity))")
        }
        XCTAssertEqual(ping.token, "fcm-map-ping")
        XCTAssertEqual(ping.provider, .providerFcm)
    }

    // MARK: - Periodic ping

    func testIdentifiedConfirmationOlderThanSevenDays_sendsOnePingAndUpdatesDate() async {
        let userId = "uid-ping-stale-1"
        identify(userId)
        confirm("fcm-ping-stale", as: .identified(userId), at: base)
        setNow(base.addingTimeInterval(week + 1))
        let mock = MockMobileIngestClient()

        await DitoNotification(client: mock).pingTokenIfStale()

        XCTAssertEqual(mock.activityCallCount, 1)
        let sent = tokenActivities(mock)
        XCTAssertEqual(sent.map { $0.userId }, [userId])
        XCTAssertEqual(sent.map { $0.sent }, [.ping("fcm-ping-stale")])
        XCTAssertEqual(mock.lastActivityRequest?.activities.first?.tokenPing.provider, .providerFcm)
        XCTAssertEqual(UserDefaults.lastUserTokenRegister, ["user_id": userId, "token": "fcm-ping-stale"])
        XCTAssertEqual(UserDefaults.lastTokenConfirmedAt, base.addingTimeInterval(week + 1))
        XCTAssertNil(DitoNotificationRegisterDataManager().fetch)
    }

    func testConfirmationExactlySevenDaysOld_sendsNothing() async {
        let userId = "uid-ping-exact-1"
        identify(userId)
        confirm("fcm-ping-exact", as: .identified(userId), at: base)
        setNow(base.addingTimeInterval(week))
        let mock = MockMobileIngestClient()

        await DitoNotification(client: mock).pingTokenIfStale()

        XCTAssertEqual(mock.activityCallCount, 0)
        XCTAssertEqual(UserDefaults.lastTokenConfirmedAt, base)
    }

    func testConfirmationYoungerThanSevenDays_sendsNothing() async {
        let userId = "uid-ping-fresh-1"
        identify(userId)
        confirm("fcm-ping-fresh", as: .identified(userId), at: base)
        setNow(base.addingTimeInterval(week - 1))
        let mock = MockMobileIngestClient()

        await DitoNotification(client: mock).pingTokenIfStale()

        XCTAssertEqual(mock.activityCallCount, 0)
        XCTAssertEqual(UserDefaults.lastTokenConfirmedAt, base)
    }

    func testConfirmationDateInTheFuture_sendsOnePingAndRewritesDate() async {
        let userId = "uid-ping-future-1"
        identify(userId)
        confirm("fcm-ping-future", as: .identified(userId), at: base.addingTimeInterval(60))
        setNow(base)
        let mock = MockMobileIngestClient()

        await DitoNotification(client: mock).pingTokenIfStale()
        await DitoNotification(client: mock).pingTokenIfStale()

        XCTAssertEqual(tokenActivities(mock).map { $0.sent }, [.ping("fcm-ping-future")])
        XCTAssertEqual(UserDefaults.lastTokenConfirmedAt, base)
    }

    func testAnonymousConfirmationOlderThanSevenDays_pingsAnonymously() async {
        confirm("fcm-ping-anon", as: .anonymous, at: base)
        setNow(base.addingTimeInterval(week + 1))
        let mock = MockMobileIngestClient()

        await DitoNotification(client: mock).pingTokenIfStale()

        XCTAssertEqual(mock.activityCallCount, 1)
        let sent = tokenActivities(mock)
        XCTAssertEqual(sent.map { $0.userId }, [""])
        XCTAssertEqual(sent.map { $0.sent }, [.ping("fcm-ping-anon")])
        XCTAssertEqual(UserDefaults.lastUserTokenRegister, ["anonymous": "true", "token": "fcm-ping-anon"])
        XCTAssertEqual(UserDefaults.lastTokenConfirmedAt, base.addingTimeInterval(week + 1))
    }

    func testWithoutLastToken_sendsNothing() async {
        let userId = "uid-ping-no-token-1"
        identify(userId)
        confirm("fcm-ping-no-token", as: .identified(userId), at: base)
        UserDefaults.lastPushToken = nil
        setNow(base.addingTimeInterval(week * 2))
        let mock = MockMobileIngestClient()

        await DitoNotification(client: mock).pingTokenIfStale()

        XCTAssertEqual(mock.activityCallCount, 0)
    }

    func testLastTokenDiffersFromConfirmed_sendsNothing() async {
        let userId = "uid-ping-other-token-1"
        identify(userId)
        confirm("fcm-ping-confirmed-old", as: .identified(userId), at: base)
        UserDefaults.lastPushToken = "fcm-ping-newer"
        setNow(base.addingTimeInterval(week * 2))
        let mock = MockMobileIngestClient()

        await DitoNotification(client: mock).pingTokenIfStale()

        XCTAssertEqual(mock.activityCallCount, 0)
    }

    func testTokenConfirmedForAnotherIdentity_sendsNothing() async {
        identify("uid-ping-current-1")
        confirm("fcm-ping-other-user", as: .identified("uid-ping-previous-1"), at: base)
        setNow(base.addingTimeInterval(week * 2))
        let mock = MockMobileIngestClient()

        await DitoNotification(client: mock).pingTokenIfStale()

        // Anonymous confirmation, now identified: also not the current identity.
        confirm("fcm-ping-other-user", as: .anonymous, at: base)
        await DitoNotification(client: mock).pingTokenIfStale()

        XCTAssertEqual(mock.activityCallCount, 0)
    }

    func testPendingIdentify_sendsNothing() async {
        let userId = "uid-ping-pending-1"
        confirm("fcm-ping-pending", as: .identified(userId), at: base)
        XCTAssertTrue(DitoIdentifyDataManager.shared.save(id: userId, reference: nil, json: nil, send: false))
        setNow(base.addingTimeInterval(week * 2))
        let mock = MockMobileIngestClient()

        await DitoNotification(client: mock).pingTokenIfStale()

        XCTAssertEqual(mock.activityCallCount, 0)
    }

    func testConfirmationFromOlderSdkWithoutDate_pingsOnce() async {
        let userId = "uid-ping-legacy-1"
        identify(userId)
        confirm("fcm-ping-legacy", as: .identified(userId), at: nil)
        setNow(base)
        let mock = MockMobileIngestClient()

        await DitoNotification(client: mock).pingTokenIfStale()
        await DitoNotification(client: mock).pingTokenIfStale()

        XCTAssertEqual(tokenActivities(mock).map { $0.sent }, [.ping("fcm-ping-legacy")])
        XCTAssertEqual(UserDefaults.lastTokenConfirmedAt, base)
    }

    func testPingFails_keepsDateQueuesNothing_andNextTriggerTriesAgain() async {
        let userId = "uid-ping-fails-1"
        identify(userId)
        confirm("fcm-ping-fails", as: .identified(userId), at: base)
        let now = base.addingTimeInterval(week + 1)
        setNow(now)
        let mock = MockMobileIngestClient()
        mock.shouldSucceed = false

        await DitoNotification(client: mock).pingTokenIfStale()

        XCTAssertEqual(mock.activityCallCount, 1)
        XCTAssertEqual(UserDefaults.lastTokenConfirmedAt, base)
        XCTAssertNil(DitoNotificationRegisterDataManager().fetch)

        mock.shouldSucceed = true
        await DitoNotification(client: mock).pingTokenIfStale()

        XCTAssertEqual(tokenActivities(mock).map { $0.sent }, [.ping("fcm-ping-fails"), .ping("fcm-ping-fails")])
        XCTAssertEqual(UserDefaults.lastTokenConfirmedAt, now)
    }

    func testConcurrentTriggers_sendOnePing() async {
        let userId = "uid-ping-concurrent-1"
        identify(userId)
        confirm("fcm-ping-concurrent", as: .identified(userId), at: base)
        setNow(base.addingTimeInterval(week + 1))
        let mock = MockMobileIngestClient()
        let slow = SlowClient(mock)

        async let first = DitoNotification(client: slow).pingTokenIfStale()
        async let second = DitoNotification(client: slow).pingTokenIfStale()
        _ = await (first, second)
        await DitoNotification(client: slow).pingTokenIfStale()

        XCTAssertEqual(tokenActivities(mock).map { $0.sent }, [.ping("fcm-ping-concurrent")])
    }

    func testLogout_clearsConfirmationAndDoesNotPing() async {
        let userId = "uid-ping-logout-1"
        identify(userId)
        confirm("fcm-ping-logout", as: .identified(userId), at: base)
        setNow(base.addingTimeInterval(week * 2))

        Dito.logout()
        let mock = MockMobileIngestClient()
        await DitoNotification(client: mock).pingTokenIfStale()

        XCTAssertNil(UserDefaults.lastUserTokenRegister)
        XCTAssertNil(UserDefaults.lastTokenConfirmedAt)
        XCTAssertEqual(mock.activityCallCount, 0)
    }

    func testUnregister_clearsConfirmationDate() async {
        let userId = "uid-ping-unregister-1"
        identify(userId)
        confirm("fcm-ping-unregister", as: .identified(userId), at: base)

        await withCheckedContinuation { (cont: CheckedContinuation<Void, Never>) in
            DitoNotification(client: MockMobileIngestClient()).unregisterToken(token: "fcm-ping-unregister") { _ in
                cont.resume()
            }
        }

        XCTAssertNil(UserDefaults.lastUserTokenRegister)
        XCTAssertNil(UserDefaults.lastTokenConfirmedAt)
    }

    func testWillEnterForeground_pingsStaleToken() async {
        let userId = "uid-ping-foreground-1"
        identify(userId)
        confirm("fcm-ping-foreground", as: .identified(userId), at: base)
        setNow(base.addingTimeInterval(week + 1))
        let mock = MockMobileIngestClient()
        DitoNotification.testMobileIngestClient = mock
        Dito.setReachabilityConnectionOverrideForTests(.wifi)

        await MainActor.run {
            Dito.shared.applicationWillEnterForeground(Notification(name: UIApplication.willEnterForegroundNotification))
        }

        await waitUntil { mock.activityCallCount == 1 }
        XCTAssertEqual(tokenActivities(mock).map { $0.sent }, [.ping("fcm-ping-foreground")])
    }

    func testWillEnterForegroundOffline_doesNotPing() async throws {
        let userId = "uid-ping-foreground-offline-1"
        identify(userId)
        confirm("fcm-ping-foreground-offline", as: .identified(userId), at: base)
        setNow(base.addingTimeInterval(week + 1))
        let mock = MockMobileIngestClient()
        DitoNotification.testMobileIngestClient = mock
        Dito.setReachabilityConnectionOverrideForTests(.unavailable)

        await MainActor.run {
            Dito.shared.applicationWillEnterForeground(Notification(name: UIApplication.willEnterForegroundNotification))
        }
        try await Task.sleep(nanoseconds: 300_000_000)

        XCTAssertEqual(mock.activityCallCount, 0)
    }

    func testConfigure_pingsStaleToken() async {
        let userId = "uid-ping-configure-1"
        identify(userId)
        confirm("fcm-ping-configure", as: .identified(userId), at: base)
        setNow(base.addingTimeInterval(week + 1))
        let mock = MockMobileIngestClient()
        DitoNotification.testMobileIngestClient = mock

        Dito.configure(appKey: "unit-token-ping-app-key", appSecret: "unit-token-ping-secret")

        await waitUntil { mock.activityCallCount == 1 }
        XCTAssertEqual(tokenActivities(mock).map { $0.sent }, [.ping("fcm-ping-configure")])
    }

    // MARK: - registerToken

    func testIdentifiedRegisterOfConfirmedTokenWithinSevenDays_sendsNothing_newTokenSendsRegister() async {
        let userId = "uid-ping-register-1"
        identify(userId)
        setNow(base)
        let mock = MockMobileIngestClient()
        let sut = DitoNotification(client: mock)

        await registerAndWait(sut, token: "fcm-ping-register-a")
        XCTAssertEqual(UserDefaults.lastUserTokenRegister, ["user_id": userId, "token": "fcm-ping-register-a"])
        XCTAssertEqual(UserDefaults.lastTokenConfirmedAt, base)
        setNow(base.addingTimeInterval(week))
        let repeated = await registerAndWait(sut, token: "fcm-ping-register-a")
        XCTAssertEqual(repeated, .sent)
        XCTAssertEqual(mock.activityCallCount, 1)
        XCTAssertEqual(UserDefaults.lastTokenConfirmedAt, base)
        await registerAndWait(sut, token: "fcm-ping-register-b")

        let sent = tokenActivities(mock)
        XCTAssertEqual(sent.map { $0.userId }, [userId, userId])
        XCTAssertEqual(sent.map { $0.sent }, [.register("fcm-ping-register-a"), .register("fcm-ping-register-b")])
        XCTAssertEqual(UserDefaults.lastUserTokenRegister, ["user_id": userId, "token": "fcm-ping-register-b"])
        XCTAssertEqual(UserDefaults.lastTokenConfirmedAt, base.addingTimeInterval(week))
        XCTAssertNil(DitoNotificationRegisterDataManager().fetch)
    }

    func testIdentifiedRegisterOfConfirmedTokenOlderThanSevenDays_sendsOnePing() async {
        let userId = "uid-ping-register-stale-1"
        identify(userId)
        confirm("fcm-ping-register-stale", as: .identified(userId), at: base)
        setNow(base.addingTimeInterval(week + 1))
        let mock = MockMobileIngestClient()

        let result = await registerAndWait(DitoNotification(client: mock), token: "fcm-ping-register-stale")

        XCTAssertEqual(result, .sent)
        let sent = tokenActivities(mock)
        XCTAssertEqual(sent.map { $0.userId }, [userId])
        XCTAssertEqual(sent.map { $0.sent }, [.ping("fcm-ping-register-stale")])
        XCTAssertEqual(UserDefaults.lastTokenConfirmedAt, base.addingTimeInterval(week + 1))
    }

    func testAnonymousRegisterOfConfirmedToken_withinSevenDaysNothing_afterSevenDaysOnePing() async {
        setNow(base)
        let mock = MockMobileIngestClient()
        let sut = DitoNotification(client: mock)

        await registerAndWait(sut, token: "fcm-ping-register-anon")
        await registerAndWait(sut, token: "fcm-ping-register-anon")
        setNow(base.addingTimeInterval(week + 1))
        await registerAndWait(sut, token: "fcm-ping-register-anon")

        let sent = tokenActivities(mock)
        XCTAssertEqual(sent.map { $0.userId }, ["", ""])
        XCTAssertEqual(sent.map { $0.sent }, [.register("fcm-ping-register-anon"), .ping("fcm-ping-register-anon")])
        XCTAssertEqual(UserDefaults.lastUserTokenRegister, ["anonymous": "true", "token": "fcm-ping-register-anon"])
        XCTAssertEqual(UserDefaults.lastTokenConfirmedAt, base.addingTimeInterval(week + 1))
    }

    func testRegisterOfConfirmedToken_pingFails_queuesNothingAndKeepsDate() async {
        let userId = "uid-ping-register-fails-1"
        identify(userId)
        confirm("fcm-ping-register-fails", as: .identified(userId), at: base)
        setNow(base.addingTimeInterval(week + 1))
        let mock = MockMobileIngestClient()
        mock.shouldSucceed = false

        await registerAndWait(DitoNotification(client: mock), token: "fcm-ping-register-fails")

        XCTAssertEqual(tokenActivities(mock).map { $0.sent }, [.ping("fcm-ping-register-fails")])
        XCTAssertNil(DitoNotificationRegisterDataManager().fetch)
        XCTAssertEqual(UserDefaults.lastUserTokenRegister, ["user_id": userId, "token": "fcm-ping-register-fails"])
        XCTAssertEqual(UserDefaults.lastTokenConfirmedAt, base)
    }

    func testRegisterAlongsideConfigureOnEighthDay_sendsOnePing() async throws {
        let userId = "uid-ping-register-configure-1"
        identify(userId)
        confirm("fcm-ping-register-configure", as: .identified(userId), at: base)
        setNow(base.addingTimeInterval(week + 1))
        let mock = MockMobileIngestClient()
        let slow = SlowClient(mock)
        DitoNotification.testMobileIngestClient = slow

        Dito.configure(appKey: "unit-token-ping-app-key", appSecret: "unit-token-ping-secret")
        await registerAndWait(DitoNotification(client: slow), token: "fcm-ping-register-configure")
        await waitUntil { mock.activityCallCount == 1 }
        try await Task.sleep(nanoseconds: 300_000_000)

        XCTAssertEqual(tokenActivities(mock).map { $0.sent }, [.ping("fcm-ping-register-configure")])
    }

    // MARK: - Token confirmed for the reference a login of 3.2.1 or earlier left

    private func confirmForLegacyReference(_ token: String, userId: String) {
        UserDefaults.identify = IdentifyDefaults(id: userId, json: nil, reference: "abcde\(userId)", send: true)
        confirm(token, as: .identified("abcde\(userId)"), at: base)
        setNow(base.addingTimeInterval(60))
    }

    func testLegacyConfirmation_registerAlongsideConfigure_registersOnce() async throws {
        let userId = "uid-legacy-register-configure-1"
        let token = "fcm-legacy-register-configure"
        confirmForLegacyReference(token, userId: userId)
        let mock = MockMobileIngestClient()
        let slow = SlowClient(mock)
        DitoNotification.testMobileIngestClient = slow

        Dito.configure(appKey: "unit-token-ping-app-key", appSecret: "unit-token-ping-secret")
        await registerAndWait(DitoNotification(client: slow), token: token)
        await waitUntil { mock.activityCallCount == 1 }
        try await Task.sleep(nanoseconds: 300_000_000)

        XCTAssertEqual(tokenActivities(mock).map { $0.sent }, [.register(token)])
        XCTAssertEqual(mock.allActivityRequests.map(\.userID), [userId])
    }

    func testLegacyConfirmation_registerFailing_isNotQueued_andGoesOnceOnTheNextOpen() async throws {
        let userId = "uid-legacy-register-offline-1"
        let token = "fcm-legacy-register-offline"
        confirmForLegacyReference(token, userId: userId)
        let mock = MockMobileIngestClient()
        mock.shouldSucceed = false

        await registerAndWait(DitoNotification(client: mock, onSent: {}), token: token)
        try await Task.sleep(nanoseconds: 100_000_000)
        XCTAssertNil(DitoNotificationOffline().getNotificationRegister)

        mock.reset()
        await DitoRetry(client: mock).runLoadOffline()
        await DitoNotification(client: mock, onSent: {}).pingTokenIfStale()

        XCTAssertEqual(tokenActivities(mock).map { $0.sent }, [.register(token)])
        XCTAssertEqual(mock.allActivityRequests.map(\.userID), [userId])
    }

    /// 3.8.0 and 3.8.1 queued a failed register even when the token was already confirmed.
    func testLegacyConfirmation_registerLeftInTheQueue_isNotSentAgain() async throws {
        let userId = "uid-legacy-register-queued-1"
        let token = "fcm-legacy-register-queued"
        confirmForLegacyReference(token, userId: userId)
        let request = DitoTokenRequest(platformAppKey: Dito.appKey, sha1Signature: Dito.signature, token: token)
        XCTAssertTrue(DitoNotificationRegisterDataManager().save(with: request.toString, retry: 0))
        let mock = MockMobileIngestClient()

        await DitoNotification(client: mock, onSent: {}).pingTokenIfStale()
        await DitoRetry(client: mock).runLoadOffline()

        XCTAssertEqual(tokenActivities(mock).map { $0.sent }, [.register(token)])
    }

    func testUnregisterWhilePingInFlight_reachesIngestAfterPing() async throws {
        let userId = "uid-ping-unregister-race-1"
        let token = "fcm-ping-unregister-race"
        identify(userId)
        confirm(token, as: .identified(userId), at: base)
        setNow(base.addingTimeInterval(week + 1))
        let mock = MockMobileIngestClient()

        let slow = SlowClient(mock)
        let ping = Task { await DitoNotification(client: slow).pingTokenIfStale() }
        await waitUntil { slow.received == 1 }
        await withCheckedContinuation { (cont: CheckedContinuation<Void, Never>) in
            DitoNotification(client: mock).unregisterToken(token: token) { _ in cont.resume() }
        }
        _ = await ping.value

        XCTAssertEqual(tokenActivities(mock).map { $0.sent }, [.ping(token), .unregister(token)])
        XCTAssertNil(UserDefaults.lastUserTokenRegister)
        XCTAssertNil(UserDefaults.lastTokenConfirmedAt)
    }

    func testTokenConfirmedAnonymously_registerAfterLogin_sendsRegisterWithUser() async {
        setNow(base)
        let mock = MockMobileIngestClient()
        let sut = DitoNotification(client: mock)
        await registerAndWait(sut, token: "fcm-ping-anon-then-user")
        let userId = "uid-ping-anon-then-user-1"
        identify(userId)

        await registerAndWait(sut, token: "fcm-ping-anon-then-user")

        let sent = tokenActivities(mock)
        XCTAssertEqual(sent.map { $0.userId }, ["", userId])
        XCTAssertEqual(sent.map { $0.sent }, [.register("fcm-ping-anon-then-user"), .register("fcm-ping-anon-then-user")])
    }

    // MARK: - Retry

    func testRetryOfIdentifiedRegister_recordsConfirmationDate() async {
        let userId = "uid-ping-retry-1"
        let token = "fcm-ping-retry"
        identify(userId)
        UserDefaults.lastPushToken = token
        XCTAssertTrue(DitoNotificationRegisterDataManager().save(
            with: DitoTokenRequest(platformAppKey: Dito.appKey, sha1Signature: Dito.signature, token: token).toString,
            retry: 0
        ))
        setNow(base)

        await DitoRetry(client: MockMobileIngestClient()).runLoadOffline()

        XCTAssertEqual(UserDefaults.lastUserTokenRegister, ["user_id": userId, "token": token])
        XCTAssertEqual(UserDefaults.lastTokenConfirmedAt, base)
    }

    func testRetryOfRegister_identityChangedDuringSend_recordsNothing() async {
        let userId = "uid-ping-retry-switch-a-1"
        let token = "fcm-ping-retry-switch"
        identify(userId)
        UserDefaults.lastPushToken = token
        XCTAssertTrue(DitoNotificationRegisterDataManager().save(
            with: DitoTokenRequest(platformAppKey: Dito.appKey, sha1Signature: Dito.signature, token: token).toString,
            retry: 0
        ))
        setNow(base)
        let client = SwitchesUserClient { self.identify("uid-ping-retry-switch-b-1") }

        await DitoRetry(client: client).runLoadOffline()

        XCTAssertEqual(client.calls, 1)
        XCTAssertNil(UserDefaults.lastUserTokenRegister)
        XCTAssertNil(UserDefaults.lastTokenConfirmedAt)
    }

    func testRetryOfAnonymousRegister_recordsAnonymousConfirmationDate() async {
        let token = "fcm-ping-retry-anon"
        UserDefaults.lastPushToken = token
        XCTAssertTrue(DitoNotificationRegisterDataManager().save(
            with: DitoTokenRequest(platformAppKey: Dito.appKey, sha1Signature: Dito.signature, token: token).toString,
            retry: 0,
            anonymous: true
        ))
        setNow(base)

        await DitoRetry(client: MockMobileIngestClient()).runLoadOffline()

        XCTAssertNil(DitoNotificationRegisterDataManager().fetch)
        XCTAssertEqual(UserDefaults.lastUserTokenRegister, ["anonymous": "true", "token": token])
        XCTAssertEqual(UserDefaults.lastTokenConfirmedAt, base)
    }
}

private final class SwitchesUserClient: MobileIngestClientProtocol, @unchecked Sendable {
    private let lock = NSLock()
    private var count = 0
    private let beforeSucceeding: () -> Void

    init(_ beforeSucceeding: @escaping () -> Void) {
        self.beforeSucceeding = beforeSucceeding
    }

    var calls: Int {
        lock.withLock { count }
    }

    func activity(_ request: Mobileingest_V1_Request) async throws -> Mobileingest_V1_Response {
        lock.withLock { count += 1 }
        beforeSucceeding()
        return Mobileingest_V1_Response()
    }
}

private final class SlowClient: MobileIngestClientProtocol, @unchecked Sendable {
    private let inner: MockMobileIngestClient
    private let lock = NSLock()
    private var count = 0

    init(_ inner: MockMobileIngestClient) {
        self.inner = inner
    }

    var received: Int {
        lock.withLock { count }
    }

    func activity(_ request: Mobileingest_V1_Request) async throws -> Mobileingest_V1_Response {
        lock.withLock { count += 1 }
        try await Task.sleep(nanoseconds: 300_000_000)
        return try await inner.activity(request)
    }
}
#endif
