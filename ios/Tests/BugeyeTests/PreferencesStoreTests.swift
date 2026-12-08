import Combine
import XCTest

@testable import Bugeye

final class PreferencesStoreTests: XCTestCase {
    private var suiteName = ""
    private var defaults: UserDefaults!

    override func setUp() {
        super.setUp()
        suiteName = "prefs.tests.\(UUID().uuidString)"
        defaults = UserDefaults(suiteName: suiteName)!
    }

    override func tearDown() {
        defaults.removePersistentDomain(forName: suiteName)
        super.tearDown()
    }

    private func store(suite: String? = nil, observes: Bool = false) -> PreferencesStore {
        PreferencesStore(
            domains: [PreferenceDomain(suite: suite, name: suiteName, defaults: defaults)], observes: observes)
    }

    private func entry(_ key: String, in store: PreferencesStore) -> PreferenceEntry? {
        store.entries.first { $0.key == key }
    }

    func testReadsEveryPlistTypeWithItsText() {
        defaults.set("Ada", forKey: "name")
        defaults.set(true, forKey: "onboarded")
        defaults.set(42, forKey: "launches")
        defaults.set(2.5, forKey: "volume")
        defaults.set(Date(timeIntervalSince1970: 0), forKey: "since")
        defaults.set(Data([0xde, 0xad]), forKey: "blob")
        defaults.set(["a", 1] as [Any], forKey: "list")
        defaults.set(["b": false, "a": ["x": 1]] as [String: Any], forKey: "map")
        let store = store()

        let read = Dictionary(uniqueKeysWithValues: store.entries.map { ($0.key, $0) })
        XCTAssertEqual(read["name"]?.type, .string)
        XCTAssertEqual(read["onboarded"]?.type, .bool)
        XCTAssertEqual(read["onboarded"]?.text, "true")
        XCTAssertEqual(read["launches"]?.type, .int)
        XCTAssertEqual(read["launches"]?.text, "42")
        XCTAssertEqual(read["volume"]?.type, .double)
        XCTAssertEqual(read["volume"]?.text, "2.5")
        XCTAssertEqual(read["since"]?.type, .date)
        XCTAssertEqual(read["since"]?.text, "1970-01-01T00:00:00Z")
        XCTAssertEqual(read["blob"]?.type, .data)
        XCTAssertEqual(read["blob"]?.summary, "2 bytes")
        XCTAssertEqual(read["blob"]?.text, "de ad")
        XCTAssertEqual(read["list"]?.type, .array)
        XCTAssertEqual(read["list"]?.summary, "2 items")
        XCTAssertEqual(read["list"]?.text, "[\n  \"a\",\n  1\n]")
        XCTAssertEqual(read["map"]?.type, .dictionary)
        XCTAssertEqual(read["map"]?.text, "{\n  \"a\": {\n    \"x\": 1\n  },\n  \"b\": false\n}")
        XCTAssertEqual(
            store.entries.map(\.key), ["blob", "launches", "list", "map", "name", "onboarded", "since", "volume"])
    }

    func testJsonDataIsPrettyPrinted() {
        defaults.set(Data(#"{"b":[1,2],"a":null}"#.utf8), forKey: "json")
        XCTAssertEqual(entry("json", in: store())?.text, "{\n  \"a\": null,\n  \"b\": [\n    1,\n    2\n  ]\n}")
    }

    func testSavesEachEditableTypeAsItsOwnType() throws {
        defaults.set("old", forKey: "name")
        defaults.set(false, forKey: "flag")
        defaults.set(1, forKey: "count")
        defaults.set(1.5, forKey: "ratio")
        defaults.set(Date(timeIntervalSince1970: 0), forKey: "since")
        let store = store()

        XCTAssertNil(store.save(try XCTUnwrap(entry("name", in: store)), input: "two\nlines"))
        XCTAssertNil(store.save(try XCTUnwrap(entry("flag", in: store)), input: "true"))
        XCTAssertNil(store.save(try XCTUnwrap(entry("count", in: store)), input: " -7 "))
        XCTAssertNil(store.save(try XCTUnwrap(entry("ratio", in: store)), input: "0.25"))
        XCTAssertNil(store.save(try XCTUnwrap(entry("since", in: store)), input: "2026-12-07T10:30:00Z"))

        XCTAssertEqual(defaults.string(forKey: "name"), "two\nlines")
        XCTAssertEqual(defaults.object(forKey: "flag") as? Bool, true)
        XCTAssertEqual(defaults.object(forKey: "count") as? Int, -7)
        XCTAssertEqual(defaults.object(forKey: "ratio") as? Double, 0.25)
        XCTAssertEqual(defaults.object(forKey: "since") as? Date, Date(timeIntervalSince1970: 1_796_639_400))
        XCTAssertEqual(entry("flag", in: store)?.type, .bool)
        XCTAssertEqual(entry("count", in: store)?.type, .int)
        XCTAssertEqual(entry("ratio", in: store)?.type, .double)
    }

    func testRejectsTextThatIsNotTheType() throws {
        defaults.set(3, forKey: "count")
        defaults.set(true, forKey: "flag")
        defaults.set(Date(timeIntervalSince1970: 0), forKey: "since")
        let store = store()

        XCTAssertEqual(store.save(try XCTUnwrap(entry("count", in: store)), input: "3.5"), "Not a valid Int")
        XCTAssertEqual(store.save(try XCTUnwrap(entry("flag", in: store)), input: "yes"), "Not a valid Bool")
        XCTAssertEqual(store.save(try XCTUnwrap(entry("since", in: store)), input: "tomorrow"), "Not a valid Date")
        XCTAssertEqual(defaults.object(forKey: "count") as? Int, 3)
        XCTAssertEqual(defaults.object(forKey: "flag") as? Bool, true)
    }

    func testCollectionsAndDataAreReadOnly() throws {
        defaults.set(["a"], forKey: "list")
        let store = store()
        let list = try XCTUnwrap(entry("list", in: store))
        XCTAssertFalse(list.type.isEditable)
        XCTAssertNotNil(store.save(list, input: "[]"))
        XCTAssertEqual(defaults.stringArray(forKey: "list"), ["a"])
    }

    func testDeleteAndClearAllRemoveOnlyListedKeys() throws {
        defaults.set(1, forKey: "a")
        defaults.set(2, forKey: "b")
        defaults.set("kept", forKey: "AKLastIDMSEnvironment")
        defaults.set("kept", forKey: "bugeye.bubbleCenter")
        let store = store()
        XCTAssertEqual(store.entries.map(\.key), ["a", "b"])

        store.delete(try XCTUnwrap(entry("a", in: store)))
        XCTAssertNil(defaults.object(forKey: "a"))
        XCTAssertEqual(store.entries.map(\.key), ["b"])

        store.clearAll()
        XCTAssertTrue(store.entries.isEmpty)
        let left = defaults.persistentDomain(forName: suiteName) ?? [:]
        XCTAssertEqual(left.keys.sorted(), ["AKLastIDMSEnvironment", "bugeye.bubbleCenter"])
    }

    func testHidesSystemAndOwnKeys() {
        for key in [
            "AppleLanguages", "NSInterfaceStyle", "AKLastIDMSEnvironment", "INNextHearbeatDate",
            "WebKitLocalStorageDatabasePathPreferenceKey", "com.apple.content-rating.AppRating"
        ] {
            XCTAssertTrue(PreferenceKeys.isSystem(key: key), key)
        }
        XCTAssertTrue(PreferenceKeys.isOwn(key: "bugeye.performanceHUD"))
        for key in ["onboarding_done", "Nsfw", "akita", "theme"] {
            XCTAssertTrue(PreferenceKeys.isShown(key: key), key)
        }
        XCTAssertNil(PreferenceDomain.suite("dev.bugeye"))
        XCTAssertNil(PreferenceDomain.suite("dev.bugeye.hub"))
        XCTAssertNil(PreferenceDomain.suite("NSGlobalDomain"))
        XCTAssertNotNil(PreferenceDomain.suite(suiteName))
    }

    func testSuitesShowAsSuiteSlashKeyAndSecretsAreMarked() {
        defaults.set("abc", forKey: "auth_token")
        defaults.set("dark", forKey: "theme")
        let store = store(suite: "group.example")
        XCTAssertEqual(store.entries.map(\.title), ["group.example/auth_token", "group.example/theme"])
        XCTAssertEqual(store.entries.map(\.isSecret), [true, false])
    }

    func testNoDomainsIsUnreadable() {
        XCTAssertFalse(PreferencesStore(domains: [], observes: false).isReadable)
        XCTAssertNil(PreferenceDomain.app(bundleIdentifier: nil))
    }

    func testUpdatesLiveWhenDefaultsChange() {
        let store = store(observes: true)
        let updated = expectation(description: "entries updated")
        let subscription = store.$entries.dropFirst().sink { entries in
            if entries.map(\.key) == ["fresh"] { updated.fulfill() }
        }
        defaults.set("now", forKey: "fresh")
        wait(for: [updated], timeout: 30)
        subscription.cancel()
    }
}
