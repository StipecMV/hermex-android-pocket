# BOARD — Hermex Pocket

Generated from StipecMV/hermex-android-pocket issues. Do not edit by hand.

## DOING (12)

| # | area | title | assignee |
|---|---|---|---|
| [#157](https://github.com/StipecMV/hermex-android-pocket/issues/157) | platform | port(platform): remote Screen — watch and control a host's desktop | — |
| [#160](https://github.com/StipecMV/hermex-android-pocket/issues/160) | chat | port(chat): close the transcript-surface gaps from the parity audit | — |
| [#161](https://github.com/StipecMV/hermex-android-pocket/issues/161) | sessions | port(sessions): close the session, workspace, tasks and kanban gaps | — |
| [#162](https://github.com/StipecMV/hermex-android-pocket/issues/162) | platform | port(settings): close the settings and onboarding gaps | — |
| [#163](https://github.com/StipecMV/hermex-android-pocket/issues/163) | transport | port(push): notification envelope, presence and preferences | — |
| [#223](https://github.com/StipecMV/hermex-android-pocket/issues/223) | bots | port(bots): Desktop-task subject copy and the remaining server-request answers | — |
| [#224](https://github.com/StipecMV/hermex-android-pocket/issues/224) | bots | port(bots): organize the roster — pin, hide, sections, delete and duplicate | — |
| [#225](https://github.com/StipecMV/hermex-android-pocket/issues/225) | bots | port(bots): group chats — rooms, member seating and the shared transcript | — |
| [#266](https://github.com/StipecMV/hermex-android-pocket/issues/266) | bots | port(bots): the bot editor's Appearance and Capabilities sections | — |
| [#305](https://github.com/StipecMV/hermex-android-pocket/issues/305) | platform | port(platform): Screen pinch-zoom + pan viewport missing on Android [ios ScreenCanvas] | — |
| [#306](https://github.com/StipecMV/hermex-android-pocket/issues/306) | platform | port(platform): #157 input slice has no unit tests — port iOS ScreenSessionTests input cases [ios ScreenSessionTests] | — |
| [#307](https://github.com/StipecMV/hermex-android-pocket/issues/307) | platform | port(platform): Screen hardware-key events have no focus owner — dead without a focused node [ios ScreenCanvas pressesBegan] | — |

## REVIEW (0)

_empty_

## TODO (9)

| # | area | title | assignee |
|---|---|---|---|
| [#53](https://github.com/StipecMV/hermex-android-pocket/issues/53) | platform | F8: translate the 320 UI strings missing from the String Catalog (#664) [5c80fd75] | StipecMV |
| [#57](https://github.com/StipecMV/hermex-android-pocket/issues/57) | tests | F9: open the 1.6 release train (#313) [d92d574c] | — |
| [#58](https://github.com/StipecMV/hermex-android-pocket/issues/58) | tests | F9: open the 1.7 release train (#414) [dd5c3e59] | — |
| [#59](https://github.com/StipecMV/hermex-android-pocket/issues/59) | tests | F9: prefer gh for screenshot uploads (#525) [fb10a6dd] | — |
| [#60](https://github.com/StipecMV/hermex-android-pocket/issues/60) | tests | F9: trim the slowest XCTests so PR CI finishes sooner (#568) [ae8c52de] | — |
| [#62](https://github.com/StipecMV/hermex-android-pocket/issues/62) | platform | F9: release 2.2.0 checklist and store metadata | — |
| [#113](https://github.com/StipecMV/hermex-android-pocket/issues/113) | platform | F7: end-to-end push test on a real host | — |
| [#275](https://github.com/StipecMV/hermex-android-pocket/issues/275) | platform | push: the live relay rejects every POST (400) and no device has ever registered | — |
| [#295](https://github.com/StipecMV/hermex-android-pocket/issues/295) | bots | port(bots): roster never passes avatars, so Desktop bot faces never render [ios BotAvatarStore] | — |

## DONE (89)

| # | area | title | assignee |
|---|---|---|---|
| [#1](https://github.com/StipecMV/hermex-android-pocket/issues/1) | transport | F3: network-change probe (iOS probeDeadline 8 s, #1372) | — |
| [#2](https://github.com/StipecMV/hermex-android-pocket/issues/2) | chat | F4: wire the host socket into ChatRepository | StipecMV |
| [#3](https://github.com/StipecMV/hermex-android-pocket/issues/3) | chat | F4: host stream — message.delta into the transcript | StipecMV |
| [#4](https://github.com/StipecMV/hermex-android-pocket/issues/4) | chat | F4: approvals and clarify prompts on the host | StipecMV |
| [#5](https://github.com/StipecMV/hermex-android-pocket/issues/5) | chat | F4: attachments on the host (file.attach) | StipecMV |
| [#6](https://github.com/StipecMV/hermex-android-pocket/issues/6) | bots | F5: Bots — first slice (list + open a bot screen) | StipecMV |
| [#7](https://github.com/StipecMV/hermex-android-pocket/issues/7) | sessions | F6: sessions CRUD over the host | StipecMV |
| [#8](https://github.com/StipecMV/hermex-android-pocket/issues/8) | platform | F7: push pairing groundwork | StipecMV |
| [#9](https://github.com/StipecMV/hermex-android-pocket/issues/9) | chat | B2: remaining chat rows — batch 1 (logic-or-ui) | StipecMV |
| [#10](https://github.com/StipecMV/hermex-android-pocket/issues/10) | tests | Tests: instrumented coverage for :core:hermes-transport | StipecMV |
| [#11](https://github.com/StipecMV/hermex-android-pocket/issues/11) | tests | Tests: parity gates on every PR (endpoint + localization) | StipecMV |
| [#12](https://github.com/StipecMV/hermex-android-pocket/issues/12) | arch | Arch: ADR — ownership boundaries between transport and chat | StipecMV |
| [#21](https://github.com/StipecMV/hermex-android-pocket/issues/21) | tests | CI: android-ci device-test steps fail on every branch (pixel2api27Setup) | StipecMV |
| [#31](https://github.com/StipecMV/hermex-android-pocket/issues/31) | chat | F4: persist composer attachments and settings with drafts (#298) [1a9f409b] | StipecMV |
| [#32](https://github.com/StipecMV/hermex-android-pocket/issues/32) | chat | F4: skip replay buffering on normal streams [ebb376bf] | StipecMV |
| [#33](https://github.com/StipecMV/hermex-android-pocket/issues/33) | chat | F4: keep uncached optimistic messages across active-stream reloads [4fa0b31b] | StipecMV |
| [#34](https://github.com/StipecMV/hermex-android-pocket/issues/34) | chat | F4: skip redundant stream observation writes (#296) [cf0e59ce] | StipecMV |
| [#35](https://github.com/StipecMV/hermex-android-pocket/issues/35) | chat | F4: serialize foreground stream recovery (#314) [a6aaf599] | StipecMV |
| [#36](https://github.com/StipecMV/hermex-android-pocket/issues/36) | bots | F5: answer approvals, questions and credential prompts from the phone (#504) [a3bfd683] | StipecMV |
| [#37](https://github.com/StipecMV/hermex-android-pocket/issues/37) | bots | F5: show tools, reasoning and work progress in chat (#503) [6f3abb3a] | StipecMV |
| [#38](https://github.com/StipecMV/hermex-android-pocket/issues/38) | bots | F5: show Desktop avatars and Profile identity in the Bots inbox (#502) [492afe81] | StipecMV |
| [#39](https://github.com/StipecMV/hermex-android-pocket/issues/39) | bots | F5: pin the tested hermes-agent version and warn on untested servers (#500) [f965bd96] | StipecMV |
| [#41](https://github.com/StipecMV/hermex-android-pocket/issues/41) | bots | F5: add Bot Mode preview behind a default-off toggle (#498) [2edc8166] | StipecMV |
| [#42](https://github.com/StipecMV/hermex-android-pocket/issues/42) | sessions | F6: continue CLI and messaging sessions (#320) [89e76b71] | StipecMV |
| [#43](https://github.com/StipecMV/hermex-android-pocket/issues/43) | sessions | F6: hide all chat git controls (#329) [75211ad0] | StipecMV |
| [#44](https://github.com/StipecMV/hermex-android-pocket/issues/44) | sessions | F6: restore the browsed Board per server after relaunch (#339) [c9b70dc2] | StipecMV |
| [#45](https://github.com/StipecMV/hermex-android-pocket/issues/45) | sessions | F6: match the Default Profile sheet to the shared model picker (#373) [2739afe3] | StipecMV |
| [#46](https://github.com/StipecMV/hermex-android-pocket/issues/46) | sessions | F6: share the composer's model picker with Settings > Default Model (#372) [b4f1d4b4] | StipecMV |
| [#47](https://github.com/StipecMV/hermex-android-pocket/issues/47) | platform | F7: keep bot notifications live while the phone is locked | StipecMV |
| [#48](https://github.com/StipecMV/hermex-android-pocket/issues/48) | platform | F7: describe the relay honestly in README and docs (#587) [24a739e8] | StipecMV |
| [#49](https://github.com/StipecMV/hermex-android-pocket/issues/49) | platform | F7: decrypt notification previews on device and route taps to the session | StipecMV |
| [#50](https://github.com/StipecMV/hermex-android-pocket/issues/50) | platform | F7: register the device and keep the relay token in the Keystore | StipecMV |
| [#51](https://github.com/StipecMV/hermex-android-pocket/issues/51) | platform | F7: enable notifications from the Hermes connection screen (#581) [f4b4f147] | StipecMV |
| [#52](https://github.com/StipecMV/hermex-android-pocket/issues/52) | platform | F8: fail PRs that add UI strings missing from the String Catalog (#668) [952c7477] | StipecMV |
| [#54](https://github.com/StipecMV/hermex-android-pocket/issues/54) | platform | F8: map shared files instead of holding every attachment in memory (#734) [112ca1c6] | StipecMV |
| [#55](https://github.com/StipecMV/hermex-android-pocket/issues/55) | platform | F8: count chats, not folders, in the missing-folder report line (#1231) [6518fdcf] | StipecMV |
| [#56](https://github.com/StipecMV/hermex-android-pocket/issues/56) | platform | F8: round the chat's Files button and float the home's bottom bar (#1251) [23fa26b4] | StipecMV |
| [#61](https://github.com/StipecMV/hermex-android-pocket/issues/61) | tests | F9: parity report F0–F9 against the pinned v2.2.0 tag | StipecMV |
| [#63](https://github.com/StipecMV/hermex-android-pocket/issues/63) | tests | F9: crash-free smoke on a real device | — |
| [#64](https://github.com/StipecMV/hermex-android-pocket/issues/64) | arch | F9: document the deviations from iOS once, in one table | — |
| [#87](https://github.com/StipecMV/hermex-android-pocket/issues/87) | tests | CI: leaked coroutine poisons the next runTest (UncaughtExceptionsBeforeTest) and fails random PRs | StipecMV |
| [#97](https://github.com/StipecMV/hermex-android-pocket/issues/97) | tests | test(chat): ChatReplayStreamDedupTest is flaky on master (replayed token tail re-appended) | StipecMV |
| [#110](https://github.com/StipecMV/hermex-android-pocket/issues/110) | platform | F7: receive relay pushes in a FirebaseMessaging service (intake) | — |
| [#111](https://github.com/StipecMV/hermex-android-pocket/issues/111) | platform | F7: implement the Android relay contract the app expects | — |
| [#112](https://github.com/StipecMV/hermex-android-pocket/issues/112) | platform | F7: wire push enablement into the UI and the foreground service | — |
| [#123](https://github.com/StipecMV/hermex-android-pocket/issues/123) | tests | push: #119 landed the session/gate seams but nothing constructs them | — |
| [#129](https://github.com/StipecMV/hermex-android-pocket/issues/129) | platform | CI: release job publishes tracked dist/ files → duplicate asset name fails GH release (android-v1.1.17) | — |
| [#137](https://github.com/StipecMV/hermex-android-pocket/issues/137) | tests | CI: flaky ChatDraftAttachmentRestoreTest keeps master red (reopeningChatReUploads...) [c370d5cc] | — |
| [#141](https://github.com/StipecMV/hermex-android-pocket/issues/141) | platform | F7: the push row is still hard-disabled — Registrar never offers an enable run | — |
| [#144](https://github.com/StipecMV/hermex-android-pocket/issues/144) | transport | F8: transport — session.workspace.move RPC (Move to Project / Move to Hermes) [122adb7a] | — |
| [#145](https://github.com/StipecMV/hermex-android-pocket/issues/145) | sessions | F8: Move to Hermes — scan + reconcile (pure logic, no UI) [122adb7a] | — |
| [#146](https://github.com/StipecMV/hermex-android-pocket/issues/146) | sessions | F8: Move to Hermes — runner + journal (resumable apply) [122adb7a] | — |
| [#147](https://github.com/StipecMV/hermex-android-pocket/issues/147) | platform | F8: Move to Hermes — Compose screen + settings entry [122adb7a] | — |
| [#148](https://github.com/StipecMV/hermex-android-pocket/issues/148) | platform | port(settings): Add Server detects dashboard vs webui and signs in like iOS (#1539) | — |
| [#153](https://github.com/StipecMV/hermex-android-pocket/issues/153) | bots | port(bots): open a bot from the roster and chat with it | — |
| [#154](https://github.com/StipecMV/hermex-android-pocket/issues/154) | bots | port(bots): edit a bot's persona (identity, description, instructions) | — |
| [#155](https://github.com/StipecMV/hermex-android-pocket/issues/155) | bots | port(bots): per-bot default model and provider | — |
| [#156](https://github.com/StipecMV/hermex-android-pocket/issues/156) | platform | port(platform): Move to Hermes — migrate webui chats into a Hermes host | — |
| [#158](https://github.com/StipecMV/hermex-android-pocket/issues/158) | transport | port(transport): chat must open the /api/ws gateway, not the SSE stream | — |
| [#159](https://github.com/StipecMV/hermex-android-pocket/issues/159) | transport | port(push): enrollment must prepare the host, not just read the pairing | — |
| [#170](https://github.com/StipecMV/hermex-android-pocket/issues/170) | platform | port(settings): a 401 from /api/status must fall through to the webui path, not block Add Server | — |
| [#174](https://github.com/StipecMV/hermex-android-pocket/issues/174) | bots | port(bots): roster tap must open the bot's canonical session, not create a new chat | — |
| [#176](https://github.com/StipecMV/hermex-android-pocket/issues/176) | platform | port(settings): classify /api/status as iOS does — a 403 is a refusal, not the webui gate | — |
| [#177](https://github.com/StipecMV/hermex-android-pocket/issues/177) | sessions | port(move): serialize journal appends so concurrent writes cannot collide on the line sequence | — |
| [#181](https://github.com/StipecMV/hermex-android-pocket/issues/181) | arch | chore(parity): re-vendor HermesMobile reference tree to iOS v2.2.0 and re-baseline parity gates | — |
| [#186](https://github.com/StipecMV/hermex-android-pocket/issues/186) | chat | fix(tests): probe wait budget (5s) is shorter than the probe deadline (8s) — flakes the release gate | — |
| [#204](https://github.com/StipecMV/hermex-android-pocket/issues/204) | platform | fix(move): the Move screen promises a chat copy the runner never performs | — |
| [#205](https://github.com/StipecMV/hermex-android-pocket/issues/205) | chat | fix(bots): a bot with no canonical chat must refuse, not create a session | — |
| [#209](https://github.com/StipecMV/hermex-android-pocket/issues/209) | sessions | fix(sessions): Duplicate must copy through /api/session/duplicate, not fork through /api/session/branch | — |
| [#210](https://github.com/StipecMV/hermex-android-pocket/issues/210) | sessions | fix(sessions): moving a streaming session must show the host's 503 refusal, not the generic error | — |
| [#211](https://github.com/StipecMV/hermex-android-pocket/issues/211) | platform | port(settings): host update flow — /api/hermes/update check, apply, receipt, rollback and held builds | — |
| [#218](https://github.com/StipecMV/hermex-android-pocket/issues/218) | transport | fix(transport): master red — HermesEventParserTest uses todo.updated as its unknown-event fixture | — |
| [#220](https://github.com/StipecMV/hermex-android-pocket/issues/220) | tests | fix(ci): Android CI and the release workflow never run :core:hermes-transport:test | — |
| [#231](https://github.com/StipecMV/hermex-android-pocket/issues/231) | tests | fix(ci): endpoint parity gate cannot see iOS routes built by HermesREST.screenRoute | — |
| [#233](https://github.com/StipecMV/hermex-android-pocket/issues/233) | bots | port(bots): seed the roster seen watermarks so a never-opened bot can read unread | — |
| [#235](https://github.com/StipecMV/hermex-android-pocket/issues/235) | chat | port(chat): read the host's queued admissions — the lost-turn row has no data source and the queued row is phone-local | — |
| [#241](https://github.com/StipecMV/hermex-android-pocket/issues/241) | chat | port(chat): a legacy approval/clarify server request is dropped and has no session filter | — |
| [#242](https://github.com/StipecMV/hermex-android-pocket/issues/242) | transport | port(transport): server-request answers never use request.answer and lose the ok/expired receipt | — |
| [#243](https://github.com/StipecMV/hermex-android-pocket/issues/243) | bots | port(bots): BotServerRequest classification departs from iOS (choices fallback, approval scope, invented mcp.setup) | — |
| [#251](https://github.com/StipecMV/hermex-android-pocket/issues/251) | chat | port(chat): the turn-outcome card is lost on every reattach — session.resume's inflight is never read | — |
| [#252](https://github.com/StipecMV/hermex-android-pocket/issues/252) | chat | port(sessions): SessionSearchExcerpt.fromHermesSnippet has no caller — the Hermes-host search it formats is not ported | — |
| [#260](https://github.com/StipecMV/hermex-android-pocket/issues/260) | bots | port(bots): Desktop-task card hardcodes the bot subject — iOS switches bot/hermes | — |
| [#261](https://github.com/StipecMV/hermex-android-pocket/issues/261) | chat | port(chat): turn-outcome Retry posts the webui retry route instead of rewinding the failed turn | — |
| [#262](https://github.com/StipecMV/hermex-android-pocket/issues/262) | chat | port(chat): turn-outcome reset line never expires — its clock is memoised per resetsAt | — |
| [#280](https://github.com/StipecMV/hermex-android-pocket/issues/280) | platform | port(push): the relay refuses every Live-Activity progress event [/notify] | — |
| [#281](https://github.com/StipecMV/hermex-android-pocket/issues/281) | platform | port(push): relay 2xx drops the plugin result word [/notify] | — |
| [#282](https://github.com/StipecMV/hermex-android-pocket/issues/282) | platform | port(push): relay messaging path builds a fresh registrar per callback | — |
| [#283](https://github.com/StipecMV/hermex-android-pocket/issues/283) | platform | port(push): relay accepts iOS/APNs registrations it can only deliver to FCM | — |
| [#287](https://github.com/StipecMV/hermex-android-pocket/issues/287) | platform | port(push): relay journal can log the raw install key when the path is percent-encoded | — |
