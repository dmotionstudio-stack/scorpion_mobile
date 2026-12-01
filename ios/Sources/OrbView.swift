import SwiftUI
import WebKit

/// Drives the orb (or the humanoid): the same page as on the desktop and on Android, drawn in a web view from the app's own files.
final class OrbController: ObservableObject {
    weak var web: WKWebView?
    var ready = false
    var onTap: () -> Void = {}
    var onProblem: (String) -> Void = { _ in }
    var info = "not started"
    var log: [String] = []

    var state = "standby" { didSet { if oldValue != state { push() } } }
    var level = 0.0 { didSet { push() } }
    var accent = "#6C8CFF" { didSet { push() } }
    var look = "classic" {
        didSet {
            if oldValue == look { return }
            if ready {
                ready = false
                web?.load(URLRequest(url: OrbController.pageURL))
            }
        }
    }

    static let pageURL = URL(string: "scorpion://local/orb.html")!

    func push() {
        guard ready, let web = web else { return }
        let js = "window.setOrb && window.setOrb({state:'\(state)',level:\(level),accent:'\(accent)',look:'\(look)',lines:'subtle',style:'hologram',glow:'normal'})"
        web.evaluateJavaScript(js, completionHandler: nil)
    }

    func note(_ line: String) {
        log.append(String(line.prefix(300)))
        if log.count > 40 { log.removeFirst() }
    }

    func handle(_ body: String) {
        if body == "tap" {
            onTap()
        } else if body == "ready" {
            ready = true
            push()
        } else if body.hasPrefix("info:") {
            info = String(body.dropFirst(5))
        } else if body.hasPrefix("problem:") {
            let m = String(body.dropFirst(8))
            note("problem: " + m)
            onProblem(m)
        }
    }
}

/// Serves the orb files from the app's bundle at scorpion://local/. The web view never uses the network.
private final class BundleSchemeHandler: NSObject, WKURLSchemeHandler {
    func webView(_ webView: WKWebView, start task: WKURLSchemeTask) {
        guard let url = task.request.url else { return }
        var path = url.path
        if path.hasPrefix("/") { path.removeFirst() }
        if path.isEmpty { path = "orb.html" }
        let file = Bundle.main.bundleURL.appendingPathComponent("orb").appendingPathComponent(path)
        guard let data = try? Data(contentsOf: file) else {
            let r = HTTPURLResponse(url: url, statusCode: 404, httpVersion: nil, headerFields: nil)!
            task.didReceive(r)
            task.didFinish()
            return
        }
        let mime: String
        if path.hasSuffix(".js") { mime = "text/javascript" }
        else if path.hasSuffix(".html") { mime = "text/html" }
        else if path.hasSuffix(".css") { mime = "text/css" }
        else { mime = "application/octet-stream" }
        let r = HTTPURLResponse(url: url, statusCode: 200, httpVersion: "HTTP/1.1", headerFields: [
            "Content-Type": mime + "; charset=utf-8",
            "Content-Length": String(data.count),
            "Access-Control-Allow-Origin": "*",
        ])!
        task.didReceive(r)
        task.didReceive(data)
        task.didFinish()
    }

    func webView(_ webView: WKWebView, stop task: WKURLSchemeTask) {}
}

private final class MessageHandler: NSObject, WKScriptMessageHandler {
    let controller: OrbController
    init(_ c: OrbController) { controller = c }
    func userContentController(_ userContentController: WKUserContentController, didReceive message: WKScriptMessage) {
        if let body = message.body as? String { controller.handle(body) }
    }
}

struct OrbView: UIViewRepresentable {
    let controller: OrbController

    func makeUIView(context: Context) -> WKWebView {
        let config = WKWebViewConfiguration()
        config.setURLSchemeHandler(BundleSchemeHandler(), forURLScheme: "scorpion")
        let bridge = """
        window.Android = {
          tap: function () { window.webkit.messageHandlers.n.postMessage('tap'); },
          ready: function () { window.webkit.messageHandlers.n.postMessage('ready'); },
          info: function (m) { window.webkit.messageHandlers.n.postMessage('info:' + m); },
          problem: function (m) { window.webkit.messageHandlers.n.postMessage('problem:' + m); }
        };
        """
        config.userContentController.addUserScript(WKUserScript(source: bridge, injectionTime: .atDocumentStart, forMainFrameOnly: true))
        config.userContentController.add(MessageHandler(controller), name: "n")
        let web = WKWebView(frame: .zero, configuration: config)
        web.isOpaque = false
        web.backgroundColor = .clear
        web.scrollView.backgroundColor = .clear
        web.scrollView.isScrollEnabled = false
        web.scrollView.bounces = false
        controller.web = web
        web.load(URLRequest(url: OrbController.pageURL))
        return web
    }

    func updateUIView(_ uiView: WKWebView, context: Context) {}
}
