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
    let requestedURL: String
    /// Auth token the host passed when the page was opened, if any.
    let authToken: String?
    var title: String?
    var localStorage: [StorageWrite] = []
    var navigations: [Navigation] = []

    /// Where the page ended up: the last navigation, else what was asked for.
    var currentURL: String { navigations.last?.url ?? requestedURL }

    func matches(query: String) -> Bool {
        let needle = query.trimmingCharacters(in: .whitespaces)
        guard !needle.isEmpty else { return true }
        let haystacks = [title ?? "", requestedURL, currentURL] + localStorage.flatMap { [$0.key ?? "", $0.value ?? ""] }
        return haystacks.contains { $0.range(of: needle, options: .caseInsensitive) != nil }
    }
}
