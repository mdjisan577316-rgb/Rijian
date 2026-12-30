import ImageIO
import PhotosUI
import Security
import Shared
import UniformTypeIdentifiers

final class IosHost: NSObject, Shared.Host, PHPickerViewControllerDelegate, UIDocumentPickerDelegate {
    weak var presenter: UIViewController?
    private var photoCompletion: ((String) -> Void)?
    private var backupCompletion: ((String) -> Void)?
    private var exportDirectory: URL?

    let databasePath = URL.applicationSupportDirectory.appending(path: "rijian.db").path

    override init() {
        super.init()
        do {
            try FileManager.default.createDirectory(at: .applicationSupportDirectory,
                                                    withIntermediateDirectories: true)
        } catch {
            fatalError("无法创建日笺数据库目录：\(error)")
        }
    }

    private func keychainQuery(_ key: String) -> [String: Any] {
        [kSecClass as String: kSecClassGenericPassword,
         kSecAttrService as String: "cn.rijian.daily",
         kSecAttrAccount as String: key]
    }

    func secret(key: String) -> String? {
        var query = keychainQuery(key)
        query[kSecReturnData as String] = true
        var result: CFTypeRef?
        let status = SecItemCopyMatching(query as CFDictionary, &result)
        if status == errSecItemNotFound { return nil }
        guard status == errSecSuccess, let data = result as? Data else {
            report("无法读取钥匙串")
            return nil
        }
        return String(data: data, encoding: .utf8)
    }

    func putSecret(key: String, value: String?) {
        let query = keychainQuery(key)
        guard let value else {
            let status = SecItemDelete(query as CFDictionary)
            if status != errSecSuccess && status != errSecItemNotFound {
                report("无法删除钥匙串记录")
            }
            return
        }
        let attributes: [String: Any] = [
            kSecValueData as String: Data(value.utf8),
            kSecAttrAccessible as String: kSecAttrAccessibleWhenUnlockedThisDeviceOnly
        ]
        let item = query.merging(attributes) { _, new in new }
        var status = SecItemAdd(item as CFDictionary, nil)
        if status == errSecDuplicateItem {
            status = SecItemUpdate(query as CFDictionary, attributes as CFDictionary)
        }
        if status != errSecSuccess { report("无法写入钥匙串") }
    }

    private func report(_ message: String) {
        DispatchQueue.main.async { [weak self] in
            let alert = UIAlertController(title: message, message: nil, preferredStyle: .alert)
            alert.addAction(UIAlertAction(title: "好", style: .default))
            self?.presenter?.present(alert, animated: true)
        }
    }

    func pickImage(done: @escaping (String) -> Void) {
        DispatchQueue.main.async {
            guard let presenter = self.presenter, presenter.presentedViewController == nil else { return }
            var config = PHPickerConfiguration()
            config.filter = .images
            config.selectionLimit = 1
            config.preferredAssetRepresentationMode = .compatible
            let picker = PHPickerViewController(configuration: config)
            picker.delegate = self
            self.photoCompletion = done
            presenter.present(picker, animated: true)
        }
    }

    func picker(_ picker: PHPickerViewController, didFinishPicking results: [PHPickerResult]) {
        let done = photoCompletion
        photoCompletion = nil
        picker.dismiss(animated: true) {
            guard let provider = results.first?.itemProvider else { return }
            provider.loadFileRepresentation(forTypeIdentifier: UTType.image.identifier) { url, _ in
                guard let url else { return self.report("无法读取照片") }
                do {
                    let image = try Self.encodePhoto(url)
                    DispatchQueue.main.async { _ = done?(image) }
                } catch {
                    self.report(error.localizedDescription)
                }
            }
        }
    }

    private static func encodePhoto(_ url: URL) throws -> String {
        let size = try url.resourceValues(forKeys: [.fileSizeKey]).fileSize
        guard let size, size <= 25 * 1024 * 1024 else {
            throw NSError(domain: "Rijian", code: 1,
                          userInfo: [NSLocalizedDescriptionKey: "请选择不超过 25 MB 的照片"])
        }
        let options: [CFString: Any] = [
            kCGImageSourceCreateThumbnailFromImageAlways: true,
            kCGImageSourceCreateThumbnailWithTransform: true,
            kCGImageSourceThumbnailMaxPixelSize: 1100
        ]
        guard let source = CGImageSourceCreateWithURL(url as CFURL, nil),
              let thumbnail = CGImageSourceCreateThumbnailAtIndex(source, 0, options as CFDictionary)
        else { throw CocoaError(.fileReadCorruptFile) }
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1
        format.opaque = true
        let bounds = CGRect(x: 0, y: 0, width: thumbnail.width, height: thumbnail.height)
        let image = UIGraphicsImageRenderer(bounds: bounds, format: format).image { context in
            UIColor.white.setFill()
            context.fill(bounds)
            UIImage(cgImage: thumbnail).draw(in: bounds)
        }
        for quality: CGFloat in [0.78, 0.55, 0.35, 0.18] {
            guard let data = image.jpegData(compressionQuality: quality) else { continue }
            let result = "data:image/jpeg;base64," + data.base64EncodedString()
            if result.utf8.count <= 220_000 { return result }
        }
        throw NSError(domain: "Rijian", code: 2,
                      userInfo: [NSLocalizedDescriptionKey: "照片细节过多，请裁剪后重试"])
    }

    func importBackup(done: @escaping (String) -> Void) {
        DispatchQueue.main.async {
            guard let presenter = self.presenter, presenter.presentedViewController == nil else { return }
            let picker = UIDocumentPickerViewController(forOpeningContentTypes: [.json], asCopy: true)
            picker.delegate = self
            self.backupCompletion = done
            presenter.present(picker, animated: true)
        }
    }

    func exportBackup(text: String) {
        DispatchQueue.main.async {
            guard let presenter = self.presenter, presenter.presentedViewController == nil else { return }
            let directory = URL.temporaryDirectory.appending(path: UUID().uuidString)
            self.exportDirectory = directory
            do {
                try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
                let file = directory.appending(path: "日笺.json")
                try text.write(to: file, atomically: true, encoding: .utf8)
                let picker = UIDocumentPickerViewController(forExporting: [file], asCopy: true)
                picker.delegate = self
                presenter.present(picker, animated: true)
            } catch {
                self.clearDocumentRequest()
                self.report("无法导出备份")
            }
        }
    }

    func documentPicker(_ controller: UIDocumentPickerViewController, didPickDocumentsAt urls: [URL]) {
        defer { clearDocumentRequest() }
        guard let done = backupCompletion, let file = urls.first else { return }
        defer { try? FileManager.default.removeItem(at: file) }
        do {
            _ = done(try String(contentsOf: file, encoding: .utf8))
        } catch {
            report("无法读取备份，请选择 UTF-8 格式的 JSON 文件")
        }
    }

    func documentPickerWasCancelled(_ controller: UIDocumentPickerViewController) {
        clearDocumentRequest()
    }

    private func clearDocumentRequest() {
        backupCompletion = nil
        if let exportDirectory { try? FileManager.default.removeItem(at: exportDirectory) }
        exportDirectory = nil
    }
}
