import Foundation
import Combine
import WebKit

enum StorageOperation: String, Codable { case set, remove, clear }

public enum NavigationPhase: String, Codable {
    /// Main-frame navigation the web view allowed (the initial load, a link, a redirect).
    case requested
    /// Refused in-app and handed to Safari instead.
    case openedInSafari
    case committed
    case finished
}

struct WebVisit: Identifiable, Codable, Equatable {
    struct StorageWrite: Codable, Equatable {
        let operation: StorageOperation
        let key: String?
        let value: String?
        let timestamp: Date
    }

    struct Navigation: Codable, Equatable {
        let url: String
        let phase: NavigationPhase
        let timestamp: Date
    }

    var id = UUID()
    let startedAt: Date
    var requestedURL: String
    /// Auth token the host passed when the page was opened, if any. Kept in memory for this
    /// process only: it is not a coding key, so it is never written to disk and never read back.
    var authToken: String? = nil
    var title: String?
    var localStorage: [StorageWrite] = []
    var navigations: [Navigation] = []

    private enum CodingKeys: String, CodingKey {
        case id, startedAt, requestedURL, title, localStorage, navigations
    }

    /// The copy that goes to disk: URLs and values of sensitive keys are masked, JSON values are
    /// masked inside, and the auth token is absent.
    var persistable: WebVisit {
        var copy = self
        copy.authToken = nil
        copy.requestedURL = Redactor.maskURL(requestedURL)
        copy.navigations = navigations.map {
            Navigation(url: Redactor.maskURL($0.url), phase: $0.phase, timestamp: $0.timestamp)
        }
        copy.localStorage = localStorage.map {
            StorageWrite(operation: $0.operation, key: $0.key,
                         value: Redactor.maskStorageValue($0.value, forKey: $0.key), timestamp: $0.timestamp)
        }
        return copy
    }

    /// Where the page ended up: the last navigation, else what was asked for.
    var currentURL: String { navigations.last?.url ?? requestedURL }

    func matches(query: String) -> Bool {
        let needle = query.trimmingCharacters(in: .whitespaces)
        guard !needle.isEmpty else { return true }
        let haystacks = [title ?? "", requestedURL, currentURL] + localStorage.flatMap { [$0.key ?? "", $0.value ?? ""] }
        return haystacks.contains { $0.range(of: needle, options: .caseInsensitive) != nil }
    }
}
