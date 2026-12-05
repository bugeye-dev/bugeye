import Bugeye
import SwiftUI
import WebKit

struct WebScreen: UIViewRepresentable {
    func makeUIView(context: Context) -> WKWebView {
        let configuration = WKWebViewConfiguration()
        let tracker = WebViewTracker.attach(to: configuration.userContentController)
        let webView = WKWebView(frame: .zero, configuration: configuration)
        WebViewTracker.track(webView, navigationDelegate: context.coordinator)
        let url = URL(string: "https://httpbin.org/forms/post")!
        tracker.started(url: url, webView: webView)
        webView.load(URLRequest(url: url))
        return webView
    }

    func updateUIView(_ webView: WKWebView, context: Context) {}

    func makeCoordinator() -> Coordinator { Coordinator() }

    final class Coordinator: NSObject, WKNavigationDelegate {}
}
