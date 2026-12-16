package com.uzairansar.hermex.ui.localization

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Issue #438: user-visible copy must not say iOS/iPhone/Siri on Android.
 *
 * The English wording a screen shows is also the catalogue lookup key (`localizedString("…")`), so
 * the Android wording pass registers an Android key next to each iOS source key in
 * `ci/android_localization_aliases.json` (`platform_aliases` with `replaceByLocale`) or in
 * `ci/android_supplemental_localizations.json`, and the call sites use the Android key. The iOS
 * source keys stay in the catalogue only as lookup mapping for the vendored `Localizable.xcstrings`.
 */
class AndroidWordingPassTest {

    /** Every Android English key the #438 wording pass added; each must resolve to a resource. */
    private val androidWordingKeys = listOf(
        "%@ didn't answer. Check that this device can reach it on this network, or use your tunnel address.",
        "%@ was removed from this device, so its remaining chats can’t be copied. Finish keeps what’s done in %@.",
        "A weekly summary of which versions and features you use goes to the developer. Never message text, server addresses or file names. One setting for this device and every server.",
        "After removing it, this device can’t open chats that are only on %@; they stay on the server.",
        "After removing it, this device can’t open them; they stay on the server.",
        "Allow notifications for Hermex in Android Settings, then turn this on again.",
        "Allow them in Android Settings, then try again.",
        "Android blocked this insecure HTTP connection. Use HTTPS, a local network address, or a Tailscale name or IP.",
        "Android delivers these reports. Hermex keeps up to 10 for 14 days, on this device only.",
        "Android gave no notification token. Check this device’s internet connection, then try again.",
        "Android permission not requested.",
        "Android version",
        "Another entry for this Hermes host still gets its notifications, so the plugin and the relay stay as they are. Only the keys stored on this device for this server are deleted.",
        "Applies on this device to every server.",
        "Connecting to this host instead clears this connection’s drafts, cached chats and notification pairing on this device.",
        "Could not reach the notification relay. Check this device’s internet connection, then try again.",
        "Could not save sign-in details on this device.",
        "Couldn't find %@. Check the address. For a Tailscale or VPN name, make sure this device is connected to it.",
        "Couldn’t reach the relay. Check this device’s internet connection, then try again.",
        "Example report. Nothing is recorded until you allow usage reports. This device, Servers and Report show real values; the weekly counts are samples.",
        "For this device and the selected server. Quiet the Open Chat hides banners for the chat on screen, except approvals, questions and errors. Previews include message text; your device’s notification settings still apply.",
        "Google Play",
        "Google refused the test notification. Turn notifications off and on again for this server.",
        "Hermex couldn’t save the files on this device.",
        "Hermex sets this Hermes host up for push and pairs this device with its relay. Your host encrypts every notification’s text: the relay only ever sees ciphertext.",
        "Install your network’s app, such as Tailscale or NetBird, from Google Play.",
        "Its sign-in, cached chats and drafts are removed from this device. Conversations on the host stay.",
        "Launcher shortcuts",
        "Messages saved on this device",
        "No reports yet. Android decides when to deliver crash and hang reports, so a recent problem may not show here yet.",
        "Notifications are off for Hermex in Android Settings.",
        "Notifications are off for Hermex, so this server’s notifications can’t show on this device.",
        "On this device · All servers",
        "On-device only keeps audio on this device.",
        "Opens the Tailscale page in Google Play.",
        "Pair this device",
        "Preferences aren’t confirmed. Try again to sync this device with the relay.",
        "Push notifications reach this device even when Hermex is closed. Setup can change your Hermes host, so it runs step by step in Settings.",
        "Push through this server’s relay reached this device.",
        "Put your device on the same private network as your server, such as Tailscale or NetBird. Your agent will reply with the exact URL to use on the next screen.",
        "Rate Hermex, opens Google Play",
        "Reaches every paired device; doesn’t test your host.",
        "Remove this device from the relay",
        "Removes this server from this device.",
        "Report a Problem opens GitHub with your app, Android and server versions filled in.",
        "Run Hermex actions like New Chat from launcher shortcuts. Long press the Hermex icon on your home screen to see them.",
        "Saved sign-in details, this connection’s drafts and its notification keys will be deleted. This device stops receiving this host’s notifications. Bots and their work remain on the host.",
        "Sends one test through the relay to every device paired with this Hermes host. It checks the relay, Google and this device, not your host’s connection to the relay.",
        "Sent. Google accepted the test; it should arrive in a few seconds.",
        "Set a screen lock in Android Settings to use this.",
        "Signs out and removes this server from this device.",
        "Some chats may exist only on %@. This move couldn’t count them. After removing it, this device can’t open them; they stay on the server.",
        "The move stopped when %@ was removed from this device. Chats it copied stay in %@. %@ works as before and can be moved again.",
        "The new plugin is installed, but Hermes loads plugins only when it starts. Restart `hermes dashboard` on your host, then check again. Hermex can’t restart it from this device.",
        "This changes how people sign in to this server. It can lock this device out until you fix it on the host.",
        "This device",
        "This device couldn’t save the move.",
        "This device couldn’t save the move’s progress, so nothing more was sent.",
        "This device is offline.",
        "This device is paired with this server’s Hermes host. Its keys are stored securely on this device for this server alone.",
        "This device is removed from the relay, the plugin is disabled on your Hermes host, and the keys stored on this device are deleted.",
        "This device no longer has a screen lock, so the lock is off. Set a screen lock, then turn the lock back on in Settings.",
        "This is the password sign-in for this server. Hermex signs in with it, so turning it off can lock this device out until you fix it on the host.",
        "This sign-in returns to a browser on the Mac, so it can’t complete on this device.",
        "Your Hermes host downloads hermex-push again from GitHub and restarts its gateway, interrupting work running there. This device stays paired. To finish, you’ll likely need to restart Hermes on the host yourself.",
    )

    private val applePlatformNames = listOf(
        "iOS",
        "iPhone",
        "iPad",
        "Siri",
        "Spotlight",
        "Action button",
        "App Store",
        "Apple",
        "Keychain",
    )

    @Test
    fun androidWordingKeysAreInTheCatalogue() {
        val unresolved = androidWordingKeys.filter { AndroidLocalizationCatalog.resourceId(it) == null }
        assertTrue(
            "Android wording keys missing from the catalogue: $unresolved",
            unresolved.isEmpty(),
        )
    }

    @Test
    fun androidWordingKeysDoNotNameApplePlatforms() {
        val offenders = androidWordingKeys.filter { key -> applePlatformNames.any { key.contains(it) } }
        assertTrue("Android wording keys still name Apple platforms: $offenders", offenders.isEmpty())
    }

    @Test
    fun mainSourcesHaveNoApplePlatformCopyLiterals() {
        val literal = Regex("\"((?:[^\"\\\\]|\\\\.)*)\"")
        val sourceRoot = listOf(
            File("src/main/java"),
            File("app/src/main/java"),
            File("android/app/src/main/java"),
        ).firstOrNull { it.isDirectory }
            ?: throw AssertionError("Cannot find src/main/java from ${File(".").absolutePath}")
        val offenders = mutableListOf<String>()

        sourceRoot.walkTopDown().filter { it.isFile && it.extension == "kt" }.forEach { file ->
            if ("/localization/" in file.invariantSeparatorsPath) return@forEach
            file.readLines().forEachIndexed { index, line ->
                val trimmed = line.trimStart()
                if (trimmed.startsWith("//") || trimmed.startsWith("*") || trimmed.startsWith("/*")) {
                    return@forEachIndexed
                }
                for (match in literal.findAll(line)) {
                    val value = match.groupValues[1]
                    if (applePlatformNames.any { value.contains(it) }) {
                        offenders += "${file.name}:${index + 1}: $value"
                    }
                }
            }
        }

        assertTrue(
            "Main sources still carry Apple-platform copy literals: $offenders",
            offenders.isEmpty(),
        )
    }
}
