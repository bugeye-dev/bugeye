import Foundation
import Combine
import WebKit

/// Feeds a web view's visits and localStorage writes to the web history.
public final class WebViewTracker: NSObject, WKScriptMessageHandler {
    static let messageName = "bugeyeStorage"
    private static var controllerKey: UInt8 = 0

    private var sessionId: UUID?
    private let store: WebTrail

    init(store: WebTrail = .shared) {
        self.store = store
    }

    /// Adds the storage observer to a configuration; call it before creating the web view.
    public static func attach(to controller: WKUserContentController) -> WebViewTracker {
        attach(to: controller, store: .shared)
    }

    static func attach(
        to controller: WKUserContentController,
        store: WebTrail = .shared
    ) -> WebViewTracker {
        guard BugeyeHub.isAllowedInThisBuild else { return WebViewTracker(store: store) }
        // A second add of the same handler name raises, so a controller gets one tracker for good.
        if let existing = objc_getAssociatedObject(controller, &controllerKey) as? WebViewTracker {
            return existing
        }
        let tracker = WebViewTracker(store: store)
        objc_setAssociatedObject(controller, &controllerKey, tracker, .OBJC_ASSOCIATION_RETAIN_NONATOMIC)
        controller.addUserScript(
            WKUserScript(
                source: storageObserverScript,
                injectionTime: .atDocumentStart,
                forMainFrameOnly: true))
        controller.add(tracker, name: messageName)
        return tracker
    }

    /// Opens a history entry; pass `webView` to bind it to that web view. The token is never exported.
    public func started(
        url: URL, authToken: String? = nil, attributes: [String: String]? = nil, webView: WKWebView? = nil
    ) {
        guard BugeyeHub.isAllowedInThisBuild else { return }
        let id = store.startSession(
            requestedURL: url, authToken: authToken, attributes: attributes, bound: webView != nil)
        sessionId = id
        if let webView {
            let slot = WebViewSlot.of(webView)
            slot.visitId = id
            slot.isFresh = true
        }
    }

    /// Records the web view's navigations on its own visit and forwards every delegate call.
    /// Pass the app's delegate here, not to `webView.navigationDelegate`, which this replaces.
    public static func track(_ webView: WKWebView, navigationDelegate: WKNavigationDelegate? = nil) {
        track(webView, navigationDelegate: navigationDelegate, store: .shared)
    }

    static func track(_ webView: WKWebView, navigationDelegate: WKNavigationDelegate?, store: WebTrail) {
        guard BugeyeHub.isAllowedInThisBuild else { webView.navigationDelegate = navigationDelegate; return }
        TrackingNavigationDelegate.install(on: webView, host: navigationDelegate, store: store)
    }

    func navigation(_ url: URL?, phase: NavigationPhase) {
        guard let sessionId, let url else { return }
        store.navigation(url.absoluteString, phase: phase, for: sessionId)
    }

    func finished(_ url: URL?, title: String?) {
        navigation(url, phase: .finished)
        if let sessionId { store.setTitle(title, for: sessionId) }
    }

    public func userContentController(
        _ userContentController: WKUserContentController, didReceive message: WKScriptMessage
    ) {
        let sessionId = TrackingNavigationDelegate.visitId(of: message.webView, in: store) ?? sessionId
        guard let sessionId, let body = message.body as? [String: Any],
            let operation = (body["op"] as? String).flatMap(StorageOperation.init(rawValue:))
        else {
            return
        }
        store.storage(operation, key: body["key"] as? String, value: body["value"] as? String, for: sessionId)
    }

    // Never throws into the page: a reporting failure is swallowed and the original always runs.
    private static let storageObserverScript = """
        (function () {
          if (window.__bugeyeStorage) { return; }
          window.__bugeyeStorage = true;
          function report(op, key, value) {
            try {
              window.webkit.messageHandlers.\(messageName).postMessage({
                op: op,
                key: key === undefined || key === null ? null : String(key),
                value: value === undefined || value === null ? null : String(value)
              });
            } catch (e) {}
          }
          function isLocal(storage) {
            try { return storage === window.localStorage; } catch (e) { return false; }
          }
          var proto = Storage.prototype;
          var setItem = proto.setItem, removeItem = proto.removeItem, clear = proto.clear;
          proto.setItem = function (key, value) {
            if (isLocal(this)) { report('set', key, value); }
            return setItem.apply(this, arguments);
          };
          proto.removeItem = function (key) {
            if (isLocal(this)) { report('remove', key, null); }
            return removeItem.apply(this, arguments);
          };
          proto.clear = function () {
            if (isLocal(this)) { report('clear', null, null); }
            return clear.apply(this, arguments);
          };
        })();
        """
}
