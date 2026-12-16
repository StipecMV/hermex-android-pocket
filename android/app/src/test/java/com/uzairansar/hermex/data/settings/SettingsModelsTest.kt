package com.uzairansar.hermex.data.settings

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

internal fun jsonObjectOf(text: String): JsonObject = Json.parseToJsonElement(text) as JsonObject

/** Pure models ported from iOS `HermesEnvironmentClient`, `HermesPluginsClient` and friends. */
class SettingsModelsTest {

    // MARK: - API Keys

    @Test
    fun envKeysDropChannelManagedRowsAndUnwrapTheHostMask() {
        val keys = HermesEnvKey.parse(
            jsonObjectOf(
                """
                {
                  "OPENAI_API_KEY": {
                    "category": "provider",
                    "provider_label": "OpenAI",
                    "description": "Model provider",
                    "is_set": true,
                    "redacted_value": "«redacted:sk-o...7890»",
                    "advanced": false
                  },
                  "TELEGRAM_BOT_TOKEN": {
                    "category": "messaging",
                    "is_set": true,
                    "redacted_value": "***",
                    "channel_managed": true
                  },
                  "MY_KEY": {
                    "category": "custom",
                    "is_set": false,
                    "redacted_value": "",
                    "advanced": true
                  }
                }
                """.trimIndent(),
            ),
        )

        assertEquals(listOf("OPENAI_API_KEY", "MY_KEY"), keys.map { it.name })
        val openai = keys.first()
        assertEquals("OpenAI", openai.title)
        assertTrue(openai.hasLabel)
        assertEquals("sk-o…7890", openai.preview)
        assertTrue(openai.isSet)
        assertFalse(openai.isAdvanced)
        val custom = keys.last()
        assertEquals("MY_KEY", custom.title)
        assertFalse(custom.hasLabel)
        assertNull(custom.preview)
        assertTrue(custom.isAdvanced)
    }

    @Test
    fun envPreviewMatchesIosMaskRules() {
        assertEquals("•••", HermesEnvKey.preview("***"))
        assertEquals("abcdef…", HermesEnvKey.preview("«redacted:abcdef...»"))
        assertEquals("shown", HermesEnvKey.preview("shown"))
        assertNull(HermesEnvKey.preview(""))
        assertNull(HermesEnvKey.preview(null))
    }

    @Test
    fun envSectionsAreOrderedByCategoryThenTitle() {
        val sections = HermesEnvKey.sections(
            listOf(
                HermesEnvKey("Z_KEY", HermesEnvKey.EnvCategory.Custom, "z", null, true, null, false),
                HermesEnvKey("B_KEY", HermesEnvKey.EnvCategory.Provider, "beta", null, true, null, false),
                HermesEnvKey("A_KEY", HermesEnvKey.EnvCategory.Provider, "Alpha", null, true, null, false),
                HermesEnvKey("X_KEY", HermesEnvKey.EnvCategory.Other("weird"), "weird", null, true, null, false),
            ),
        )

        assertEquals(
            listOf(
                HermesEnvKey.EnvCategory.Provider,
                HermesEnvKey.EnvCategory.Custom,
                HermesEnvKey.EnvCategory.Other("weird"),
            ),
            sections.map { it.category },
        )
        assertEquals(listOf("A_KEY", "B_KEY"), sections.first().keys.map { it.name })
        assertEquals("Providers", HermesEnvKey.EnvCategory.Provider.titleKey)
        assertEquals("Weird", HermesEnvKey.EnvCategory.Other("weird").title)
    }

    // MARK: - Plugins

    @Test
    fun pluginRowKeepsTheHostsShapeAndNeverOffersUpdatesForPinnedPlugins() {
        val row = jsonObjectOf(
            """
            {
              "key": "tools/search",
              "name": "Search",
              "version": "1.2.0",
              "description": "Find things\non the host",
              "source": "catalog",
              "catalog_tier": "official",
              "catalog_name": "search",
              "status": "enabled",
              "update_available": true,
              "catalog_version": "1.3.0",
              "settings_schema": [
                {"key": "api", "label": "API", "type": "string", "value": "x"},
                {"key": "api", "label": "Duplicate", "type": "string"}
              ]
            }
            """.trimIndent(),
        )
        val plugin = HermesPlugin.from(row)!!
        assertEquals("tools/search", plugin.key)
        assertEquals("tools", plugin.category)
        assertEquals("search", plugin.leaf)
        assertEquals("Find things on the host", plugin.summary)
        assertEquals("official", plugin.origin)
        assertEquals("search", plugin.catalogName)
        assertFalse(plugin.isBundled)
        assertTrue(plugin.isEnabled)
        assertTrue(plugin.hasUpdate)
        assertEquals("1.3.0", plugin.updateVersion)
        assertEquals(listOf("api"), plugin.settings.map { it.key })
        assertEquals("API", plugin.settings.first().label)

        val pinned = HermesPlugin.from(
            jsonObjectOf(
                """{"key":"hermex-push","name":"Push","source":"bundled","status":"enabled","update_available":true}""",
            ),
        )!!
        assertFalse(pinned.hasUpdate)
        assertTrue(pinned.isBundled)
        assertNull(HermesPlugin.from(jsonObjectOf("""{"key":"","name":""}""")))
    }

    @Test
    fun pluginChangeReadsActivationOnlyWhenEnabling() {
        val reply = jsonObjectOf(
            """
            {
              "ok": true,
              "unchanged": false,
              "restart_required": true,
              "plugin": {"key": "tools/search", "status": "enabled"},
              "activation": {
                "deferred": {"tools": true},
                "live_now": {"mcp_servers": [{"name": "a", "connected": false}, {"name": "b", "connected": true}]}
              }
            }
            """.trimIndent(),
        )
        val enabling = HermesPluginChange.from(reply, enabling = true)
        assertTrue(enabling.needsRestart)
        assertTrue(enabling.waitsForNextSession)
        assertEquals(listOf("a"), enabling.failedServers)
        assertEquals("tools/search", enabling.plugin?.key)

        val disabling = HermesPluginChange.from(reply, enabling = false)
        assertFalse(disabling.waitsForNextSession)
        assertEquals(emptyList<String>(), disabling.failedServers)
    }

    @Test
    fun pluginSettingTextAndParseCoverEveryFieldType() {
        val number = HermesPluginSetting.from(
            jsonObjectOf("""{"key":"n","type":"number","value":3}"""),
        )!!
        assertEquals("3", number.text)
        assertEquals(HermesPluginSetting.Parsed.Value(JsonPrimitive(3.0)), number.parse("3"))
        assertEquals(HermesPluginSetting.Parsed.Invalid("Enter a number."), number.parse("nope"))

        val unsetNumber = HermesPluginSetting.from(jsonObjectOf("""{"key":"n","type":"number"}"""))!!
        assertEquals("", unsetNumber.text)
        assertEquals(HermesPluginSetting.Parsed.Unset, unsetNumber.parse(""))

        val json = HermesPluginSetting.from(
            jsonObjectOf("""{"key":"j","type":"json","value":{"b":1,"a":[true,"x"]}}"""),
        )!!
        assertEquals("""{"a":[true,"x"],"b":1}""", json.text)
        assertEquals(
            HermesPluginSetting.Parsed.Invalid("Enter a JSON list or object."),
            json.parse("5"),
        )
        assertTrue(json.parse("[1]") is HermesPluginSetting.Parsed.Value)

        val boolean = HermesPluginSetting.from(
            jsonObjectOf("""{"key":"b","type":"boolean","value":true}"""),
        )!!
        assertEquals("true", boolean.text)
        assertEquals(HermesPluginSetting.Parsed.Value(JsonPrimitive(false)), boolean.parse("false"))

        val secret = HermesPluginSetting.from(
            jsonObjectOf("""{"key":"s","type":"secret","env":"SECRET","has_value":true}"""),
        )!!
        assertEquals(HermesPluginSetting.Kind.Secret("SECRET", true), secret.kind)
        assertEquals(HermesPluginSetting.Parsed.Unset, secret.parse("anything"))
        assertNull(HermesPluginSetting.from(jsonObjectOf("""{"key":"s","type":"secret"}""")))
        assertNull(HermesPluginSetting.from(jsonObjectOf("""{"key":"x","type":"unknown"}""")))
    }

    @Test
    fun pluginUpdateRecognizesConsentScanAndFinished() {
        val consent = HermesPluginUpdate.from(
            jsonObjectOf("""{"consent_required":true,"delta_lines":["adds tools","reads files"]}"""),
        )
        assertEquals(HermesPluginUpdate.NeedsConsent(listOf("adds tools", "reads files")), consent)

        val caught = HermesPluginUpdate.from(
            jsonObjectOf(
                """
                {"scan_blocked":true,"scan_verdict":"caution",
                 "scan_findings":[{"severity":"medium","description":"network","file":"a.py","line":4}]}
                """.trimIndent(),
            ),
        )
        assertEquals(
            HermesPluginUpdate.BlockedByScan(
                canOverride = true,
                findings = listOf(HermesPluginUpdate.Finding("medium", "network", "a.py:4")),
            ),
            caught,
        )
        val dangerous = HermesPluginUpdate.from(
            jsonObjectOf("""{"scan_blocked":true,"scan_verdict":"dangerous","scan_findings":[]}"""),
        ) as HermesPluginUpdate.BlockedByScan
        assertFalse(dangerous.canOverride)
        assertTrue(HermesPluginUpdate.from(jsonObjectOf("""{"ok":true}""")) is HermesPluginUpdate.Finished)
        assertNull(HermesPluginUpdate.from(jsonObjectOf("""{"ok":false}""")))
    }

    @Test
    fun pluginStakesWarnOnlyForReliedOnPluginsAndTogglesOff() {
        val stakes = HermesPluginStakes(
            connectedPlatforms = mapOf("telegram" to "Telegram"),
            memoryProvider = "memory-user",
        )
        val basic = HermesPlugin("dashboard_auth/basic", "Basic", "", "", "bundled", null, true, true, false, null, emptyList())
        assertTrue((stakes.warning(basic, turningOn = false) as SettingText.Key).key.contains("password sign-in"))
        assertFalse((stakes.warning(basic, turningOn = true) as SettingText.Key).key.contains("password sign-in"))

        val platforms = HermesPlugin("platforms/telegram", "Telegram", "", "", "bundled", null, true, true, false, null, emptyList())
        assertNull(stakes.warning(platforms, turningOn = true))
        assertEquals(
            "%@ is connected on this Profile. Turning this off disconnects Hermes from it after a restart.",
            (stakes.warning(platforms, turningOn = false) as SettingText.Key).key,
        )

        val memory = HermesPlugin("memory/memory-user", "Memory", "", "", "user", null, false, true, false, null, emptyList())
        assertEquals(
            "This is the memory provider this Profile uses. New sessions can't reach what it stored until you turn it back on.",
            (stakes.warning(memory, turningOn = false) as SettingText.Key).key,
        )
        val userPlugin = HermesPlugin("tools/tool", "Tool", "", "", "user", null, false, true, false, null, emptyList())
        assertNull(stakes.warning(userPlugin, turningOn = false))
        val unknownStakes = HermesPluginStakes()
        assertTrue((unknownStakes.warning(platforms, turningOn = false) as SettingText.Key).key.contains("may be connected"))
    }

    // MARK: - Catalog and install input

    @Test
    fun catalogSplitsDisclosureAndGroupsByTier() {
        val catalog = HermesPluginCatalog(
            jsonObjectOf(
                """
                {
                  "entries": [
                    {"name":"official-one","title":"Official One","tier":"official","category":"tools",
                     "description":"Does a thing. Disclosure: reviewed at this commit","image":"https://github.com/a.png",
                     "sha":"abcdef1234567","sha_short":"abcdef1","repo":"https://github.com/official-one",
                     "platforms":["linux"],"capabilities":{"requires_env":["KEY"]},"known_issues":["none"],
                     "requires_hermes":">=0.21.0"},
                    {"name":"desktop-one","tier":"official","category":"desktop","description":"Desktop"},
                    {"name":"community-one","title":"Community One","tier":"weird","category":"web",
                     "description":"Use a thing","image":"http://github.com/no.png"}
                  ],
                  "removed": [{"name":"gone","reason":"taken out"}]
                }
                """.trimIndent(),
            ),
        )

        val entry = catalog.entries["official-one"]!!
        assertEquals("Does a thing.", entry.summary)
        assertEquals("reviewed at this commit", entry.disclosure)
        assertEquals("https://github.com/a.png", entry.image)
        assertEquals(listOf("KEY"), entry.requiredKeys)
        assertEquals(listOf("linux"), entry.platforms)
        assertEquals("official-one", entry.source)
        assertEquals(listOf("abcdef1" to true), listOf(entry.commit to entry.isTooNew("0.20.0")))
        assertFalse(entry.isTooNew("0.21.0"))
        assertFalse(entry.isTooNew("not a version"))

        val community = catalog.entries["community-one"]!!
        assertEquals(HermesCatalogEntry.Tier.Community, community.tier)
        assertNull(community.image)
        assertEquals("taken out", catalog.removalReasons["gone"])

        // Desktop plugins stay hidden until searched for or filtered to their category.
        assertEquals(
            listOf("official-one", "community-one"),
            catalog.groups(query = "", category = null).flatMap { it.entries }.map { it.name },
        )
        assertEquals(
            listOf("desktop-one"),
            catalog.groups(query = "", category = "desktop").flatMap { it.entries }.map { it.name },
        )
        assertEquals(listOf("tools", "web", "desktop"), catalog.categories)
    }

    @Test
    fun installInputAcceptsRepositoriesCatalogNamesCommandsAndLinks() {
        assertEquals(PluginInstallInput.Empty, PluginInstallInput.parse("   "))
        assertEquals(PluginInstallInput.CatalogName("my-plugin"), PluginInstallInput.parse("my-plugin"))
        assertEquals(PluginInstallInput.Repo("owner/repo"), PluginInstallInput.parse("owner/repo"))
        assertEquals(PluginInstallInput.Repo("https://github.com/o/r"), PluginInstallInput.parse("https://github.com/o/r"))
        assertEquals(PluginInstallInput.CatalogName("foo"), PluginInstallInput.parse("hermes plugins install foo --force"))
        assertEquals(PluginInstallInput.Invalid, PluginInstallInput.parse("hermes plugins install --force"))
        assertEquals(PluginInstallInput.Invalid, PluginInstallInput.parse("two words"))
        assertEquals(
            PluginInstallInput.CatalogName("foo"),
            PluginInstallInput.parse("hermes://plugin/install?catalog=foo"),
        )
        assertEquals(
            PluginInstallInput.Repo("owner/repo"),
            PluginInstallInput.parse("hermes://plugin/install?repo=owner%2Frepo"),
        )
        assertEquals(PluginInstallInput.Invalid, PluginInstallInput.parse("hermes://plugin/other?catalog=foo"))
        assertEquals(PluginInstallInput.Invalid, PluginInstallInput.parse("hermes://plugin/install?repo="))
    }

    // MARK: - Connected Apps

    @Test
    fun connectedAppStateFollowsPolicyAccountsAndPendingSignIns() {
        val catalog = jsonObjectOf(
            """
            {"connectors": [
              {"slug":"notion","name":"Notion","description":"Use Notion through Hermes","category":"productivity"},
              {"slug":"slack","name":"Slack","description":"Chat where work happens","category":"communication"},
              {"slug":"github","name":"GitHub","description":"Code","category":"developer"}
            ]}
            """.trimIndent(),
        )
        val list = jsonObjectOf("""{"connectors":[{"connector":"slack","enabled":false}]}""")
        val accounts = jsonObjectOf(
            """
            {"accounts": [
              {"connection_id":"c1","connector":"notion","status":"active","label":"Work","alias":"Work Alias","disabled":false},
              {"connection_id":"c2","connector":"notion","status":"failed","label":"Old"},
              {"connection_id":"c3","connector":"github","status":"pending","label":"Pending"},
              {"connection_id":"c4","connector":"slack","status":"active","label":"Slack"},
              {"connection_id":"c5","connector":"notion","status":"active","label":"Disabled","disabled":true}
            ]}
            """.trimIndent(),
        )

        val apps = HermesConnectedApp.apps(catalog, list, accounts)
        assertEquals(listOf("notion", "slack", "github"), apps.map { it.id })
        val notion = apps.first()
        assertNull(notion.summary)
        assertEquals(HermesConnectedApp.State.Connected, notion.state)
        assertEquals(2, notion.accounts.size)
        assertEquals("Work Alias", notion.accounts.first().title)
        assertEquals("c2", notion.accountToRepair?.id)
        val slack = apps[1]
        assertEquals(HermesConnectedApp.State.TurnedOff, slack.state)
        assertEquals("Chat where work happens", slack.summary)
        val github = apps[2]
        assertEquals(HermesConnectedApp.State.Waiting, github.state)
        assertEquals(HermesConnectedApp.State.NotConnected, HermesConnectedApp("x", "X", null, "", true, emptyList()).state)
        assertEquals(
            HermesConnectedApp.State.NeedsReconnect,
            HermesConnectedApp("x", "X", null, "", true, listOf(HermesConnectedApp.Account("a", "A", null, "expired"))).state,
        )
    }

    @Test
    fun connectedAppsDeadEndMapsHostRefusalCodes() {
        assertEquals(HermesConnectedAppsDeadEnd.HostTooOld, HermesConnectedAppsDeadEnd.from(HostCallRefusal(-32601, "no method")))
        assertEquals(HermesConnectedAppsDeadEnd.Unavailable, HermesConnectedAppsDeadEnd.from(HostCallRefusal(4031, "off")))
        assertEquals(HermesConnectedAppsDeadEnd.NeedsNousSignIn, HermesConnectedAppsDeadEnd.from(HostCallRefusal(4032, "no auth")))
        assertNull(HermesConnectedAppsDeadEnd.from(HostCallRefusal(5000, "other")))
    }

    // MARK: - Profile serving

    @Test
    fun duplicateBotProseParsesIntoBotsAndAPlainSummary() {
        val blocker = "Profiles 'default' and 'dev' both hold the same telegram credential (TELEGRAM_BOT_TOKEN): " +
            "remove one, or run hermes gateway migrate --multiplex."
        val (bots, rest) = HermesDuplicateBot.parse(blocker)
        assertEquals(1, bots.size)
        val bot = bots.first()
        assertEquals("default", bot.keeper)
        assertEquals("dev", bot.other)
        assertEquals("Telegram", bot.platformName)
        assertEquals(listOf("TELEGRAM_BOT_TOKEN"), bot.keys)
        assertTrue(HermesDuplicateBot.isEmpty(rest))

        val reason = HermesStandaloneReason(blocker)
        assertEquals(
            SettingText.Key("%@ and %@ use the same %@ bot.", listOf("dev", "default", "Telegram")),
            reason.summary,
        )

        val twoPlatforms = blocker + "; " +
            "Profiles 'default' and 'dev' both hold the same discord credential (DISCORD_BOT_TOKEN): " +
            "run hermes gateway migrate --multiplex."
        assertEquals(
            SettingText.Key("%@ and %@ use the same %@ bots.", listOf("dev", "default", "Telegram and Discord")),
            HermesStandaloneReason(twoPlatforms).summary,
        )
        assertNull(HermesStandaloneReason("Something else entirely").summary)
        // A key name with lowercase letters cannot be removed from `.env`, so no keys are offered.
        val configOnly = "Profiles 'a' and 'b' both hold the same telegram credential (token in config.yaml): " +
            "run hermes gateway migrate --multiplex."
        assertEquals(emptyList<String>(), HermesDuplicateBot.parse(configOnly).first.first().keys)
    }

    @Test
    fun profileServingReadsStatusReasonAndServedProfileCount() {
        val status = jsonObjectOf(
            """
            {
              "profiles": ["default", "dev", "parked"],
              "parked_profiles": ["parked"],
              "multiplex_standalone_reason": "Profiles 'default' and 'dev' both hold the same telegram credential (TELEGRAM_BOT_TOKEN): run hermes gateway migrate --multiplex."
            }
            """.trimIndent(),
        )
        val serving = HermesProfileServing(status)
        assertEquals(2, serving.profileCount)
        assertNotNull(serving.reason)

        val dashboard = HermesProfileServing(jsonObjectOf("""{"profiles":["default"]}"""))
        assertNull(dashboard.reason)
        assertEquals(1, dashboard.profileCount)
    }

    @Test
    fun migrationPlanSeparatesRemovableDuplicatesOtherBlockersAndMovedListeners() {
        val duplicate = "Profiles 'default' and 'dev' both hold the same telegram credential (TELEGRAM_BOT_TOKEN): " +
            "run hermes gateway migrate --multiplex."
        val plan = HermesMigrationPlan(
            jsonObjectOf(
                """
                {
                  "blockers": [
                    ${JsonPrimitive(duplicate)},
                    "Profiles 'a' and 'b' both hold the same discord credential (token only in config): run hermes gateway migrate --multiplex.",
                    "A Profile runs its own gateway."
                  ],
                  "notices": [
                    "The telegram listener moves onto the default listener.",
                    "hermes update also exists."
                  ],
                  "already_multiplexed": true,
                  "live_served": ["default", "dev"]
                }
                """.trimIndent(),
            ),
        )

        assertEquals(1, plan.duplicateBots.size)
        assertEquals("TELEGRAM_BOT_TOKEN", plan.duplicateBots.first().keys.first())
        assertEquals(2, plan.otherBlockers.size)
        assertTrue(plan.isBlocked)
        assertEquals(listOf("The telegram listener moves onto the default listener."), plan.movedListeners)
        assertTrue(plan.servesEveryProfile)

        val unhandled = plan.unhandling(setOf(plan.duplicateBots.first().id))
        assertTrue(unhandled.duplicateBots.isEmpty())
        assertEquals(3, unhandled.otherBlockers.size)
    }
}
