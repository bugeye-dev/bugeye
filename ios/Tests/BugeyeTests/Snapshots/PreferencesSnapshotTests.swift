import XCTest

@testable import Bugeye

final class PreferencesSnapshotTests: SnapshotTestCase {
    private var suiteName = ""
    private var defaults: UserDefaults!

    override func setUp() {
        super.setUp()
        suiteName = "prefs.snapshots.\(UUID().uuidString)"
        defaults = UserDefaults(suiteName: suiteName)!
        defaults.set(true, forKey: "onboarding_done")
        defaults.set(12, forKey: "launch_count")
        defaults.set(0.8, forKey: "playback_volume")
        defaults.set("Ada Lovelace", forKey: "display_name")
        defaults.set("eyJhbGciOiJIUzI1NiJ9.e30", forKey: "auth_token")
        defaults.set(Date(timeIntervalSince1970: 1_796_639_400), forKey: "last_sync")
        defaults.set(["running shoes", "rain jacket"], forKey: "recent_searches")
        defaults.set(["beta": true, "max_items": 3] as [String: Any], forKey: "feature_config")
        defaults.set(Data([0x89, 0x50, 0x4e, 0x47]), forKey: "avatar_thumb")
    }

    override func tearDown() {
        defaults.removePersistentDomain(forName: suiteName)
        super.tearDown()
    }

    private func makeStore() -> PreferencesStore {
        PreferencesStore(domains: [PreferenceDomain(suite: nil, name: suiteName, defaults: defaults)], observes: false)
    }

    func testList() {
        let store = makeStore()
        assertScreen(PreferencesView(store: store), named: "preferences", styles: [.light, .dark])
    }

    func testEditing() throws {
        let store = makeStore()
        let entry = try XCTUnwrap(store.entries.first { $0.key == "launch_count" })
        let editing = PreferencesView.Editing(id: entry.id, input: "12.5", error: "Not a valid Int")
        assertScreen(
            PreferencesView(store: store, editing: editing), named: "preferencesEditing", styles: [.light, .dark])
    }
}
