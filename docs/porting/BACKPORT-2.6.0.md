# Backport iOS v2.5.0 -> v2.6.0 (target prerelease android-v2.6.0)

**Created 2026-12-23.** Upstream `uzairansaruzi/hermex` released **v2.6.0** (tag `44405dfb`, 2026-12-22).
Vendored `HermesMobile/` parity reference is at **v2.5.0** (`UPSTREAM_PARITY_TAG`).

## Goal

Port the v2.5.0 -> v2.6.0 delta 1:1 into Android Hermex Pocket, together with the outstanding
dashboard-host bug fixes (#555 Bot Mode row, #556 Screen display.start, #563 model pick mutate,
#564 update count, #565 Tasks and Kanban order ...), and publish the next prerelease as
**`android-v2.6.0`** (versionName `2.6.0`, versionCode `69`). No 2.5.11.

Tracking epic: **#577**. Child issues: **#569-#576** (one per upstream PR).

## Upstream range (v2.5.0...v2.6.0 = 13 commits)

| Issue | Upstream | Kind | Area | Summary |
|---|---|---|---|---|
| #569 | cd2cb8ff #1931 | fix | transport/sessions | re-detect relayed sessions after a host restart changes its socket shape |
| #570 | b373bf7e #1941 | fix | chat | keep the approval card off queued prompts while the composer is focused |
| #571 | e70feb0a #1942 | fix | chat | stream large Hermes videos in chat and export originals to a file |
| #572 | 9d4cd9db #1933 | feat | chat | context window ring details (categories/files tokens, skipped files) |
| #573 | 06c10a33 #1934 | feat | chat | show the image a tool examined/created inside its tool row |
| #574 | e673a9fa #1935 | feat | chat | edit, steer or delete a queued prompt on a Webapp host |
| #575 | 1165afc2 #1932 | feat | kanban | a Kanban Card gets its own model + Thinking level |
| #576 | 6fc0579e #1936 | feat | chat/a11y | turn headings + read finished replies aloud (VoiceOver -> Android) |

No port: `e43f9f6c` release date/bump, `44405dfb` changelog, `ad54e9f2` release docs,
`11f34c23` swift-packages dep bump, `5f5126e4` iOS-only keyboard test removal.

## Order & method

1. Bump vendored `HermesMobile/` to `v2.6.0` (byte-identical) + `UPSTREAM_PARITY_TAG=v2.6.0`,
   regenerate catalog/parity baselines.
2. Port order: #569 -> #570 -> #571 -> #572 -> #573 -> #574 -> #575 -> #576 (a11y adaptation
   recorded in decisions F10). Each: `port(<area>): ... [ios <sha> #NNNN]`, red-without-fix test,
   full gates, docs row in `docs/porting/android-notes.md`.
3. PR per slice, CI CLEAN, merge, close issue, tick #577.
4. Final: `docs/release/2.6.0.md`, versionCode 69 / versionName 2.6.0, Play changelog `69.txt`,
   release PR, `gh workflow run android-named-release.yml -f tag_name=android-v2.6.0 -f prerelease=true`,
   verify APK via aapt2 (vc69 / 2.6.0). Prerelease test build; full release only on OK.

## Notes

- 2.5.x prereleases were deleted on GitHub (only `android-v1.1.3.1` remains), so 2.6.0 is the first new release since 2.5.10.
