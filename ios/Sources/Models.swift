import Foundation

struct ModelInfo: Identifiable, Hashable {
    let name: String
    let note: String
    let url: String
    let bytes: Int64
    let file: String
    let uncensored: Bool
    var id: String { file }
    /// The first model is free; the others need the one-time unlock.
    var free: Bool { file == "Qwen3-1.7B-Q4_K_M.gguf" }
}

private let hf = "https://huggingface.co/"

let catalog: [ModelInfo] = [
    ModelInfo(name: "Qwen3 1.7B", note: "quick and capable: the one to start with", url: hf + "unsloth/Qwen3-1.7B-GGUF/resolve/main/Qwen3-1.7B-Q4_K_M.gguf", bytes: 1_107_409_472, file: "Qwen3-1.7B-Q4_K_M.gguf", uncensored: false),
    ModelInfo(name: "Qwen3 4B", note: "better answers, slower; for iPhones with 8 GB or more", url: hf + "Qwen/Qwen3-4B-GGUF/resolve/main/Qwen3-4B-Q4_K_M.gguf", bytes: 2_497_280_256, file: "Qwen3-4B-Q4_K_M.gguf", uncensored: false),
    ModelInfo(name: "Qwen3 1.7B abliterated", note: "quick answers; no refusals", url: hf + "bartowski/mlabonne_Qwen3-1.7B-abliterated-GGUF/resolve/main/mlabonne_Qwen3-1.7B-abliterated-Q4_K_M.gguf", bytes: 1_107_408_832, file: "mlabonne_Qwen3-1.7B-abliterated-Q4_K_M.gguf", uncensored: true),
    ModelInfo(name: "Qwen3 4B Instruct 2507 abliterated", note: "newer 4B, no thinking phase; no refusals", url: hf + "mradermacher/Huihui-Qwen3-4B-Instruct-2507-abliterated-GGUF/resolve/main/Huihui-Qwen3-4B-Instruct-2507-abliterated.Q4_K_M.gguf", bytes: 2_497_281_312, file: "Huihui-Qwen3-4B-Instruct-2507-abliterated.Q4_K_M.gguf", uncensored: true),
    ModelInfo(name: "Gemma 3 1B abliterated", note: "very fast, simpler answers; no refusals", url: hf + "mlabonne/gemma-3-1b-it-abliterated-GGUF/resolve/main/gemma-3-1b-it-abliterated.q4_k_m.gguf", bytes: 806_057_920, file: "gemma-3-1b-it-abliterated.q4_k_m.gguf", uncensored: true),
    ModelInfo(name: "Gemma 3 4B abliterated", note: "Google's Gemma 3 with the refusals removed", url: hf + "mlabonne/gemma-3-4b-it-abliterated-GGUF/resolve/main/gemma-3-4b-it-abliterated.q4_k_m.gguf", bytes: 2_489_894_016, file: "gemma-3-4b-it-abliterated.q4_k_m.gguf", uncensored: true),
    ModelInfo(name: "Llama 3.2 3B uncensored", note: "Meta's Llama 3.2 fine-tuned to not refuse", url: hf + "bartowski/Llama-3.2-3B-Instruct-uncensored-GGUF/resolve/main/Llama-3.2-3B-Instruct-uncensored-Q4_K_M.gguf", bytes: 2_241_003_904, file: "Llama-3.2-3B-Instruct-uncensored-Q4_K_M.gguf", uncensored: true),
]

func sizeText(_ bytes: Int64) -> String {
    ByteCountFormatter.string(fromByteCount: bytes, countStyle: .file)
}

/// Downloads a model into the app's own folder (kept out of the iCloud backup), with progress.
final class ModelStore: NSObject, URLSessionDownloadDelegate {
    static let shared = ModelStore()
    private var session: URLSession!
    private var task: URLSessionDownloadTask?
    private var target: URL?
    private var onProgress: ((Int64, Int64) -> Void)?
    private var onDone: ((String?) -> Void)?

    override init() {
        super.init()
        session = URLSession(configuration: .default, delegate: self, delegateQueue: .main)
    }

    static var folder: URL {
        var base = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0].appendingPathComponent("Models", isDirectory: true)
        try? FileManager.default.createDirectory(at: base, withIntermediateDirectories: true)
        var values = URLResourceValues()
        values.isExcludedFromBackup = true
        try? base.setResourceValues(values)
        return base
    }

    func path(for m: ModelInfo) -> URL { Self.folder.appendingPathComponent(m.file) }

    func installed(_ m: ModelInfo) -> Bool { FileManager.default.fileExists(atPath: path(for: m).path) }

    func delete(_ m: ModelInfo) { try? FileManager.default.removeItem(at: path(for: m)) }

    var busy: Bool { task != nil }

    func download(_ m: ModelInfo, progress: @escaping (Int64, Int64) -> Void, done: @escaping (String?) -> Void) {
        guard task == nil, let url = URL(string: m.url) else { return }
        target = path(for: m)
        onProgress = progress
        onDone = done
        task = session.downloadTask(with: url)
        task?.resume()
    }

    func cancel() {
        task?.cancel()
        task = nil
    }

    func urlSession(_ session: URLSession, downloadTask: URLSessionDownloadTask, didWriteData bytesWritten: Int64, totalBytesWritten: Int64, totalBytesExpectedToWrite: Int64) {
        onProgress?(totalBytesWritten, totalBytesExpectedToWrite)
    }

    func urlSession(_ session: URLSession, downloadTask: URLSessionDownloadTask, didFinishDownloadingTo location: URL) {
        guard let target = target else { return }
        if let http = downloadTask.response as? HTTPURLResponse, http.statusCode != 200 {
            finish("The download server answered \(http.statusCode).")
            return
        }
        do {
            try? FileManager.default.removeItem(at: target)
            try FileManager.default.moveItem(at: location, to: target)
            finish(nil)
        } catch {
            finish(error.localizedDescription)
        }
    }

    func urlSession(_ session: URLSession, task: URLSessionTask, didCompleteWithError error: Error?) {
        if let error = error, (error as NSError).code != NSURLErrorCancelled { finish(error.localizedDescription) }
    }

    private func finish(_ problem: String?) {
        let done = onDone
        task = nil
        onProgress = nil
        onDone = nil
        done?(problem)
    }
}
