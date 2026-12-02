# Deviations from iOS

Behaviour where Android cannot do what iOS does, and what the port does instead. One row per
deviation. Android-only rationale that is not a deviation lives in `android-notes.md`.

| # | iOS behaviour | Android equivalent | Issue |
|---|---|---|---|
| 1 | A Notification Service Extension decrypts the sealed preview and rewrites title/subtitle/body before the banner is shown; any failure leaves "New activity" (`23e00ad5`). | Android has no Notification Service Extension. `AndroidRelayPushNotificationSink` decrypts in-process (AES-256-GCM, `nonce\|\|ciphertext\|\|tag`, AAD `hermex-preview-v1:<sha256(install_key) hex>`) before `NotificationCompat.notify`, using the pairing in `SecretStore`; the plaintext is never written to disk or logs and no plaintext travels in the tap intent. Taps deep-link to `hermes-agent://chat?serverId=…&sessionId=…`, read by `MainActivity.onCreate` on a cold start and `onNewIntent` when warm. | #49 |
