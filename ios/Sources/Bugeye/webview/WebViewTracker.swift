import Foundation
import Combine
import WebKit

/// Records a web view's navigations and localStorage writes into the WebView history.
/// Create one per web view with `attach(to:)`, then report lifecycle events from the web view's
/// navigation delegate.
public final class WebViewTracker: NSObject, WKScriptMessageHandler {
    static let messageName = "bugeyeStorage"

    private var sessionId: UUID?
    private let store: WebTrail

    init(store: WebTrail = .shared) {
        self.store = store
    }

    /// Adds the storage observer to a web view's configuration, before the web view is created.
    /// The content controller retains the tracker; the tracker holds no reference back, so there
    /// is no cycle.
    public static func attach(to controller: WKUserContentController) -> WebViewTracker {
        attach(to: controller, store: .shared)
    }

    static func attach(to controller: WKUserContentController,
                       store: WebTrail = .shared) -> WebViewTracker {
        let tracker = WebViewTracker(store: store)
        controller.addUserScript(WKUserScript(source: storageObserverScript,
                                              injectionTime: .atDocumentStart,
                                              forMainFrameOnly: true))
        controller.add(tracker, name: messageName)
        return tracker
    }

    /// Starts a new history entry. `authToken` is shown in the entry if the page was opened with one.
    public func started(url: URL, authToken: String? = nil) {
        sessionId = store.startSession(requestedURL: url, authToken: authToken)
    }

    public func navigation(_ url: URL?, phase: NavigationPhase) {
        guard let sessionId, let url else { return }
        store.navigation(url.absoluteString, phase: phase, for: sessionId)
    }

    public func finished(_ url: URL?, title: String?) {
        navigation(url, phase: .finished)
        if let sessionId { store.setTitle(title, for: sessionId) }
    }

    public func userContentController(_ userContentController: WKUserContentController, didReceive message: WKScriptMessage) {
        guard let sessionId, let body = message.body as? [String: Any],
              let operation = (body["op"] as? String).flatMap(StorageOperation.init(rawValue:)) else {
            return
        }
        store.storage(operation, key: body["key"] as? String, value: body["value"] as? String, for: sessionId)
    }

    /// Wraps localStorage's mutators and reports each call before running it. Never throws into
    /// the page: a reporting failure is swallowed and the original method always runs.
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
