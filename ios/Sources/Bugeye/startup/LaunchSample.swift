import Foundation
import Combine
import UIKit

enum LaunchMetric: String, Codable, CaseIterable, Identifiable {
    case coldStart = "COLD_START"
    case hotStart = "HOT_START"
    case fullyDrawn = "FULLY_DRAWN"

    var id: String { rawValue }

    var title: String {
        switch self {
        case .coldStart: return "Cold start"
        case .hotStart: return "Hot start"
        case .fullyDrawn: return "Time to fully drawn"
        }
    }

    var subtitle: String {
        switch self {
        case .coldStart: return "Process created fresh, to the first frame of the app"
        case .hotStart: return "App brought back from the background"
        case .fullyDrawn: return "Launch to the first screen reporting its content is drawn (Bugeye.markFullyDrawn)"
        }
    }
}

struct LaunchSample: Codable, Equatable {
    let durationMs: Int
    let timestamp: Date
    /// Cold start measured from app init because iOS had prewarmed the process.
    var prewarmed = false
}
