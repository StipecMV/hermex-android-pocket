package com.uzairansar.hermex.data.settings

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private class FakeEnvironmentClient : EnvironmentClient {
    var profiles = HermesProfiles(listOf("default", "dev"), "dev")
    val keysByProfile = mutableMapOf<String, List<HermesEnvKey>>()
    val saved = mutableListOf<Triple<String, String, String>>()
    val removed = mutableListOf<Pair<String, String>>()
    var failure: Throwable? = null

    override suspend fun profiles(): HermesProfiles = failure?.let { throw it } ?: profiles

    override suspend fun keys(profile: String): List<HermesEnvKey> = failure?.let { throw it } ?: keysByProfile[profile].orEmpty()

    override suspend fun set(name: String, value: String, profile: String) {
        failure?.let { throw it }
        saved += Triple(name, value, profile)
    }

    override suspend fun remove(name: String, profile: String) {
        failure?.let { throw it }
        removed += name to profile
    }
}

private class FakePluginsClient : PluginsClient {
    var profiles = HermesProfiles(listOf("default", "dev"), "default")
    var pluginList: List<HermesPlugin> = emptyList()
    override var hostVersion: String? = "0.22.0"
    var catalogResult: () -> HermesPluginCatalog = { HermesPluginCatalog(JsonObject(emptyMap())) }
    var setPluginResult: (String, Boolean, String) -> HermesPluginChange = { key, enabled, _ ->
        HermesPluginChange(
            plugin = pluginList.firstOrNull { it.key == key }?.copy(isEnabled = enabled),
            isUnchanged = false,
            needsRestart = false,
            waitsForNextSession = false,
            failedServers = emptyList(),
        )
    }
    var installResult: (HermesPluginSource, String, Boolean, Boolean) -> HermesPluginInstall = { _, _, _, _ ->
        throw HostCallRefusal(5026, "The plugin already exists.")
    }
    var updateResult: (String, String, Boolean, Boolean) -> HermesPluginUpdate = { _, _, _, _ ->
        throw HostCallRefusal(4021, "refused")
    }
    val savedSettings = mutableListOf<Triple<String, Map<String, JsonElement>, String>>()
    val removedKeys = mutableListOf<Pair<String, String>>()
    val savedKeys = mutableListOf<Triple<String, String, String>>()
    var restartedProfiles = mutableListOf<String>()
    var stakesResult = HermesPluginStakes()
    var pluginReadCount = 0

    override suspend fun profiles(): HermesProfiles = profiles
    override suspend fun plugins(profile: String): List<HermesPlugin> {
        pluginReadCount += 1
        return pluginList
    }
    override suspend fun setPlugin(key: String, enabled: Boolean, profile: String): HermesPluginChange =
        setPluginResult(key, enabled, profile)
    override suspend fun catalog(): HermesPluginCatalog = catalogResult()
    override suspend fun install(
        source: HermesPluginSource,
        profile: String,
        replace: Boolean,
        enable: Boolean,
    ): HermesPluginInstall = installResult(source, profile, replace, enable)
    override suspend fun remove(key: String, profile: String): Boolean = true
    override suspend fun update(
        key: String,
        profile: String,
        acceptCapabilities: Boolean,
        acceptCaution: Boolean,
    ): HermesPluginUpdate = updateResult(key, profile, acceptCapabilities, acceptCaution)
    override suspend fun saveSettings(key: String, values: Map<String, JsonElement>, profile: String): HermesPlugin? {
        savedSettings += Triple(key, values, profile)
        return null
    }
    override suspend fun stakes(profile: String): HermesPluginStakes = stakesResult
    override suspend fun restartGateway(profile: String) { restartedProfiles += profile }
    override suspend fun removeKey(name: String, profile: String) { removedKeys += name to profile }
    override suspend fun saveKey(name: String, value: String, profile: String) { savedKeys += Triple(name, value, profile) }
}

private class FakeConnectedAppsClient : ConnectedAppsClient {
    var profiles = HermesProfiles(listOf("default", "dev"), "default")
    var appsByProfile = mutableMapOf<String, List<HermesConnectedApp>>()
    var appsFailure: Throwable? = null
    var signIn: ConnectedAppsSignIn = ConnectedAppsSignIn.Link("https://portal.example/connect", "op-1")
    val finished = mutableListOf<Pair<String, String>>()
    val removed = mutableListOf<Pair<String, String>>()

    override suspend fun profiles(): HermesProfiles = profiles
    override suspend fun apps(profile: String): List<HermesConnectedApp> {
        appsFailure?.let { throw it }
        return appsByProfile[profile].orEmpty()
    }
    override suspend fun signIn(profile: String, appId: String, repairing: HermesConnectedApp.Account?): ConnectedAppsSignIn = signIn
    override suspend fun finished(profile: String, opId: String) { finished += profile to opId }
    override suspend fun remove(account: HermesConnectedApp.Account, profile: String) { removed += account.id to profile }
}

private class FakeMigrationClient : GatewayMigrationClient {
    val plans = ArrayDeque<HermesMigrationPlan>()
    var lastPlan: HermesMigrationPlan? = null
    val removed = mutableListOf<Pair<List<String>, String>>()
    var migrateCalls = 0
    var opensResult = true
    var removeFailure: Throwable? = null

    override suspend fun plan(): HermesMigrationPlan {
        val next = plans.removeFirstOrNull() ?: lastPlan ?: error("no plan queued")
        lastPlan = next
        return next
    }
    override suspend fun remove(bot: HermesDuplicateBot, profile: String) {
        removeFailure?.let { throw it }
        removed += bot.keys to profile
    }
    override suspend fun migrate() { migrateCalls += 1 }
    override suspend fun opens(profile: String): Boolean = opensResult
}

private fun plugin(
    key: String,
    name: String = key,
    bundled: Boolean = false,
    enabled: Boolean = true,
    hasUpdate: Boolean = false,
) = HermesPlugin(
    key = key,
    name = name,
    version = "1.0",
    summary = "",
    origin = if (bundled) "bundled" else "user",
    catalogName = null,
    isBundled = bundled,
    isEnabled = enabled,
    hasUpdate = hasUpdate,
    updateVersion = null,
    settings = emptyList(),
)

private fun envKey(name: String, set: Boolean, category: HermesEnvKey.EnvCategory = HermesEnvKey.EnvCategory.Provider) =
    HermesEnvKey(name, category, name, null, set, null, false)

class SettingsControllersTest {

    @Test
    fun apiKeysLoadsTheDefaultProfileThenSavesAndRemoves() = runTest {
        val client = FakeEnvironmentClient()
        client.keysByProfile["dev"] = listOf(
            envKey("OPENAI_API_KEY", set = true),
            envKey("UNSET_KEY", set = false, category = HermesEnvKey.EnvCategory.Custom),
        )
        client.keysByProfile["default"] = listOf(envKey("DEFAULT_KEY", set = true))
        val model = APIKeysModel(client)

        model.load()
        assertEquals("dev", model.state.value.profile)
        assertTrue(model.state.value.isLoaded)
        assertEquals(listOf("OPENAI_API_KEY"), model.state.value.setSections.flatMap { it.keys }.map { it.name })
        assertEquals(2, model.state.value.keys.size)

        model.save("OPENAI_API_KEY", "sk-new", "dev")
        assertEquals(Triple("OPENAI_API_KEY", "sk-new", "dev"), client.saved.last())
        model.remove("UNSET_KEY", "dev")
        assertEquals("UNSET_KEY" to "dev", client.removed.last())

        model.select("default")
        assertEquals("default", model.state.value.profile)
        assertEquals(listOf("DEFAULT_KEY"), model.state.value.setSections.flatMap { it.keys }.map { it.name })

        client.failure = SettingsRefusal("Unknown Profile")
        model.load()
        assertEquals(APIKeysState.Status.Failed("Unknown Profile"), model.state.value.status)
    }

    @Test
    fun apiKeysKeepsTheShownProfileWhileItStillExists() = runTest {
        val client = FakeEnvironmentClient()
        client.keysByProfile["default"] = listOf(envKey("DEFAULT_KEY", set = true))
        client.keysByProfile["dev"] = listOf(envKey("DEV_KEY", set = true))
        val model = APIKeysModel(client)
        model.load()
        model.select("default")
        model.load()
        assertEquals("default", model.state.value.profile)
    }

    @Test
    fun pluginsLoadGroupsFiltersAndWarnsBeforeAToggle() = runTest {
        val client = FakePluginsClient()
        val telegram = plugin("platforms/telegram", name = "Telegram", bundled = true)
        val userPlugin = plugin("tools/search", name = "Search", hasUpdate = true)
        client.pluginList = listOf(telegram, userPlugin)
        client.stakesResult = HermesPluginStakes(connectedPlatforms = mapOf("telegram" to "Telegram"))
        val model = PluginsModel(client)

        model.load()
        assertEquals("default", model.state.value.profile)
        assertTrue(model.state.value.status is PluginsState.Status.Loaded)
        assertEquals(1, model.state.value.count(PluginsState.Filter.Updates))
        assertEquals(1, model.state.value.count(PluginsState.Filter.Yours))
        assertEquals(
            listOf(PluginsState.GroupKind.Updates, PluginsState.GroupKind.Bundled),
            model.state.value.groups.map { it.kind },
        )

        model.requestToggle(telegram, turningOn = false)
        assertNotNull(model.state.value.pendingToggle)
        assertEquals(0, client.pluginReadCount - 1)
        model.confirmPendingToggle()
        assertNull(model.state.value.pendingToggle)
        val updatedTelegram = (model.state.value.status as PluginsState.Status.Loaded).plugins.first { it.key == telegram.key }
        assertFalse(model.state.value.isOn(updatedTelegram))
        val notice = model.state.value.notice as PluginsState.Notice.Reported
        assertEquals(SettingText.Key("%@ is off for %@.", listOf("Telegram", "default")), notice.text)

        // A harmless switch applies at once, without a warning.
        model.requestToggle(userPlugin.copy(isEnabled = true), turningOn = true)
        assertNull(model.state.value.pendingToggle)
        assertEquals(SettingText.Key("%@ is on for %@ and live now.", listOf("Search", "default")), (model.state.value.notice as PluginsState.Notice.Reported).text)
    }

    @Test
    fun pluginsInstallReportsAlreadyExistsAndCatalogReviewsRemovedNames() = runTest {
        val client = FakePluginsClient()
        client.catalogResult = {
            HermesPluginCatalog(
                jsonObjectOf(
                    """
                    {
                      "entries": [{"name":"official-one","tier":"official","category":"tools","description":"Thing"}],
                      "removed": [{"name":"gone","reason":"taken out"}]
                    }
                    """.trimIndent(),
                ),
            )
        }
        val model = PluginsModel(client)
        model.load()
        client.pluginList = listOf(plugin("tools/search", name = "Search"))
        val model2 = PluginsModel(client)
        model2.load()

        assertEquals(PluginsState.InstallReview.LoadingCatalog, model2.review(PluginInstallInput.parse("official-one")))
        model2.loadCatalog()
        val catalogReview = model2.review(PluginInstallInput.parse("official-one"))
        assertTrue(catalogReview is PluginsState.InstallReview.Catalog)
        assertEquals("official-one", (catalogReview as PluginsState.InstallReview.Catalog).entry.name)
        assertEquals(
            PluginsState.InstallReview.Removed("gone", "taken out"),
            model2.review(PluginInstallInput.parse("gone")),
        )
        assertEquals(
            PluginsState.InstallReview.NotInCatalog("unknown"),
            model2.review(PluginInstallInput.parse("unknown")),
        )

        val result = model2.install(HermesPluginSource.Repo("owner/repo"), "default", replace = false, enable = true)
        assertEquals(PluginsState.InstallResult.AlreadyExists("The plugin already exists."), result)
    }

    @Test
    fun pluginsUpdateConsentAndAcceptSendsCapabilityConsent() = runTest {
        val client = FakePluginsClient()
        client.pluginList = listOf(plugin("tools/search", name = "Search"))
        var calls = 0
        client.updateResult = { _, _, acceptCapabilities, acceptCaution ->
            calls += 1
            if (calls == 1) {
                HermesPluginUpdate.NeedsConsent(listOf("adds a tool"))
            } else {
                assertEquals(true, acceptCapabilities)
                assertEquals(false, acceptCaution)
                HermesPluginUpdate.Finished(
                    HermesPluginChange(client.pluginList.first(), false, false, false, emptyList()),
                )
            }
        }
        val model = PluginsModel(client)
        model.load()
        model.update(client.pluginList.first())
        val review = model.state.value.updateReview
        assertNotNull(review)
        assertEquals(
            PluginsState.UpdateReview.Reason.NewAbilities(listOf("adds a tool")),
            review?.reason,
        )
        model.accept(review!!)
        assertNull(model.state.value.updateReview)
        assertEquals(2, calls)
        assertEquals(
            SettingText.Key("%@ is updated on %@ and live now.", listOf("Search", "default")),
            (model.state.value.notice as PluginsState.Notice.Reported).text,
        )
    }

    @Test
    fun pluginsDangerousScanCannotBeAccepted() = runTest {
        val client = FakePluginsClient()
        client.pluginList = listOf(plugin("tools/search", name = "Search"))
        client.updateResult = { _, _, _, _ ->
            HermesPluginUpdate.BlockedByScan(canOverride = false, findings = emptyList())
        }
        val model = PluginsModel(client)
        model.load()
        model.update(client.pluginList.first())
        val review = model.state.value.updateReview!!
        model.accept(review)
        assertEquals(review, model.state.value.updateReview)
    }

    @Test
    fun connectedAppsConnectBrowsesThenFinishesAndReadsAgain() = runTest {
        val client = FakeConnectedAppsClient()
        val slack = HermesConnectedApp("slack", "Slack", "Chat", "communication", true, emptyList())
        val notion = HermesConnectedApp(
            "notion", "Notion", "Notes", "productivity", true,
            listOf(HermesConnectedApp.Account("c1", "Work", null, "pending")),
        )
        client.appsByProfile["default"] = listOf(notion, slack)
        val model = ConnectedAppsModel(client)
        model.load()

        assertEquals("default", model.state.value.profile)
        val loaded = model.state.value.status as ConnectedAppsState.Status.Loaded
        assertEquals(listOf("notion", "slack"), loaded.apps.map { it.id })
        assertEquals(listOf("notion"), model.state.value.connected.map { it.id })
        assertEquals(listOf("slack"), model.state.value.available.flatMap { it.apps }.map { it.id })

        val browsed = mutableListOf<String>()
        client.signIn = ConnectedAppsSignIn.Link("https://portal.example/connect", "op-7")
        model.connect(slack) { url -> browsed += url }
        assertEquals(listOf("https://portal.example/connect"), browsed)
        assertEquals(listOf("default" to "op-7"), client.finished)

        model.cancel(notion)
        assertEquals(listOf("c1" to "default"), client.removed)
    }

    @Test
    fun connectedAppsDeadEndAndActionErrorUseIosCopy() = runTest {
        val client = FakeConnectedAppsClient()
        client.appsFailure = HermesConnectedAppsDeadEnd.Unavailable
        val model = ConnectedAppsModel(client)
        model.load()
        assertEquals(
            ConnectedAppsState.Status.DeadEnd(HermesConnectedAppsDeadEnd.Unavailable),
            model.state.value.status,
        )

        val working = FakeConnectedAppsClient()
        val slack = HermesConnectedApp("slack", "Slack", "Chat", "communication", true, emptyList())
        working.appsByProfile["default"] = listOf(slack)
        val workingModel = ConnectedAppsModel(working)
        workingModel.load()
        working.appsByProfile["default"] = listOf(slack, HermesConnectedApp("notion", "Notion", null, "productivity", true, emptyList()))
        // An action refused with a dead end shows its explanation, not the raw refusal.
        working.appsFailure = null
        val failing = object : ConnectedAppsClient by working {
            override suspend fun signIn(profile: String, appId: String, repairing: HermesConnectedApp.Account?): ConnectedAppsSignIn =
                throw HermesConnectedAppsDeadEnd.NeedsNousSignIn
        }
        val failingModel = ConnectedAppsModel(failing)
        failingModel.load()
        failingModel.connect(slack) {}
        assertEquals(
            SettingText.key("This Profile isn't signed in to Nous Portal. Sign in on the server, then refresh."),
            failingModel.state.value.actionError,
        )
    }

    @Test
    fun serveEveryProfileRemovesDuplicateThenMigratesAndConfirms() = runTest {
        val duplicate = "Profiles 'default' and 'dev' both hold the same telegram credential (TELEGRAM_BOT_TOKEN): " +
            "run hermes gateway migrate --multiplex."
        val blocked = HermesMigrationPlan(jsonObjectOf("""{"blockers":["$duplicate"]}"""))
        val clear = HermesMigrationPlan(jsonObjectOf("""{"already_multiplexed":false}"""))
        val served = HermesMigrationPlan(
            jsonObjectOf("""{"already_multiplexed":true,"live_served":["default","dev"]}"""),
        )
        val client = FakeMigrationClient()
        client.plans.addAll(listOf(blocked, clear))
        val model = ServeEveryProfileModel(
            client = client,
            restartDelaysMillis = listOf(0L, 0L),
            sleep = {},
        )
        model.reload()
        assertTrue(model.state.value.phase is ServeEveryProfileState.Phase.Ready)
        val ready = model.state.value.phase as ServeEveryProfileState.Phase.Ready
        assertEquals(1, ready.plan.duplicateBots.size)
        val bot = ready.plan.duplicateBots.first()
        assertEquals("dev", model.state.value.loser(bot))

        model.keep(bot, "dev")
        assertEquals("default", model.state.value.loser(bot))
        model.removeDuplicates()
        assertEquals(listOf(listOf("TELEGRAM_BOT_TOKEN") to "default"), client.removed)
        assertTrue(model.state.value.phase is ServeEveryProfileState.Phase.Ready)
        assertEquals(0, (model.state.value.phase as ServeEveryProfileState.Phase.Ready).plan.duplicateBots.size)

        client.plans.add(served)
        var servedCalled = 0
        model.onServed = { servedCalled += 1 }
        model.migrate()
        assertEquals(1, client.migrateCalls)
        assertEquals(ServeEveryProfileState.Phase.Served, model.state.value.phase)
        assertEquals(1, servedCalled)
    }

    @Test
    fun serveEveryProfileStopsUnconfirmedWhenTheGatewayNeverServesAll() = runTest {
        val duplicate = "Profiles 'default' and 'dev' both hold the same telegram credential (TELEGRAM_BOT_TOKEN): " +
            "run hermes gateway migrate --multiplex."
        val blocked = HermesMigrationPlan(jsonObjectOf("""{"blockers":["$duplicate"]}"""))
        val clear = HermesMigrationPlan(jsonObjectOf("""{"already_multiplexed":false}"""))
        val client = FakeMigrationClient()
        client.plans.addAll(listOf(blocked, clear))
        client.lastPlan = clear
        val model = ServeEveryProfileModel(client, restartDelaysMillis = listOf(0L, 0L), sleep = {})
        model.reload()
        model.removeDuplicates()
        model.migrate()
        assertEquals(ServeEveryProfileState.Phase.Unconfirmed, model.state.value.phase)
        assertEquals(1, client.migrateCalls)
    }

    @Test
    fun serveEveryProfileShowsFlattenedFailureAndKeepsUnhandledDuplicates() = runTest {
        val duplicate = "Profiles 'a' and 'b' both hold the same telegram credential (TELEGRAM_BOT_TOKEN): " +
            "run hermes gateway migrate --multiplex."
        val blocked = HermesMigrationPlan(jsonObjectOf("""{"blockers":["$duplicate"]}"""))
        val client = FakeMigrationClient()
        client.plans.addAll(listOf(blocked, blocked))
        val model = ServeEveryProfileModel(client, restartDelaysMillis = listOf(0L), sleep = {})
        model.reload()
        model.removeDuplicates()
        val ready = model.state.value.phase as ServeEveryProfileState.Phase.Ready
        assertTrue(ready.plan.duplicateBots.isEmpty())
        assertEquals(1, ready.plan.otherBlockers.size)

        val failing = FakeMigrationClient()
        failing.plans.add(blocked)
        failing.removeFailure = SettingsRefusal("Could not remove key")
        val failingModel = ServeEveryProfileModel(failing)
        failingModel.reload()
        failingModel.removeDuplicates()
        assertEquals(ServeEveryProfileState.Phase.Failed("Could not remove key"), failingModel.state.value.phase)
    }
}
