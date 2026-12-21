package com.uzairansar.hermex.ui.settings

/**
 * The release Settings' Active Server card shows on its Version row (#546).
 *
 * The saved host release comes first: `ServerAccount.serverVersion` is what the host's public
 * `/health` (or its `/api/status` probe) reported, and iOS' `SettingsServerPage` reads the same
 * field for its Version row. A Hermes dashboard has no `/api/settings` `webui_version`, so
 * reading only that showed `Version: Unknown` for every dashboard host. The webui release from
 * `/api/settings` stays as the fallback for a hermes-webui record saved before the pin existed.
 * Blank values count as missing; null leaves the caller's own `Unknown` copy in place.
 */
internal fun activeServerRelease(serverVersion: String?, webuiVersion: String?): String? =
    serverVersion?.trim()?.takeIf { it.isNotEmpty() }
        ?: webuiVersion?.trim()?.takeIf { it.isNotEmpty() }
