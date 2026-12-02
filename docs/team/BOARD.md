# BOARD — Hermex Pocket

Generated from StipecMV/hermex-android-pocket issues. Do not edit by hand.

## DOING (0)

_empty_

## REVIEW (20)

| # | area | title | assignee |
|---|---|---|---|
| [#31](https://github.com/StipecMV/hermex-android-pocket/issues/31) | chat | F4: persist composer attachments and settings with drafts (#298) [1a9f409b] | StipecMV |
| [#32](https://github.com/StipecMV/hermex-android-pocket/issues/32) | chat | F4: skip replay buffering on normal streams [ebb376bf] | StipecMV |
| [#33](https://github.com/StipecMV/hermex-android-pocket/issues/33) | chat | F4: keep uncached optimistic messages across active-stream reloads [4fa0b31b] | StipecMV |
| [#34](https://github.com/StipecMV/hermex-android-pocket/issues/34) | chat | F4: skip redundant stream observation writes (#296) [cf0e59ce] | StipecMV |
| [#35](https://github.com/StipecMV/hermex-android-pocket/issues/35) | chat | F4: serialize foreground stream recovery (#314) [a6aaf599] | StipecMV |
| [#36](https://github.com/StipecMV/hermex-android-pocket/issues/36) | bots | F5: answer approvals, questions and credential prompts from the phone (#504) [a3bfd683] | StipecMV |
| [#37](https://github.com/StipecMV/hermex-android-pocket/issues/37) | bots | F5: show tools, reasoning and work progress in chat (#503) [6f3abb3a] | StipecMV |
| [#38](https://github.com/StipecMV/hermex-android-pocket/issues/38) | bots | F5: show Desktop avatars and Profile identity in the Bots inbox (#502) [492afe81] | StipecMV |
| [#39](https://github.com/StipecMV/hermex-android-pocket/issues/39) | bots | F5: pin the tested hermes-agent version and warn on untested servers (#500) [f965bd96] | StipecMV |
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
| [#87](https://github.com/StipecMV/hermex-android-pocket/issues/87) | tests | CI: leaked coroutine poisons the next runTest (UncaughtExceptionsBeforeTest) and fails random PRs | StipecMV |

## TODO (13)

| # | area | title | assignee |
|---|---|---|---|
| [#53](https://github.com/StipecMV/hermex-android-pocket/issues/53) | platform | F8: translate the 320 UI strings missing from the String Catalog (#664) [5c80fd75] | — |
| [#54](https://github.com/StipecMV/hermex-android-pocket/issues/54) | platform | F8: map shared files instead of holding every attachment in memory (#734) [112ca1c6] | — |
| [#55](https://github.com/StipecMV/hermex-android-pocket/issues/55) | platform | F8: count chats, not folders, in the missing-folder report line (#1231) [6518fdcf] | StipecMV |
| [#56](https://github.com/StipecMV/hermex-android-pocket/issues/56) | platform | F8: round the chat's Files button and float the home's bottom bar (#1251) [23fa26b4] | — |
| [#57](https://github.com/StipecMV/hermex-android-pocket/issues/57) | tests | F9: open the 1.6 release train (#313) [d92d574c] | — |
| [#58](https://github.com/StipecMV/hermex-android-pocket/issues/58) | tests | F9: open the 1.7 release train (#414) [dd5c3e59] | — |
| [#59](https://github.com/StipecMV/hermex-android-pocket/issues/59) | tests | F9: prefer gh for screenshot uploads (#525) [fb10a6dd] | — |
| [#60](https://github.com/StipecMV/hermex-android-pocket/issues/60) | tests | F9: trim the slowest XCTests so PR CI finishes sooner (#568) [ae8c52de] | — |
| [#61](https://github.com/StipecMV/hermex-android-pocket/issues/61) | tests | F9: parity report F0–F9 against the pinned v2.2.0 tag | — |
| [#62](https://github.com/StipecMV/hermex-android-pocket/issues/62) | platform | F9: release 2.2.0 checklist and store metadata | — |
| [#63](https://github.com/StipecMV/hermex-android-pocket/issues/63) | tests | F9: crash-free smoke on a real device | — |
| [#64](https://github.com/StipecMV/hermex-android-pocket/issues/64) | arch | F9: document the deviations from iOS once, in one table | — |
| [#97](https://github.com/StipecMV/hermex-android-pocket/issues/97) | tests | test(chat): ChatReplayStreamDedupTest is flaky on master (replayed token tail re-appended) | — |

## DONE (15)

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
| [#41](https://github.com/StipecMV/hermex-android-pocket/issues/41) | bots | F5: add Bot Mode preview behind a default-off toggle (#498) [2edc8166] | StipecMV |
| [#42](https://github.com/StipecMV/hermex-android-pocket/issues/42) | sessions | F6: continue CLI and messaging sessions (#320) [89e76b71] | StipecMV |
