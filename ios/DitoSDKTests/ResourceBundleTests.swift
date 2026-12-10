import CoreData
import XCTest
@testable import DitoSDK

/// Recursos e versão do SDK precisam ser achados tanto pelo CocoaPods (framework próprio) quanto
/// pelo SwiftPM (código dentro do app, recursos em `Bundle.module`). Rode também pelo pacote SPM
/// (`xcodebuild test` na raiz do repositório) para cobrir o ramo `#if SWIFT_PACKAGE`.
final class ResourceBundleTests: XCTestCase {

    override func setUp() {
        super.setUp()
        TestHelpers.resetAllState()
    }

    override func tearDown() {
        TestHelpers.resetAllState()
        super.tearDown()
    }

    func testCoreDataModelLoadsFromTheSDKBundle() throws {
        let container = try XCTUnwrap(
            DitoCoreDataManager.shared.persistentContainer,
            "modelo DitoDataModel não carregou: a fila offline fica desligada"
        )
        XCTAssertFalse(container.managedObjectModel.entities.isEmpty)
    }

    func testSDKVersionIsTheConstantNotTheHostBundleVersion() throws {
        XCTAssertFalse(ditoSDKVersion.isEmpty)
        XCTAssertEqual(ActivityMapper().sdkVersion, ditoSDKVersion)

        let request = try ActivityMapper().buildRequest(userId: "u", activities: [])
        XCTAssertEqual(request.sdk.version, ditoSDKVersion)
    }

    func testAppVersionIsTheHostAppVersion() throws {
        let request = try ActivityMapper().buildRequest(userId: "u", activities: [])
        XCTAssertEqual(
            request.app.version,
            Bundle.main.infoDictionary?["CFBundleShortVersionString"] as? String ?? ""
        )
    }
}
