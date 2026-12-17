# Android changelog — cumulative since `android-v1.1.3.1`

**Generated, not authored.** Input:

```bash
git log android-v1.1.3.1..HEAD --oneline --no-merges
```

Run at `54054e7d` (`feat(push): seed the push row from the persisted pairing and gate
notifications [#112] (#119)`): **126 non-merge commits**. The F8/F9 port-completion commits are
summarised in
[Port completion — F8/F9](#port-completion--f8f9-54054e7drelease-commit); the full range
`android-v1.1.3.1..HEAD` holds 600+ non-merge commits. Grouping and wording are a summary of
those subjects; the short SHAs are the anchors, so anything below can be checked with
`git show <sha>`.

**What this is not:** a release announcement. Nothing here has shipped as `2.2.0`, there is no
`android-v2.2.0` tag and no release date is implied. The range also contains the 1.1.4–1.1.16
prereleases, so these are cumulative notes, not "new in 2.2.0". See
[`2.2.0.md`](2.2.0.md) for the release checklist and its parity precondition.

`CHANGELOG.md` at the repository root is not used for this: its version headings map to App
Store (iOS) releases and no Android version has ever been listed there.

## Chat and streaming

- Replay streams are deduped while normal tokens append verbatim (`c6fc61c6`).
- Optimistic rows, a redundant-write guard and serialized recovery on the chat path
  (`cacad1fc`).
- Host attachments go through `file.attach` with path + MIME only (`ef0322a8`).
- Approval and clarification prompts answered on the Hermes host (`9826ad6b`, `d5d3a95d`).
- Tools, reasoning and work progress rendered in chat (`6875f349`).
- Drafts persist composer attachments and settings with them (`8c9de0fe`).
- No forced transcript refresh after a replay attach (`3c3f33c0`).
- Text/rendering fixes carried by the F2 batch: backticked `MEDIA` delivered while inline code
  stays literal (`2b6e5dac`), currency amounts no longer turn prose into TeX (`2150c9e3`),
  reasoning effort carries the active session (`2bbd8bc5`), an attachment without a caption is
  sendable (`8908c066`), a file-only draft queues mid-run (`7ac55c9a`), the composer stays
  editable offline (`28612515`), a refused steer keeps the run alive (`736b2149`), the composer
  error is dismissable (`f377b1f9`), and the stale-runtime 409 is explained (`ef358d2f`).

## Transport — the Hermes host (`/api/ws`)

- Canonical host protocol module (`e6321ead`), typed calls in both dialects (`a9715b3c`),
  socket + subscriptions + reconnect (`26dd4faf`), gateway upgrade auth (`8d07f047`), typed host
  events and heartbeat (`d480d6d2`), and a replay watermark that drops replayed deltas but never
  unnumbered events (`f9d0ae46`).
- `client.capabilities` announced after `gateway.ready` (`fea71c01`).
- Network-change probe finished, with a shared ping and duplicate suppression (`e65252b8`),
  covered by regressions (`e4614069`) and an on-device `gateway.ready` smoke (`a9d6cbb4`).

## Bots

- Approvals, questions and credential prompts answerable from the phone (`d5d3a95d`).
- Desktop avatars and Profile identity in the Bots inbox (`5a570039`).
- Tested `hermes-agent` version pin with an untested-server warning (`cbeafa92`).
- Bot description decoding fixed (`a64c87fe`); Bot Mode preview behind a default-off toggle
  (`b543f266`).

## Sessions, settings, workspace, Kanban

- Sessions CRUD over the host transport (`556d2800`) and bots list/open (`388faef6`).
- CLI and messaging sessions can be continued (`d42ce258`).
- One shared model picker for the composer, Default Model and Default Profile (`54a2786c`).
- The browsed Kanban Board is restored per server (`9ba2d2a1`).
- Chat Git controls hidden behind the Git Actions toggle (`f76e96c1`); the chat Files button
  and home pills audited as already matching the reference (`ef1d4029`).

## Push — groundwork only

The F7 code landed, but **no delivery transport ships**: there is no relay service and no
Firebase project yet (`docs/porting/push-relay.md`, `docs/porting/push-runtime-audit.md`).

- Pairing state model and host contract (`c216d140`).
- Device registration with the relay credential in the Android Keystore (`107c54ee`).
- Preview decryption in-app and deep links into the session (`c32d3ba4`).
- Enablement from the Hermes connection screen (`34cdf17d`), push row seeded from the persisted
  pairing with notifications gated (`54054e7d`).
- Firebase config wired through CI secrets, never through git (`fe5dcad6`).

## Platform, share and localization

- Shared attachments stream from the content provider instead of being buffered (`e3287707`).
- An ongoing notification keeps a running bot turn visible while locked (`889e000f`).
- CI now fails a PR that adds Compose UI copy missing from the string catalog (`834c777f`),
  with the dismiss glyph routed through `HermexIconButton` so the localization parity gate
  passes (`9d06bc57`).

## Documentation and decisions

- ADRs recorded: 12 transport/chat boundary (`e9942d52`), 14 durable draft copies (`19ebd3e8`),
  15 push preview decryption (`e6bb1326`), 16 bot avatar/profile identity (`91f78524`), 17 the
  `hermes-agent` renumber (`2647a74f`), 18 Android push delivery boundary (`7b2a071a`), 19
  screen/session/pairing split (`19e47a64`), 20 one relay contract for both platforms
  (`d8ae2bc9`).
- Parity report F0–F9 snapshot against `v2.2.0` plus its generating script (`e76a22ff`, #61,
  PR #101) — `docs/porting/PARITY-REPORT.md`, `scripts/parity_report.py`.
- `PHASES.md` corrected repeatedly to reflect what actually shipped (`b6519b10`, `811cd7ff`,
  `fecf0bee`, `8f67aaaa`, `b8bd9a48`, `13158448`), including tick 8's finding that the vendored
  reference is iOS 1.4 rather than `v2.2.0`.
- Versioning rule written down: `1.2.0` is skipped and the port lands on `2.2.0` (`4887c02c`).
- Push documented honestly in README and docs (`3f4dce8f`), with a runtime reachability audit
  (`a58423eb`).

## CI, tests and tooling

- PR CI stopped cancelling in-flight runs, which had made every superseded run read as red
  (`bb9a21fb`).
- Device-test gate fixed (`bcf423de`); emulator package installed before managed-device tests
  with an explicit headless GPU (`bbda151a`); the release workflow now checks out the repo
  before it edits the README (`d38cc99f`).
- Regression coverage added per tick for #19/#20, #31–#35, #36–#39, #43–#49 and the host socket
  wiring (`7733e856`, `5dd2e88c`, `f73f2afb`, `3c0528e3`, `49614cb1`).
- Flaky chat tests made deterministic by pumping the reveal scheduler instead of racing it
  (`472597cc`, `b1001e68`, `cf0618a5`, `7fefdd57`, `15229422`).


## Port completion — F8/F9 (54054e7d..release commit)

The rest of the port toward the pinned `v2.2.0` reference (475 non-merge commits after the
draft above). Grouped by area, one anchor per area; every subject is in `git log`.

### Chat

- Settled-turn folding with the thinking/tools three-state picker, fold-finished-turns and
  completion position (`ac2c0624`, `15f69056`), Ask Hermex quote-to-composer (`457350d1`),
  inline HTML reports (`0041815c`), `/btw` side panel (`2bcea193`), tool-result formatting and
  diff blocks (`1646e46c`, `e40b9f31`), approval AI summary (`5688f9d5`), elapsed run pill
  (`5628c2f6`), queue/steer/stop choice (`377b3428`), `/sessions`, `/resume`, `/yolo`
  (`3c9c95e0`), delegated-work strip (`e0f01612`), live Thinking vs settled Thought
  (`df42885e`), image pager (`c97e66fc`), reflow anchor (`be80aa98`), share sheet from the
  lightbox (`66ec264f`), photos via `prompt.submit` (`acbd6239`), theme requests (`6978860e`),
  `/rollback` (`b405d7ce`), `/workspace` + `/interrupt` (`d141b4d2`), unsent New Session
  draft per folder (`3662d49a`), load more (`7f531305`), canonical snapshot prompts
  (`56c87a1c`).
- Composer: `@file` autocomplete with chips (`d1ab305c`); render-side safety fixes (currency,
  MEDIA, attachments) carry the F2 batch above.

### Settings and onboarding

- Browser sign-in (PKCE + loopback) and open-dashboard token sign-in (`035b70f7`), saved
  sign-in reuse with the per-server bot-connection store and the Connect form (`97c35a16`,
  `486`), usage reports consent/preview/weekly send (`6a61a906`), dashboard-only pages —
  API Keys, Plugins, Connected Apps, Profile serving (`c1d2318a`), OIDC / trusted-header
  sign-in semantics (`c82d0b08`), About + diagnostics (`8485b0ed`), Add Server from the home
  switcher (`ede515d0`), session-expired copy and dashboard 401 guard (`483410df`),
  dashboard-only onboarding sign-in (`7850677d`), setup prompt (`762a1d3d`), destructive
  WebUI sign-out (`c07f94de`), host minimum version gate (`4d5e3595`), Replace a saved WebUI
  server with a dashboard (`5bf2f611`).

### Sessions, workspace and Git

- Workspace-wide file search (`b8e799c2`), PDF/audio/video previews with office fallback
  (`8de6c181`), syntax-highlighted source reader (`cf888cc3`), per-file viewed marks
  (`3f8b2a00`), This Branch diff scope (`644a8661`), comment on diff/source lines into the
  chat draft (`161bd1d1`), stalled-scheduler warning (`f8e87239`), task filters and agenda
  (`9d0de2ca`), session search excerpts (`a0380949`).

### Bots, Screen, push, widgets

- Bots: New Group Chat + room rename/disband (`dbc9d554`), group rooms in the roster
  (`d2fc89c4`), roster row actions and section order (`6f8f6fc9`, `4f84077a`), bot editor
  appearance (`ef6613ae`), capabilities (`49b49717`), avatar photo asset (`90b256d1`).
- Screen: take/hand back control (`8fc344aa`), stop + remove-from-host (`8527c010`),
  hardware-key focus owner (`d610078f`), viewport pinch/pan (`508129d5`).
- Push: preference surface + sync journal (`fd690cd9`), first-run notification offer
  (`d12e21fd`), relay activity-token leg (`772b2a50`), collapse same-session banners
  (`446d262f`), relay progress events (`4ef3e201`), registrar singleton fix (`3a243122`),
  relay rejection log path/error/peer (`b94eb29a`).
- Widgets: bot widget (`7ca698d2`), provider limits widget (`0f80735d`).

### i18n and CI

- Android wording pass for iOS/iPhone copy (`#438`), literal catalog keys (`#392`,
  `83e9021f`), expression-site cleanup (`#53`), catalog regeneration (`77590113`).

## Releases cut inside this range

`android-v1.1.15` (`169622fe`, F3 transport) and `android-v1.1.16` (`ad289d43`, F4/F5/F6); the
1.1.4–1.1.14 prereleases came at one F2 slice each. None of them is 2.2.0.

## Regenerating

```bash
git log android-v1.1.3.1..HEAD --oneline --no-merges            # raw input
git log android-v1.1.3.1..HEAD --oneline --no-merges | wc -l    # commit count
```
