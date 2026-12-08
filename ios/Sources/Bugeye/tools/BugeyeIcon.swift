/// An icon for a custom-tools section on Home, set with `Bugeye.registerSection`.
public enum BugeyeIcon: String, Sendable, CaseIterable {
    case person, lock, creditCard, cart, bell, flask, settings, bug, location, globe, calendar, clock
    case database, cloud, chat, mail, star, home, wrench, bolt, image, play, document, chart

    var symbol: String {
        switch self {
        case .person: return "person"
        case .lock: return "lock"
        case .creditCard: return "creditcard"
        case .cart: return "cart"
        case .bell: return "bell"
        case .flask: return "flask"
        case .settings: return "gearshape"
        case .bug: return "ladybug"
        case .location: return "mappin.and.ellipse"
        case .globe: return "globe"
        case .calendar: return "calendar"
        case .clock: return "clock"
        case .database: return "cylinder.split.1x2"
        case .cloud: return "cloud"
        case .chat: return "bubble.left"
        case .mail: return "envelope"
        case .star: return "star"
        case .home: return "house"
        case .wrench: return "wrench.adjustable"
        case .bolt: return "bolt"
        case .image: return "photo"
        case .play: return "play"
        case .document: return "doc.text"
        case .chart: return "chart.bar"
        }
    }
}
