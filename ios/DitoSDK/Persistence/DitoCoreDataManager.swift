import CoreData
import Foundation

class DitoCoreDataManager {

  nonisolated(unsafe) static let shared = DitoCoreDataManager()

  private let model: String = "DitoDataModel"
  private let persistentContainerQueue = DispatchQueue(label: "br.com.dito.coredata.container")
  private var storedPersistentContainer: NSPersistentContainer?
  var persistentContainer: NSPersistentContainer? {
    return persistentContainerQueue.sync {
      if let container = storedPersistentContainer {
        return container
      }
      let container = createPersistentContainer()
      storedPersistentContainer = container
      return container
    }
  }

  var viewContext: NSManagedObjectContext? {
    return persistentContainer?.viewContext
  }

  private init() {
  }

  // Pelo SwiftPM o código do SDK é compilado dentro do app, e os recursos de `resources:` vão
  // para um bundle à parte (`DitoSDK_DitoSDK.bundle`), que só o `Bundle.module` acha.
  // `Bundle(for:)` devolveria o bundle do app, sem o modelo, e a fila offline ficava desligada.
  // Pelo CocoaPods o SDK é um framework próprio e o modelo está dentro dele.
  private static var resourceBundle: Bundle {
    #if SWIFT_PACKAGE
    return Bundle.module
    #else
    return Bundle(for: DitoCoreDataManager.self)
    #endif
  }

  private func createPersistentContainer() -> NSPersistentContainer? {
    guard
      let frameworkBundle = Self.resourceBundle.url(
        forResource: self.model,
        withExtension: "momd"
      ),
      let managedObjectModel = NSManagedObjectModel(
        contentsOf: frameworkBundle
      )
    else {
      DitoLogger.error("Failed to load Core Data model '\(self.model)'")
      return nil
    }

    let container = NSPersistentContainer(
      name: self.model,
      managedObjectModel: managedObjectModel
    )

    if let storeURL = FileManager.default
      .urls(for: .applicationSupportDirectory, in: .userDomainMask)
      .first?
      .appendingPathComponent("\(self.model).sqlite")
    {
      try? FileManager.default.createDirectory(
        at: storeURL.deletingLastPathComponent(),
        withIntermediateDirectories: true
      )
      let description = NSPersistentStoreDescription(url: storeURL)
      description.shouldMigrateStoreAutomatically = true
      description.shouldInferMappingModelAutomatically = true
      description.setOption(
        true as NSNumber,
        forKey: NSPersistentHistoryTrackingKey
      )
      description.setOption(
        true as NSNumber,
        forKey: NSPersistentStoreRemoteChangeNotificationPostOptionKey
      )
      container.persistentStoreDescriptions = [description]
    } else {
      let description = container.persistentStoreDescriptions.first
      description?.setOption(
        true as NSNumber,
        forKey: NSPersistentHistoryTrackingKey
      )
      description?.setOption(
        true as NSNumber,
        forKey: NSPersistentStoreRemoteChangeNotificationPostOptionKey
      )
    }

    var loadError: Error?
    let semaphore = DispatchSemaphore(value: 0)

    container.loadPersistentStores { (storeDescription, error) in
      if let error = error {
        DitoLogger.error(
          "Failed to load persistent store: \(error.localizedDescription)"
        )
        loadError = error
      } else {
        DitoLogger.information("Persistent store loaded successfully")
      }
      semaphore.signal()
    }

    semaphore.wait()

    if loadError != nil {
      return nil
    }

    container.viewContext.automaticallyMergesChangesFromParent = true

    container.viewContext.undoManager = nil
    container.viewContext.shouldDeleteInaccessibleFaults = true

    DitoNotificationCoreDataManager.shared.setup(container: container)

    return container
  }

  func performBackgroundTask(
    _ block: @escaping (NSManagedObjectContext) -> Void
  ) {
    guard let container = persistentContainer else {
      DitoLogger.error(
        "Cannot perform background task: persistent container not available"
      )
      return
    }
    container.performBackgroundTask(block)
  }

  func newBackgroundContext() -> NSManagedObjectContext? {
    guard let container = persistentContainer else {
      DitoLogger.error(
        "Cannot create background context: persistent container not available"
      )
      return nil
    }
    let context = container.newBackgroundContext()
    context.undoManager = nil
    return context
  }
}

struct NotificationDefaults: Codable, Equatable {
  var retry: Int16
  var json: String?
  var anonymous: Bool?
}

struct IdentifyDefaults: Codable {
  var id: String?
  var json: String?
  var reference: String?
  var send: Bool

  /// The reference a login of 3.2.1 or earlier left: returned by the old API, it is not the app's id. Later versions
  /// store the id itself.
  var legacyReference: String? {
    guard let id, !id.isEmpty, let reference, !reference.isEmpty, reference != id else { return nil }
    return reference
  }
}
