# Porting decisions

Every non-trivial triage decision, so a later session does not re-litigate it.

| iOS sha | Decision | Reason |
|---|---|---|
| `52326039` | ported | 403 must show the server's reason; 401 owns the password copy (iOS #333) |
| `46a34d6c` | ported | plain HTTP allowed for `.ts.net` MagicDNS and single-label LAN hosts (iOS #783) |
| `ce911562` | ported | terminal content fence: tokens queued after `done` cannot re-enter the transcript |
| `b5900d19` | **skip-platform** | fix targets LDSwiftEventSource swallowing `onError`. OkHttp delivers `IOException` already, and a clean EOF is classified by `ChatStreamRecoveryPolicy` — two existing tests assert that contract |
| `b1d2edfa` | **skip-platform** | OkHttpClient is already shared (`client.newBuilder()` in both clients) |
| `a8cb5b67` | blocked-transport | copy change is for Hermes-host users; revisit with F3/F4 |
| `f56f4df8` | blocked-transport | "replace webui server with dashboard" only exists on the Hermes-host path |
| `11726d7b`, `99c19151` | todo | cache fixes target a different storage engine; inspect the Room DAOs in B3 |
| `f1ab1186` | ported | sign-in uses a no-redirect client and follows only same-origin redirects; a 307/308 never replays the password elsewhere (iOS #1282) |
