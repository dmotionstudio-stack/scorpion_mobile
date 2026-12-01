import Foundation
import llama

/// llama.cpp on the phone: loads a GGUF model and writes an answer a piece at a time.
final class LlamaEngine {
    private var model: OpaquePointer?
    private var ctx: OpaquePointer?
    private var vocab: OpaquePointer?
    private let queue = DispatchQueue(label: "scorpion.llama", qos: .userInitiated)
    private var stopRequested = false

    func load(path: String, done: @escaping (Bool) -> Void) {
        queue.async {
            self.unloadNow()
            llama_backend_init()
            var mp = llama_model_default_params()
            #if targetEnvironment(simulator)
            mp.n_gpu_layers = 0
            #else
            mp.n_gpu_layers = 99
            #endif
            guard let m = llama_model_load_from_file(path, mp) else {
                DispatchQueue.main.async { done(false) }
                return
            }
            var cp = llama_context_default_params()
            cp.n_ctx = 4096
            let threads = Int32(max(2, ProcessInfo.processInfo.activeProcessorCount - 2))
            cp.n_threads = threads
            cp.n_threads_batch = threads
            guard let c = llama_init_from_model(m, cp) else {
                llama_model_free(m)
                DispatchQueue.main.async { done(false) }
                return
            }
            self.model = m
            self.ctx = c
            self.vocab = llama_model_get_vocab(m)
            DispatchQueue.main.async { done(true) }
        }
    }

    private func unloadNow() {
        if let c = ctx { llama_free(c) }
        if let m = model { llama_model_free(m) }
        ctx = nil
        model = nil
        vocab = nil
    }

    func stop() { stopRequested = true }

    /// Writes the answer to the messages (role, text), calling onPiece with each piece of text as it comes and done at the end (both on the main thread).
    func generate(messages: [(String, String)], onPiece: @escaping (String) -> Void, done: @escaping () -> Void) {
        stopRequested = false
        queue.async {
            defer { DispatchQueue.main.async { done() } }
            guard let model = self.model, let ctx = self.ctx, let vocab = self.vocab else { return }

            var cmessages: [llama_chat_message] = messages.map { pair in
                llama_chat_message(role: UnsafePointer(strdup(pair.0)), content: UnsafePointer(strdup(pair.1)))
            }
            defer {
                for m in cmessages {
                    free(UnsafeMutablePointer(mutating: m.role))
                    free(UnsafeMutablePointer(mutating: m.content))
                }
            }
            let tmpl = llama_model_chat_template(model, nil)
            var size = messages.reduce(0) { $0 + $1.0.utf8.count + $1.1.utf8.count } * 2 + 1024
            var buffer = [CChar](repeating: 0, count: size)
            var n = llama_chat_apply_template(tmpl, &cmessages, cmessages.count, true, &buffer, Int32(size))
            if Int(n) > size {
                size = Int(n) + 1
                buffer = [CChar](repeating: 0, count: size)
                n = llama_chat_apply_template(tmpl, &cmessages, cmessages.count, true, &buffer, Int32(size))
            }
            if n < 0 { return }
            let prompt = String(decoding: buffer[0..<Int(n)].map { UInt8(bitPattern: $0) }, as: UTF8.self)

            var tokens = [llama_token](repeating: 0, count: prompt.utf8.count + 16)
            let count = llama_tokenize(vocab, prompt, Int32(prompt.utf8.count), &tokens, Int32(tokens.count), true, true)
            if count <= 0 { return }
            tokens = Array(tokens[0..<Int(count)])
            if tokens.count > 3500 { tokens = Array(tokens.suffix(3500)) }

            llama_memory_clear(llama_get_memory(ctx), true)
            let ok = tokens.withUnsafeMutableBufferPointer { p -> Bool in
                llama_decode(ctx, llama_batch_get_one(p.baseAddress, Int32(p.count))) == 0
            }
            if !ok { return }

            let chain = llama_sampler_chain_init(llama_sampler_chain_default_params())
            llama_sampler_chain_add(chain, llama_sampler_init_top_k(40))
            llama_sampler_chain_add(chain, llama_sampler_init_top_p(0.9, 1))
            llama_sampler_chain_add(chain, llama_sampler_init_temp(0.7))
            llama_sampler_chain_add(chain, llama_sampler_init_dist(UInt32.random(in: 0...UInt32.max)))
            defer { llama_sampler_free(chain) }

            var pending = Data()
            var produced = 0
            while produced < 1024 && !self.stopRequested {
                var token = llama_sampler_sample(chain, ctx, -1)
                if llama_vocab_is_eog(vocab, token) { break }
                var piece = [CChar](repeating: 0, count: 256)
                let len = llama_token_to_piece(vocab, token, &piece, 256, 0, true)
                if len > 0 {
                    pending.append(contentsOf: piece[0..<Int(len)].map { UInt8(bitPattern: $0) })
                    if let text = String(data: pending, encoding: .utf8) {
                        pending.removeAll()
                        DispatchQueue.main.async { onPiece(text) }
                    }
                }
                produced += 1
                let r = withUnsafeMutablePointer(to: &token) { llama_decode(ctx, llama_batch_get_one($0, 1)) }
                if r != 0 { break }
            }
        }
    }
}
