import Foundation
import ObjectiveC
import WebKit

/// What a web view owns, shared by its proxy and by `started(url:webView:)`.
final class WebViewSlot {
    private static var key: UInt8 = 0
    var visitId: UUID?
    /// Set by an explicit bind; the web view's next main-frame start keeps that visit.
    var isFresh = false

    static func of(_ webView: WKWebView) -> WebViewSlot {
        if let slot = objc_getAssociatedObject(webView, &key) as? WebViewSlot { return slot }
        let slot = WebViewSlot()
        objc_setAssociatedObject(webView, &key, slot, .OBJC_ASSOCIATION_RETAIN_NONATOMIC)
        return slot
    }
}

final class TrackingNavigationDelegate: NSObject, WKNavigationDelegate {
    // WKWebView holds its delegate weakly, so an associated object keeps the proxy alive.
    private static var retainKey: UInt8 = 0

    private weak var webView: WKWebView?
    /// The visit this web view owns, unless Clear or the trim removed it.
    var visitId: UUID? { webView.flatMap { Self.visitId(of: $0, in: store) } }
    private weak var host: WKNavigationDelegate?
    private let store: WebTrail

    init(host: WKNavigationDelegate?, store: WebTrail, webView: WKWebView? = nil) {
        self.webView = webView
        self.host = host
        self.store = store
    }

    static func install(on webView: WKWebView, host: WKNavigationDelegate?, store: WebTrail) {
        let proxy = TrackingNavigationDelegate(host: host, store: store, webView: webView)
        objc_setAssociatedObject(webView, &retainKey, proxy, .OBJC_ASSOCIATION_RETAIN_NONATOMIC)
        // WKWebView caches which delegate methods respond when this is set, so pass the host now.
        webView.navigationDelegate = proxy
    }

    // WebKit asks once, when the delegate is set, and calls these even after the weak host is gone.
    // Claimed only when the host has them, so WebKit keeps its own defaults otherwise.
    static let hostOnly: Set<Selector> = {
        var names = [
            "webView:decidePolicyForNavigationAction:decisionHandler:",
            "webView:decidePolicyForNavigationResponse:decisionHandler:",
            "webView:didFailProvisionalNavigation:withError:",
            "webView:didFailNavigation:withError:",
            "webView:didReceiveAuthenticationChallenge:completionHandler:",
            "webViewWebContentProcessDidTerminate:",
            "webView:authenticationChallenge:shouldAllowDeprecatedTLS:",
            "webView:navigationAction:didBecomeDownload:",
            "webView:navigationResponse:didBecomeDownload:"
        ]
        // Only the methods this compiler builds below, so older Xcodes don't claim what they can't answer.
        #if compiler(>=6.2)
            names.append("webView:shouldGoToBackForwardListItem:willUseInstantBack:completionHandler:")
        #endif
        #if compiler(>=6.4)
            names.append("webView:willSubmitForm:submissionHandler:")
        #endif
        return Set(names.map(NSSelectorFromString))
    }()

    override func responds(to selector: Selector!) -> Bool {
        if Self.hostOnly.contains(selector) { return host?.responds(to: selector) ?? false }
        return super.responds(to: selector) || (host?.responds(to: selector) ?? false)
    }

    override func forwardingTarget(for selector: Selector!) -> Any? {
        if let host, host.responds(to: selector) { return host }
        return super.forwardingTarget(for: selector)
    }

    static func visitId(of webView: WKWebView?, in store: WebTrail) -> UUID? {
        guard let webView, let id = WebViewSlot.of(webView).visitId, store.contains(id) else { return nil }
        return id
    }

    // Only main-frame callers pass opens: true, so a frame's own load never starts a visit.
    private func record(_ url: URL?, _ phase: NavigationPhase, opens: Bool = true) {
        guard let url else { return }
        if opens, let webView, visitId == nil || phase == .started {
            let slot = WebViewSlot.of(webView)
            if phase == .started, slot.isFresh, visitId != nil {
                slot.isFresh = false
            } else {
                slot.visitId = store.claimOrOpen(requestedURL: url, current: visitId, isStart: phase == .started)
            }
        }
        guard let visitId else { return }
        store.navigation(url.absoluteString, phase: phase, for: visitId)
    }

    private var titleWatch: NSKeyValueObservation?

    // WebKit can publish the title just after didFinish, so an empty one is watched for.
    private func recordTitle(of webView: WKWebView) {
        titleWatch = nil
        guard let id = visitId, !store.hasTitle(id) else { return }
        if let title = webView.title, !title.isEmpty { return store.setTitle(title, for: id) }
        titleWatch = webView.observe(\.title) { [weak self] webView, _ in
            guard let title = webView.title, !title.isEmpty else { return }
            self?.titleWatch = nil
            DispatchQueue.main.async { self?.store.setTitle(title, for: id) }
        }
    }

    func webView(_ webView: WKWebView, didStartProvisionalNavigation navigation: WKNavigation!) {
        record(webView.url, .started)
        host?.webView?(webView, didStartProvisionalNavigation: navigation)
    }

    func webView(_ webView: WKWebView, didReceiveServerRedirectForProvisionalNavigation navigation: WKNavigation!) {
        record(webView.url, .redirected)
        host?.webView?(webView, didReceiveServerRedirectForProvisionalNavigation: navigation)
    }

    func webView(_ webView: WKWebView, didCommit navigation: WKNavigation!) {
        record(webView.url, .committed)
        host?.webView?(webView, didCommit: navigation)
    }

    func webView(_ webView: WKWebView, didFinish navigation: WKNavigation!) {
        record(webView.url, .finished)
        recordTitle(of: webView)
        host?.webView?(webView, didFinish: navigation)
    }

    // WebKit prefers this overload, so the host's plain overload is bridged here.
    func webView(
        _ webView: WKWebView,
        decidePolicyFor navigationAction: WKNavigationAction,
        preferences: WKWebpagePreferences,
        decisionHandler: @escaping (WKNavigationActionPolicy, WKWebpagePreferences) -> Void
    ) {
        var answered = false
        let answer: (WKNavigationActionPolicy, WKWebpagePreferences) -> Void = { [weak self] policy, preferences in
            guard !answered else { return }
            answered = true
            if policy == .cancel {
                self?.record(
                    navigationAction.request.url, .blocked,
                    opens: navigationAction.targetFrame?.isMainFrame == true)
            }
            decisionHandler(policy, preferences)
        }
        guard let host else { return answer(.allow, preferences) }
        if host.webView?(
            webView, decidePolicyFor: navigationAction, preferences: preferences,
            decisionHandler: answer) != nil
        {
            return
        }
        if host.webView?(
            webView, decidePolicyFor: navigationAction,
            decisionHandler: { answer($0, preferences) }) != nil
        {
            return
        }
        answer(.allow, preferences)
    }

    // MARK: - Host only, with WebKit's answer once the host is gone

    func webView(
        _ webView: WKWebView, decidePolicyFor navigationAction: WKNavigationAction,
        decisionHandler: @escaping (WKNavigationActionPolicy) -> Void
    ) {
        if host?.webView?(webView, decidePolicyFor: navigationAction, decisionHandler: decisionHandler) == nil {
            decisionHandler(.allow)
        }
    }

    func webView(
        _ webView: WKWebView, decidePolicyFor navigationResponse: WKNavigationResponse,
        decisionHandler: @escaping (WKNavigationResponsePolicy) -> Void
    ) {
        if host?.webView?(webView, decidePolicyFor: navigationResponse, decisionHandler: decisionHandler) == nil {
            decisionHandler(navigationResponse.canShowMIMEType ? .allow : .cancel)
        }
    }

    func webView(_ webView: WKWebView, didFailProvisionalNavigation navigation: WKNavigation!, withError error: Error) {
        host?.webView?(webView, didFailProvisionalNavigation: navigation, withError: error)
    }

    func webView(_ webView: WKWebView, didFail navigation: WKNavigation!, withError error: Error) {
        host?.webView?(webView, didFail: navigation, withError: error)
    }

    func webView(
        _ webView: WKWebView, didReceive challenge: URLAuthenticationChallenge,
        completionHandler: @escaping (URLSession.AuthChallengeDisposition, URLCredential?) -> Void
    ) {
        if host?.webView?(webView, didReceive: challenge, completionHandler: completionHandler) == nil {
            completionHandler(.rejectProtectionSpace, nil)
        }
    }

    func webViewWebContentProcessDidTerminate(_ webView: WKWebView) {
        host?.webViewWebContentProcessDidTerminate?(webView)
    }

    func webView(
        _ webView: WKWebView, authenticationChallenge challenge: URLAuthenticationChallenge,
        shouldAllowDeprecatedTLS decisionHandler: @escaping (Bool) -> Void
    ) {
        if host?.webView?(webView, authenticationChallenge: challenge, shouldAllowDeprecatedTLS: decisionHandler)
            == nil
        {
            decisionHandler(false)
        }
    }

    func webView(_ webView: WKWebView, navigationAction: WKNavigationAction, didBecome download: WKDownload) {
        host?.webView?(webView, navigationAction: navigationAction, didBecome: download)
    }

    func webView(_ webView: WKWebView, navigationResponse: WKNavigationResponse, didBecome download: WKDownload) {
        host?.webView?(webView, navigationResponse: navigationResponse, didBecome: download)
    }

    #if compiler(>=6.2)
        @available(iOS 26.0, *)
        func webView(
            _ webView: WKWebView, shouldGoTo backForwardListItem: WKBackForwardListItem, willUseInstantBack: Bool,
            completionHandler: @escaping (Bool) -> Void
        ) {
            if host?.webView?(
                webView, shouldGoTo: backForwardListItem, willUseInstantBack: willUseInstantBack,
                completionHandler: completionHandler) == nil
            {
                completionHandler(true)
            }
        }
    #endif

    #if compiler(>=6.4)
        @available(iOS 27.0, *)
        func webView(
            _ webView: WKWebView, willSubmitForm formInfo: WKFormInfo, submissionHandler: @escaping () -> Void
        ) {
            if host?.webView?(webView, willSubmitForm: formInfo, submissionHandler: submissionHandler) == nil {
                submissionHandler()
            }
        }
    #endif
}
