@testable import DitoSDK
import XCTest

// A marca de identify em andamento (`UserDefaults.savingState`) sobrevive ao fim do processo, mas os
// callbacks que esperam por ela ficam só na memória. O primeiro `configure()` de cada processo apaga a
// marca herdada; os seguintes (inclusive o de cada receive) não mexem nela (NOT-5785).

final class StaleIdentifyMarkTests: XCTestCase {

  override func setUp() {
    super.setUp()
    #if DEBUG
    Dito.resetFacadeIsolationState()
    Dito.resetStaleIdentifyMarkForTests()
    #endif
    setupTestEnvironment()
  }

  override func tearDown() {
    #if DEBUG
    Dito.resetFacadeIsolationState()
    #endif
    teardownTestEnvironment()
    super.tearDown()
  }

  func testFirstConfigure_dropsMarkLeftByPreviousProcess() {
    // Identify interrompido no processo anterior, há poucos segundos (dentro dos 60 s).
    DitoIdentifyOffline.shared.initiateIdentify()
    XCTAssertTrue(DitoNotificationOffline().isSaving)

    Dito.configure(appKey: "stale-mark-key", appSecret: "stale-mark-secret")

    XCTAssertFalse(DitoNotificationOffline().isSaving)
  }

  func testLaterConfigure_keepsMarkOfIdentifyInProgress() {
    Dito.configure(appKey: "stale-mark-key", appSecret: "stale-mark-secret")

    // Identify real deste processo, ainda sem resposta.
    DitoIdentifyOffline.shared.initiateIdentify()

    // configure() de novo, como no receive de uma notificação.
    Dito.shared.configure()
    Dito.configure(appKey: "stale-mark-key", appSecret: "stale-mark-secret")

    XCTAssertTrue(DitoNotificationOffline().isSaving)
  }

  func testUnregister_afterFirstConfigureWithStaleMark_callsCompletion() async {
    let mock = MockMobileIngestClient()
    Dito.testIdentifyTrackIngestClient = mock
    DitoNotification.testMobileIngestClient = mock
    addTeardownBlock {
      Dito.testIdentifyTrackIngestClient = nil
      DitoNotification.testMobileIngestClient = nil
    }
    DeviceIdProvider.setForTests("stale-mark-unregister-device")

    DitoIdentifyOffline.shared.initiateIdentify()
    Dito.configure(appKey: "stale-mark-unreg-key", appSecret: "stale-mark-unreg-secret")

    let completed = expectation(description: "completion do unregister")
    Dito.unregisterDevice(token: "fcm-stale-mark-token-1") { _ in completed.fulfill() }

    await fulfillment(of: [completed], timeout: 5)
  }
}
