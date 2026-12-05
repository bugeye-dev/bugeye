import Bugeye
import SwiftUI
import WebKit

struct WebScreen: UIViewRepresentable {
    func makeUIView(context: Context) -> WKWebView {
        let webView = WKWebView()
        WebViewTracker.track(webView, navigationDelegate: context.coordinator)
        webView.load(URLRequest(url: URL(string: "https://httpbin.org/forms/post")!))
        return webView
    }

    func updateUIView(_ webView: WKWebView, context: Context) {}

    func makeCoordinator() -> Coordinator { Coordinator() }

    final class Coordinator: NSObject, WKNavigationDelegate {}
}
