# Deviations from iOS

Behaviour where Android cannot do what iOS does, and what the port does instead. One row per
deviation. Android-only rationale that is not a deviation lives in `android-notes.md`.

| # | iOS behaviour | Android equivalent | Issue |
|---|---|---|---|
| 1 | A Notification Service Extension decrypts the sealed preview and rewrites title/subtitle/body before the banner is shown; any failure leaves "New activity" (`23e00ad5`). | Android has no Notification Service Extension. `AndroidRelayPushNotificationSink` decrypts in-process (AES-256-GCM, `nonce\|\|ciphertext\|\|tag`, AAD `hermex-preview-v1:<sha256(install_key) hex>`) before `NotificationCompat.notify`, using the pairing in `SecretStore`; the plaintext is never written to disk or logs and no plaintext travels in the tap intent. Taps deep-link to `hermes-agent://chat?serverId=…&sessionId=…`, read by `MainActivity.onCreate` on a cold start and `onNewIntent` when warm. | #49 |
| 2 | The Notifications section lives on the per-server "Hermes connection" screen (`BotConnectionView` → `HermexPushSectionView`, `f4b4f147`), which the server's Settings row opens. | Android has one connection per server and no separate bot-connection screen (ADR-17), so the same section is a `Notifications` card in Settings for the active server. The copy and the enable/disable routing are identical; only the host surface differs. | #51 |
| 3 | A confirmed enable runs `HermexPushProvisioner`: set the relay env, install the plugin, restart the gateway, read `GET pairing`, register the APNs token (`f4b4f147`). | The phone cannot install or restart a plugin, and the two routes in `push-pairing-host-api.md` are the whole Android host contract (ADR-18 §5). The screen drives `PushPairingMachine` through a `HermesPushPairingSession` port and explains each `PushPairingFailure` in plain words; provisioning stops at the host read. Device registration and the relay calls land in #50 (`PushDeviceRegistrar.create(secrets, client)`), which supplies the real session. Until it does, `HermesPushPairingSession.Unavailable` reports "This build of Hermex can’t receive push notifications." rather than offering a run that cannot finish. | #51 |

## Push notifications on the connection screen (#51)

- **Where it lives.** Settings → `Notifications`, after `Active Server`. iOS renders the section
  inside the saved connection's own screen; Android's connection IS the active server, so the card
  belongs beside the rest of that server's settings and needs no new route.
- **What decides.** `ui/push/HermesPushNotificationsPolicy` is the only decision point: a pure
  router over `(PushPairingState, user action, settings)` that returns the status, the plain-words
  sentence, the optional button and the progress steps. The Compose view forwards the button's
  action and holds no branch on the pairing state.
- **What is not here.** No Notification Service Extension analogue (row 1), no plugin install or
  gateway restart from the phone (row 3), and no store write from the screen: ADR-18 gives the only
  `PushPairingStore` writer to the registrar in `push/`.
- **Permission first.** A tap asks for `POST_NOTIFICATIONS` before the host is touched, and a denied
  permission ends in `Failed(Permission)` with the fix named in the copy; the same state offers the
  permission again on `Try again`.

