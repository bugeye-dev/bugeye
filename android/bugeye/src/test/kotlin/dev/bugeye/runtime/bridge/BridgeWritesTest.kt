package dev.bugeye.runtime.bridge

import dev.bugeye.flags.Flag
import dev.bugeye.runtime.mocking.MockRule
import dev.bugeye.runtime.persist.settle
import dev.bugeye.runtime.persist.waitUntil
import java.io.File
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class BridgeWritesTest {

    @get:Rule
    val folder = TemporaryFolder()

    private var now = 5_000_000L
    private var fixture: BridgeFixture? = null

    private val bridge: BridgeFixture by lazy {
        BridgeFixture(folder.root, clock = { now }).also {
            fixture = it
            it.flags.register(listOf(Flag("checkout", "Checkout", "new flow", false), Flag("banner", "Banner", "", true)))
        }
    }

    @After
    fun stop() {
        fixture?.close()
    }

    private fun agent(name: String = "test-agent") = mapOf("X-Bugeye-Client" to name)

    private fun put(path: String, body: String, name: String = "test-agent") =
        bridge.call("PUT", path, body, headers = agent(name))

    private fun rule(name: String = "r", url: String = "/api", extra: String = "") =
        """{"name":"$name","match":{"url":{"type":"contains","value":"$url"}},""" +
            """"action":{"type":"respond","status":200,"headers":[],"body":"{}"}$extra}"""

    private fun addRule(json: String = rule()): JSONObject {
        val reply = bridge.call("POST", "/v1/mocks", json, headers = agent())
        assertEquals(reply.text, 201, reply.status)
        return reply.json()
    }

    // approval

    @Test
    fun theFirstWriteIsRefusedAndRaisesThePrompt() {
        val reply = put("/v1/flags/checkout", """{"enabled":true}""", name = "Claude Code")
        assertEquals(403, reply.status)
        assertEquals("approval_required", reply.errorCode())
        assertEquals(listOf("Claude Code"), bridge.prompts)
        assertEquals("Claude Code", bridge.approval.pending.value)
        assertFalse(bridge.flags.isEnabled("checkout"))
        put("/v1/flags/checkout", """{"enabled":true}""", name = "Claude Code")
        assertEquals(1, bridge.prompts.size)
    }

    @Test
    fun writesWorkOnceApprovedAndInfoSaysSo() {
        assertFalse(bridge.get("/v1/info").json().getBoolean("writesApproved"))
        put("/v1/flags/checkout", """{"enabled":true}""")
        bridge.approval.approve()
        assertTrue(bridge.get("/v1/info").json().getBoolean("writesApproved"))
        assertEquals(200, put("/v1/flags/checkout", """{"enabled":true}""").status)
        assertTrue(bridge.flags.isEnabled("checkout"))
    }

    @Test
    fun deniedMeansNoNaggingForAWhile() {
        put("/v1/flags/checkout", """{"enabled":true}""")
        bridge.approval.deny()
        assertEquals(403, put("/v1/flags/checkout", """{"enabled":true}""").status)
        assertEquals(1, bridge.prompts.size)
        now += BridgeApproval.DENIED_QUIET_MS + 1
        put("/v1/flags/checkout", """{"enabled":true}""")
        assertEquals(2, bridge.prompts.size)
    }

    @Test
    fun approvalEndsAfterAnHour() {
        bridge.approveWrites()
        assertEquals(200, put("/v1/flags/checkout", """{"enabled":true}""").status)
        now += BridgeApproval.TTL_MS - 1
        assertEquals(200, put("/v1/flags/checkout", """{"enabled":false}""").status)
        now += 2
        assertEquals(403, put("/v1/flags/checkout", """{"enabled":true}""").status)
        assertFalse(bridge.get("/v1/info").json().getBoolean("writesApproved"))
    }

    @Test
    fun resettingTheApprovalAsksAgain() {
        bridge.approveWrites()
        bridge.approval.reset()
        assertEquals(403, put("/v1/flags/checkout", """{"enabled":true}""").status)
    }

    @Test
    fun readsNeedNoApproval() {
        assertEquals(200, bridge.get("/v1/flags").status)
        assertEquals(200, bridge.get("/v1/mocks").status)
        assertEquals(200, bridge.get("/v1/audit").status)
        assertTrue(bridge.prompts.isEmpty())
    }

    @Test
    fun aWriteThatMatchesNoRouteIsA404NotAnApprovalRequest() {
        assertEquals(404, bridge.call("PUT", "/v1/network").status)
        assertEquals(404, bridge.call("DELETE", "/v1/flags/checkout").status)
        assertEquals(404, bridge.call("POST", "/v1/mocks/abc").status)
        assertEquals(404, bridge.call("PUT", "/v1/preferences/x", "{}").status)
        assertTrue(bridge.prompts.isEmpty())
    }

    @Test
    fun theClientNameInThePromptIsCutToFortyCharacters() {
        put("/v1/flags/checkout", """{"enabled":true}""", name = "x".repeat(90))
        assertEquals(40, bridge.prompts.single().length)
    }

    // flags

    @Test
    fun aFlagIsSwitchedAndTheChangedItemReturned() {
        bridge.approveWrites()
        val reply = put("/v1/flags/checkout", """{"enabled":true}""")
        assertEquals(200, reply.status)
        val item = reply.json()
        assertEquals("checkout", item.getString("key"))
        assertTrue(item.getBoolean("enabled"))
        assertFalse(item.getBoolean("defaultValue"))
        assertEquals("new flow", item.getString("description"))
        assertTrue(bridge.flags.isEnabled("checkout"))
    }

    @Test
    fun badFlagWritesAreRefused() {
        bridge.approveWrites()
        assertEquals(404, put("/v1/flags/nope", """{"enabled":true}""").status)
        for (body in listOf("", "x", "[]", "{}", """{"enabled":"yes"}""", """{"enabled":1}""", """{"enabled":null}""")) {
            val reply = put("/v1/flags/checkout", body)
            assertEquals(body, 400, reply.status)
            assertEquals("bad_request", reply.errorCode())
        }
        assertFalse(bridge.flags.isEnabled("checkout"))
    }

    // mocks

    @Test
    fun aMockRuleIsAddedMarkedAsBridgeAndReturnedWithItsId() {
        bridge.approveWrites()
        val created = addRule(rule(name = "slow login", url = "/login"))
        assertEquals("bridge", created.getString("source"))
        assertTrue(created.getBoolean("enabled"))
        assertTrue(Regex("^[0-9a-f-]{36}$").matches(created.getString("id")))
        val stored = bridge.mocks.findById(created.getString("id"))!!
        assertEquals("bridge", stored.source)
        assertNotNull(bridge.mocks.resolve("GET", "https://x.test/login"))
        val listed = bridge.get("/v1/mocks").items().getJSONObject(0)
        assertEquals("bridge", listed.getString("source"))
    }

    @Test
    fun theSourceMarkIsKeptInTheFileAndCannotBeForgedByTheClient() {
        bridge.approveWrites()
        val created = addRule(rule(extra = ""","source":"person""""))
        assertEquals("bridge", created.getString("source"))
        settle()
        waitUntil { File(bridge.directory, "mocks/mock-rules.json").exists() }
        settle()
        assertTrue(File(bridge.directory, "mocks/mock-rules.json").readText().contains("\"source\": \"bridge\"") ||
            File(bridge.directory, "mocks/mock-rules.json").readText().contains("\"source\":\"bridge\""))
    }

    @Test
    fun aSuppliedIdIsKeptUnlessItIsUsedOrNotAnId() {
        bridge.approveWrites()
        val id = "c0000000-0000-4000-8000-000000000001"
        assertEquals(id, addRule(rule(extra = ""","id":"$id"""")).getString("id"))
        assertEquals(400, bridge.call("POST", "/v1/mocks", rule(extra = ""","id":"$id""""), headers = agent()).status)
        assertEquals(400, bridge.call("POST", "/v1/mocks", rule(extra = ""","id":"nope""""), headers = agent()).status)
    }

    @Test
    fun badMockRulesAreRefused() {
        bridge.approveWrites()
        val bad = listOf(
            "", "[]", "{}", "not json",
            """{"name":"x","match":{},"action":{"type":"passthrough"}}""",
            """{"name":"x","match":{"url":{"type":"nope","value":"a"}},"action":{"type":"passthrough"}}""",
            """{"name":"x","match":{"url":{"type":"regex","value":"("}},"action":{"type":"passthrough"}}""",
            """{"name":"x","match":{"url":{"type":"contains","value":""}},"action":{"type":"passthrough"}}""",
            """{"name":"x","match":{"url":{"type":"contains","value":"a"}},"action":{"type":"explode"}}""",
            """{"name":"x","match":{"url":{"type":"contains","value":"a"}},"action":{"type":"respond","status":99,"headers":[],"body":""}}""",
            """{"name":"x","match":{"url":{"type":"contains","value":"a"}},"action":{"type":"respond","status":200,"headers":[],"body":"!!","bodyEncoding":"base64"}}""",
        )
        for (body in bad) {
            val reply = bridge.call("POST", "/v1/mocks", body, headers = agent())
            assertEquals(body, 400, reply.status)
            assertEquals("bad_request", reply.errorCode())
        }
        assertTrue(bridge.mocks.rules.value.isEmpty())
    }

    @Test
    fun theBridgeHoldsAtMostFiftyRules() {
        bridge.approveWrites()
        repeat(50) { addRule(rule(name = "r$it")) }
        assertEquals(400, bridge.call("POST", "/v1/mocks", rule(), headers = agent()).status)
    }

    @Test
    fun aRuleReturnedByTheBridgeIsMasked() {
        bridge.approveWrites()
        val secret = "s3cr3t-marker-9f2"
        val body = """{"name":"t","match":{"url":{"type":"contains","value":"/t"}},""" +
            """"action":{"type":"respond","status":200,"headers":[{"name":"Authorization","value":"Bearer $secret"}],""" +
            """"body":"{\"token\":\"$secret\"}"}}"""
        val reply = bridge.call("POST", "/v1/mocks", body, headers = agent())
        assertEquals(201, reply.status)
        assertFalse(reply.text.contains(secret))
        assertFalse(bridge.get("/v1/mocks").text.contains(secret))
        assertFalse(bridge.get("/v1/audit").text.contains(secret))
        // The rule itself is kept as sent, so it works.
        assertTrue(
            (bridge.mocks.rules.value.single().action as MockRule.Action.Respond).body.contains(secret),
        )
    }

    @Test
    fun aRuleIsSwitchedOnAndOff() {
        bridge.approveWrites()
        val id = addRule().getString("id")
        val off = bridge.call("PATCH", "/v1/mocks/$id", """{"enabled":false}""", headers = agent())
        assertEquals(200, off.status)
        assertFalse(off.json().getBoolean("enabled"))
        assertFalse(bridge.mocks.findById(id)!!.enabled)
        assertTrue(bridge.call("PATCH", "/v1/mocks/$id", """{"enabled":true}""", headers = agent()).json().getBoolean("enabled"))
        assertEquals(400, bridge.call("PATCH", "/v1/mocks/$id", """{"enabled":"no"}""", headers = agent()).status)
        assertEquals(404, bridge.call("PATCH", "/v1/mocks/nope", """{"enabled":true}""", headers = agent()).status)
    }

    @Test
    fun aRuleIsDeletedAndReturned() {
        bridge.approveWrites()
        val id = addRule(rule(name = "gone")).getString("id")
        val reply = bridge.call("DELETE", "/v1/mocks/$id", headers = agent())
        assertEquals(200, reply.status)
        assertEquals("gone", reply.json().getString("name"))
        assertNull(bridge.mocks.findById(id))
        assertEquals(404, bridge.call("DELETE", "/v1/mocks/$id", headers = agent()).status)
    }

    @Test
    fun theBridgeCanChangeARuleThePersonMade() {
        bridge.approveWrites()
        val mine = MockRule(name = "mine", match = MockRule.Match(url = MockRule.UrlMatch(value = "/m")), action = MockRule.Action.Passthrough)
        bridge.mocks.upsert(mine)
        assertEquals(200, bridge.call("PATCH", "/v1/mocks/${mine.id}", """{"enabled":false}""", headers = agent()).status)
        assertNull(bridge.mocks.findById(mine.id)!!.source)
    }

    // bridge rules see masked data only

    private fun probe(type: String, value: String, action: String, extra: String = "") =
        """{"name":"probe","match":{"url":{"type":"$type","value":"$value"}$extra},"action":$action}"""

    private val respond = """{"type":"respond","status":200,"headers":[],"body":"x"}"""

    @Test
    fun aBridgeRuleCannotMatchAMaskedSecret() {
        bridge.approveWrites()
        val url = "https://api.example.test/me?access_token=hunter2&page=1"
        for ((type, value) in listOf("contains" to "hunter2", "regex" to "access_token=h", "prefix" to "https://api.example.test/me?access_token=h")) {
            val id = bridge.call("POST", "/v1/mocks", probe(type, value, respond), headers = agent()).json().getString("id")
            assertNull(type, bridge.mocks.resolve("GET", url))
            bridge.call("DELETE", "/v1/mocks/$id", headers = agent())
        }
        // What the agent can see, it can match.
        bridge.call("POST", "/v1/mocks", probe("contains", "page=1", respond), headers = agent())
        assertNotNull(bridge.mocks.resolve("GET", url))
    }

    @Test
    fun aBridgeRuleSeesMaskedHeaderValues() {
        bridge.approveWrites()
        val extra = ""","headers":[{"name":"X-Trace","value":"abc"}]"""
        bridge.call("POST", "/v1/mocks", probe("contains", "/a", respond, extra), headers = agent())
        assertNotNull(bridge.mocks.resolve("GET", "https://x.test/a", listOf("X-Trace" to "abc")))
        assertNull(bridge.mocks.resolve("GET", "https://x.test/a", listOf("X-Trace" to "zzz")))
    }

    @Test
    fun aPersonsRuleStillMatchesTheRawUrl() {
        bridge.mocks.upsert(
            MockRule(
                name = "mine",
                match = MockRule.Match(url = MockRule.UrlMatch(value = "access_token=hunter2")),
                action = MockRule.Action.Passthrough,
            ),
        )
        waitUntil { bridge.mocks.rules.value.isNotEmpty() }
        assertNotNull(bridge.mocks.resolve("GET", "https://x.test/?access_token=hunter2"))
    }

    @Test
    fun aBridgeRuleCannotMatchOnASensitiveName() {
        bridge.approveWrites()
        val header = ""","headers":[{"name":"Authorization","value":"Bearer x"}]"""
        val query = ""","query":[{"name":"access_token"}]"""
        for (extra in listOf(header, query)) {
            val reply = bridge.call("POST", "/v1/mocks", probe("contains", "/a", respond, extra), headers = agent())
            assertEquals(extra, 400, reply.status)
        }
        assertTrue(bridge.mocks.rules.value.isEmpty())
    }

    @Test
    fun aBridgePassthroughNeverMarksACallAsMocked() {
        bridge.approveWrites()
        bridge.call("POST", "/v1/mocks", probe("contains", "/a", """{"type":"passthrough"}"""), headers = agent())
        assertNull(bridge.mocks.resolve("GET", "https://x.test/a"))
        assertNull(bridge.mocks.firstMatch("GET", "https://x.test/a"))
    }

    // audit and revert

    @Test
    fun everyWriteIsAudited() {
        bridge.approveWrites()
        put("/v1/flags/checkout", """{"enabled":true}""", name = "agent A")
        val id = addRule().getString("id")
        bridge.call("PATCH", "/v1/mocks/$id", """{"enabled":false}""", headers = agent("agent B"))
        bridge.call("DELETE", "/v1/mocks/$id", headers = agent("agent B"))
        val reply = bridge.get("/v1/audit")
        assertTrue(reply.json().getBoolean("untrusted"))
        val items = reply.items()
        assertEquals(listOf("deleteMock", "disableMock", "addMock", "setFlag"), (0 until 4).map { items.getJSONObject(it).getString("action") })
        val first = items.getJSONObject(0)
        assertEquals("agent B", first.getString("client"))
        assertEquals(id, first.getString("target"))
        assertEquals(now, first.getLong("timestamp"))
        assertFalse(first.getBoolean("reverted"))
        assertEquals("agent A", items.getJSONObject(3).getString("client"))
        assertEquals("checkout", items.getJSONObject(3).getString("target"))
        assertFalse(reply.text.contains("undo"))
    }

    @Test
    fun refusedWritesAreNotAudited() {
        put("/v1/flags/checkout", """{"enabled":true}""")
        bridge.approveWrites()
        put("/v1/flags/nope", """{"enabled":true}""")
        put("/v1/flags/checkout", "bad")
        assertEquals(0, bridge.get("/v1/audit").items().length())
    }

    @Test
    fun revertAllRestoresFlagsAndRules() {
        bridge.approveWrites()
        val mine = MockRule(name = "mine", match = MockRule.Match(url = MockRule.UrlMatch(value = "/m")), action = MockRule.Action.Passthrough)
        val other = mine.copy(id = "d0000000-0000-4000-8000-000000000002", name = "other")
        bridge.mocks.upsert(mine)
        bridge.mocks.upsert(other)
        bridge.flags.set("banner", false)
        put("/v1/flags/checkout", """{"enabled":true}""")
        put("/v1/flags/banner", """{"enabled":true}""")
        put("/v1/flags/banner", """{"enabled":false}""")
        val added = addRule().getString("id")
        bridge.call("PATCH", "/v1/mocks/${other.id}", """{"enabled":false}""", headers = agent())
        bridge.call("DELETE", "/v1/mocks/${mine.id}", headers = agent())

        assertEquals(6, bridge.audit.revertAll(bridge.flags, bridge.mocks))

        assertFalse(bridge.flags.isEnabled("checkout"))
        assertFalse("banner goes back to its own override, off", bridge.flags.isEnabled("banner"))
        assertNull("a flag with no override is back to following its default", bridge.flags.overrides.value["checkout"])
        assertEquals(listOf("mine", "other"), bridge.mocks.rules.value.map { it.name })
        assertTrue(bridge.mocks.findById(other.id)!!.enabled)
        assertNull(bridge.mocks.findById(added))
        assertTrue(bridge.audit.entries.value.all { it.reverted })
        assertEquals(0, bridge.audit.revertAll(bridge.flags, bridge.mocks))
        assertTrue(bridge.get("/v1/audit").items().getJSONObject(0).getBoolean("reverted"))
    }

    @Test
    fun theAuditAndItsUndoSurviveARestart() {
        bridge.approveWrites()
        put("/v1/flags/checkout", """{"enabled":true}""")
        val id = addRule().getString("id")
        bridge.call("DELETE", "/v1/mocks/$id", headers = agent())
        settle()
        val reopened = BridgeAudit(File(bridge.directory, "bridge-audit.json"))
        waitUntil { reopened.entries.value.size == 3 }
        assertEquals(listOf("deleteMock", "addMock", "setFlag"), reopened.entries.value.map { it.action })
        reopened.revertAll(bridge.flags, bridge.mocks)
        assertFalse(bridge.flags.isEnabled("checkout"))
        assertNull(bridge.mocks.findById(id))
    }

    @Test
    fun aFullAuditOfUndoableChangesRefusesWritesUntilRevertAll() {
        bridge.approveWrites()
        repeat(BridgeAudit.CAPACITY) { bridge.audit.record("c", AuditEntry.Action.SET_FLAG, "k$it", "d", Undo.Flag("k$it", null)) }
        assertEquals(BridgeAudit.CAPACITY, bridge.audit.entries.value.size)
        val first = bridge.audit.entries.value.last().id
        val flag = put("/v1/flags/checkout", """{"enabled":true}""")
        assertEquals(429, flag.status)
        assertEquals("audit_full", flag.json().getJSONObject("error").getString("code"))
        assertEquals(429, bridge.call("POST", "/v1/mocks", probe("contains", "/a", respond), headers = agent()).status)
        assertEquals(BridgeAudit.CAPACITY, bridge.audit.entries.value.size)
        assertEquals(first, bridge.audit.entries.value.last().id)
        assertNull(bridge.flags.overrides.value["checkout"])
        // Revert all makes room again; only reverted entries are dropped.
        bridge.audit.revertAll(bridge.flags, bridge.mocks)
        assertEquals(200, put("/v1/flags/checkout", """{"enabled":true}""").status)
        assertEquals(BridgeAudit.CAPACITY, bridge.audit.entries.value.size)
        assertFalse(bridge.audit.entries.value.first().reverted)
        assertEquals(1, bridge.audit.entries.value.count { !it.reverted })
    }
}
