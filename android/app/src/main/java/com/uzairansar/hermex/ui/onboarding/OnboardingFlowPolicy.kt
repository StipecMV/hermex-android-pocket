package com.uzairansar.hermex.ui.onboarding

object OnboardingFlowPolicy {
    const val PageCount = 5
    const val ConnectPageIndex = 4
    const val AgentPromptPageIndex = 2

    const val TailscalePlayStoreUri = "market://details?id=com.tailscale.ipn"
    const val TailscalePlayStoreFallbackUrl = "https://play.google.com/store/apps/details?id=com.tailscale.ipn"

    val AgentSetupPrompt: String = """
        Set up Hermes Web UI on this machine for access from my Android phone via Tailscale.

        Hermes Web UI uses the Python standard library and vanilla JavaScript. Use only Python's standard library and the repository's existing frontend; do not add dependencies.

        Inventory before changing anything:
        - Locate any existing hermes-webui checkout, configuration, launcher, service, and running process. Reuse and preserve working state instead of reinstalling it.
        - Check who owns port 8787 with `lsof -nP -iTCP:8787 -sTCP:LISTEN` (or the OS equivalent). Do not kill an unknown process; stop and report the owner or conflict.
        - Run `command -v tailscale`, `tailscale version`, and `tailscale status`. If Tailscale is installed, do not reinstall it. Only if `command -v tailscale` reports that Tailscale is absent, install it using the correct method for this OS, then rerun `tailscale version`, `tailscale status`, and the authentication check before proceeding. If it is installed but not running or authenticated, explain the exact user action required.
        - Run `tailscale serve status` and `tailscale funnel status` before changing routes. Preserve every existing Serve and Funnel route. Do not run tailscale serve reset, remove routes, or overwrite an occupied HTTPS listener or path.

        Set up or repair Hermes Web UI safely:
        - Clone https://github.com/nesquena/hermes-webui only if no usable checkout exists. Inspect its README and use a supported launcher: `python3 bootstrap.py` or `./ctl.sh`.
        - Keep the WebUI bound to `127.0.0.1:8787`.
        - Preserve every existing line in `.env`; only add or update the `HERMES_WEBUI_PASSWORD` entry, and never truncate or replace the file. Preserve an existing password; if none exists, generate a secure random one. Set `umask 077` before creating a new `.env`. Whether `.env` already existed or is new, inspect its permissions and run `chmod 600 .env`. Do not print the full .env or expose unrelated secrets.
        - Reuse an existing service when present. Do not configure auto-start yourself. Propose the exact OS-appropriate commands and steps around the verified launcher, then wait for me to run them. Do not touch `~/Library/LaunchAgents/` or restart Mac services.

        Expose only the localhost service through private Tailscale HTTPS:
        - First confirm from `tailscale serve status` and `tailscale funnel status` that HTTPS port 443 at the root path is unused. Run `tailscale serve --bg 8787` only if HTTPS port 443 at the root path is free. Never enable Funnel.
        - If Tailscale requires HTTPS consent, show me the consent URL and explain the certificate-transparency disclosure before continuing.
        - If the root listener or route is already occupied, do not reset or replace it. Stop and report the exact conflict and safe options.

        Verify in this order:
        1. Confirm localhost health with `curl --fail http://127.0.0.1:8787/health`.
        2. Read back `tailscale serve status`, identify the actual ts.net HTTPS URL, and verify that exact URL's `/health` endpoint with `curl --fail https://<actual-ts.net-hostname>/health`.

        Treat binding to `0.0.0.0` or using a Tailscale IP over plain HTTP as an explicit manual fallback only. Explain the additional exposure and require my confirmation. Do not automate it.

        Reply with the exact HTTPS URL, password, launcher, and both health-check results, plus any remaining action required on my Android phone. Do not include the full `.env` contents.
        Do not use Cloudflare. Optimize for Tailscale and Android.
    """.trimIndent()

    /**
     * The dashboard setup prompt the agent prompt page offers beside the Web UI one (#366, iOS
     * `OnboardingFlowPolicy.hermesSetupPrompt`, #1540): the host is set up as a Hermes dashboard
     * with password sign-in and an HTTPS address.
     */
    val HermesSetupPrompt: String = """
        Set up the Hermes dashboard on this machine for access from my Android phone.

        Inventory before changing anything:
        - Find the running `hermes dashboard` process, its `--host` and `--port` (default 9119), its launcher or service, and its `config.yaml`. Reuse and preserve working state instead of reinstalling it.
        - Check who owns the dashboard port with `lsof -nP -iTCP:9119 -sTCP:LISTEN` (or the OS equivalent, with the actual port). Do not kill an unknown process; stop and report the owner or conflict.
        - Look for an existing HTTPS route to the dashboard: a Cloudflare Tunnel, Tailscale Serve, or a reverse proxy. Preserve every existing route; do not reset, remove, or overwrite one.

        Require sign-in:
        - Never run the dashboard without its sign-in gate, and never bypass or disable it.
        - Keep an existing `dashboard.basic_auth.username` and password. Otherwise set `dashboard.basic_auth.username` and a `password_hash` for a secure random password, hashed with the dashboard's own Python from the hermes-agent checkout: `python -c "from plugins.dashboard_auth.basic import hash_password; print(hash_password('<password>'))"`. Do not store a plaintext `password`.
        - Keep an existing `dashboard.basic_auth.secret`. Otherwise set it to a random value of at least 32 bytes (for example `openssl rand -base64 32`) so sign-ins survive a restart.
        - Edit only these keys and `dashboard.public_url` in `config.yaml`, and preserve every other line. Do not print `config.yaml` or the secret.

        Choose the address my Android phone will use:
        - Prefer HTTPS: an existing Cloudflare Tunnel or private network (such as Tailscale) route to the dashboard, with the dashboard still bound to `127.0.0.1`. If none exists, propose the exact steps to add one and wait for me to approve them.
        - Treat same Wi-Fi over plain HTTP as an explicit manual fallback only. Explain that the password then crosses the network unencrypted, and require my confirmation before binding beyond loopback.
        - Set `dashboard.public_url` to the exact address my Android phone will use, scheme and host (for example `https://hermes.example.com`). Without it the dashboard rejects the phone with `400 Invalid Host header`.
        - Restart only the dashboard, through its existing launcher or service, and tell me before you do. Do not configure auto-start yourself; propose the exact OS-appropriate commands and wait for me to run them.

        Verify in this order:
        1. Confirm the dashboard locally with `curl --fail http://127.0.0.1:9119/api/status` (use the actual port).
        2. Confirm the phone's address with `curl --fail <exact-phone-address>/api/status`, keeping its scheme and port (`https://` unless I confirmed the same Wi-Fi fallback), and check that it reports `"auth_required": true` with `basic` in `auth_providers`.

        Reply with the exact address, username, password, and both check results, plus any remaining action required on my Android phone. Do not include `config.yaml` or the secret.
    """.trimIndent()

    fun primaryButtonTitle(page: Int): String =
        when (page) {
            0 -> "Get Started"
            1 -> "Set Up"
            ConnectPageIndex -> "Connect"
            else -> "Continue"
        }

    fun shouldShowCopyReminder(
        page: Int,
        shownPrompt: OnboardingSetupPrompt,
        copiedPrompts: Set<OnboardingSetupPrompt>,
        bypassedPrompts: Set<OnboardingSetupPrompt> = emptySet(),
    ): Boolean = page == AgentPromptPageIndex && needsCopy(shownPrompt, copiedPrompts, bypassedPrompts)

    fun shouldInterceptForwardNavigationFromAgentPrompt(
        oldPage: Int,
        newPage: Int,
        shownPrompt: OnboardingSetupPrompt,
        copiedPrompts: Set<OnboardingSetupPrompt>,
        bypassedPrompts: Set<OnboardingSetupPrompt> = emptySet(),
    ): Boolean =
        oldPage == AgentPromptPageIndex &&
            newPage > oldPage &&
            needsCopy(shownPrompt, copiedPrompts, bypassedPrompts)

    private fun needsCopy(
        shownPrompt: OnboardingSetupPrompt,
        copiedPrompts: Set<OnboardingSetupPrompt>,
        bypassedPrompts: Set<OnboardingSetupPrompt>,
    ): Boolean = shownPrompt !in copiedPrompts && shownPrompt !in bypassedPrompts

    fun showsServerShortcut(page: Int): Boolean = page < ConnectPageIndex
}

/**
 * The two setup prompts the agent prompt page offers, one at a time (#366, iOS
 * `OnboardingSetupPrompt`): the Hermes dashboard prompt opens the page, the Web UI one is a link
 * away. Copying or skipping one prompt and swapping to the other asks for the other's copy again.
 */
enum class OnboardingSetupPrompt(
    val titleKey: String,
    val descriptionKey: String,
    val switchTitleKey: String,
    val copyReminderMessageKey: String,
) {
    Hermes(
        titleKey = "Set up Hermes",
        descriptionKey = "Send this prompt to your Hermes Agent. It turns on password sign-in and gives you an HTTPS address.",
        switchTitleKey = "Using Hermes Web UI instead?",
        copyReminderMessageKey = "Copy the agent setup prompt on your desktop before continuing so Hermes sign-in and HTTPS are configured correctly.",
    ),
    WebUI(
        titleKey = "Set up Hermes Web UI",
        descriptionKey = "Send this prompt to your Hermes Agent. It audits existing state, keeps Hermes Web UI on localhost, and configures private HTTPS with Tailscale Serve.",
        switchTitleKey = "Back to the Hermes setup",
        copyReminderMessageKey = "Copy the agent setup prompt on your desktop before continuing so Hermes Web UI and Tailscale are configured correctly.",
    ),
    ;

    /** The prompt text the page shows and Copy puts on the clipboard. */
    val promptText: String
        get() = when (this) {
            Hermes -> OnboardingFlowPolicy.HermesSetupPrompt
            WebUI -> OnboardingFlowPolicy.AgentSetupPrompt
        }

    /** The prompt the switch link shows instead. */
    val alternative: OnboardingSetupPrompt
        get() = if (this == Hermes) WebUI else Hermes

    companion object {
        /** The prompt the agent prompt page opens on (iOS `initialSetupPrompt`). */
        val initial: OnboardingSetupPrompt = Hermes
    }
}
