import SwiftUI
import WebKit

struct WebCabinet: UIViewRepresentable {
    let apiBaseURL: String
    let token: String
    let onLogout: () -> Void

    private var origin: URL { URL(string: apiBaseURL)!.deletingLastPathComponent() }
    func makeCoordinator() -> Coordinator { Coordinator(origin: origin, onLogout: onLogout) }
    func makeUIView(context: Context) -> WKWebView {
        let configuration = WKWebViewConfiguration()
        let controller = configuration.userContentController
        controller.add(context.coordinator, name: "cabinet")
        let quote: (String) -> String = { String(decoding: try! JSONEncoder().encode($0), as: UTF8.self) }
        let trustedOrigin = quote(origin.absoluteString.trimmingCharacters(in: CharacterSet(charactersIn: "/")))
        let bundled = Bundle.main.url(forResource: "cabinet_bridge", withExtension: "js").flatMap { try? String(contentsOf: $0, encoding: .utf8) } ?? ""
        let script = """
        if (location.origin === \(trustedOrigin)) {
          window.__APP_PLATFORM__ = 'ios';
          window.__APP_SESSION__ = \(quote(token));
          window.__APP_OPEN__ = function(url) { window.webkit.messageHandlers.cabinet.postMessage({type:'open',url:url}); };
          \(bundled)
          var nativeRemove = Storage.prototype.removeItem;
          Storage.prototype.removeItem = function(key) {
            nativeRemove.call(this,key);
            if (this === localStorage && key === 'stealthnet_client_token') window.webkit.messageHandlers.cabinet.postMessage({type:'logout'});
          };
        }
        """
        controller.addUserScript(WKUserScript(source: script, injectionTime: .atDocumentStart, forMainFrameOnly: true))
        let view = WKWebView(frame: .zero, configuration: configuration)
        view.isOpaque = false
        view.backgroundColor = UIColor(red: 16/255, green: 13/255, blue: 10/255, alpha: 1)
        view.navigationDelegate = context.coordinator
        view.uiDelegate = context.coordinator
        view.allowsBackForwardNavigationGestures = true
        view.load(URLRequest(url: origin.appendingPathComponent("cabinet/dashboard")))
        return view
    }
    func updateUIView(_ uiView: WKWebView, context: Context) { }
    static func dismantleUIView(_ uiView: WKWebView, coordinator: Coordinator) {
        uiView.stopLoading()
        uiView.configuration.userContentController.removeScriptMessageHandler(forName: "cabinet")
        uiView.navigationDelegate = nil; uiView.uiDelegate = nil
    }
    final class Coordinator: NSObject, WKNavigationDelegate, WKScriptMessageHandler, WKUIDelegate {
        let origin: URL
        let onLogout: () -> Void
        init(origin: URL, onLogout: @escaping () -> Void) { self.origin = origin; self.onLogout = onLogout }
        func userContentController(_ userContentController: WKUserContentController, didReceive message: WKScriptMessage) {
            guard message.frameInfo.isMainFrame, message.frameInfo.securityOrigin.protocol == "https",
                  message.frameInfo.securityOrigin.host == origin.host,
                  let data = message.body as? [String: String] else { return }
            if data["type"] == "logout" { onLogout() }
            if data["type"] == "open", let value = data["url"], let url = URL(string: value) { openExternal(url) }
        }
        private func sameOrigin(_ url: URL) -> Bool { url.scheme == origin.scheme && url.host == origin.host && url.port == origin.port }
        private func openExternal(_ url: URL) {
            guard ["https", "tg", "mailto"].contains(url.scheme?.lowercased() ?? "") else { return }
            UIApplication.shared.open(url)
        }
        func webView(_ webView: WKWebView, decidePolicyFor navigationAction: WKNavigationAction, decisionHandler: @escaping (WKNavigationActionPolicy) -> Void) {
            guard let url = navigationAction.request.url else { decisionHandler(.cancel); return }
            if sameOrigin(url) {
                if navigationAction.targetFrame == nil { webView.load(navigationAction.request); decisionHandler(.cancel) }
                else { decisionHandler(.allow) }
            } else { openExternal(url); decisionHandler(.cancel) }
        }
        private func presenter(_ webView: WKWebView) -> UIViewController? {
            var controller = webView.window?.rootViewController
            while let next = controller?.presentedViewController { controller = next }
            return controller
        }
        func webView(_ webView: WKWebView, runJavaScriptAlertPanelWithMessage message: String, initiatedByFrame frame: WKFrameInfo, completionHandler: @escaping () -> Void) {
            guard let presenter = presenter(webView) else { completionHandler(); return }
            let alert = UIAlertController(title: "КВН от дяди Миши", message: message, preferredStyle: .alert)
            alert.addAction(UIAlertAction(title: "Хорошо", style: .default) { _ in completionHandler() })
            presenter.present(alert, animated: true)
        }
        func webView(_ webView: WKWebView, runJavaScriptConfirmPanelWithMessage message: String, initiatedByFrame frame: WKFrameInfo, completionHandler: @escaping (Bool) -> Void) {
            guard let presenter = presenter(webView) else { completionHandler(false); return }
            let alert = UIAlertController(title: "Подтверждение", message: message, preferredStyle: .alert)
            alert.addAction(UIAlertAction(title: "Отмена", style: .cancel) { _ in completionHandler(false) })
            alert.addAction(UIAlertAction(title: "Подтвердить", style: .default) { _ in completionHandler(true) })
            presenter.present(alert, animated: true)
        }
    }
}
