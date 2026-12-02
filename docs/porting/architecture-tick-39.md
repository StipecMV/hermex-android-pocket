# Tick 39 — architecture review of #172 (Move runner + journal) and #173 (401 `/api/status`)

Reviewed on `arch/tick-39` at `3985d1e7` (master after #173), against the pinned reference
`.codex-tmp/ios-2.2` (`UPSTREAM_PARITY_TAG` = `v2.2.0`).

- **#172 / #146** — `956ecdca` (merge `e32e2fec`): `MoveToHermesRunner`, `MoveToHermesJournal`,
  `MoveToHermesProgress`, `MoveToHermesReview`, `MoveJournalCodec`, `MoveJournalDatabase`, 22 tests,
  `docs/porting/decisions.md` § F8.
- **#173 / #170** — `f36ead3c` (merge `3985d1e7`): `ApiError`, `HermesApiClient.hostStatus`,
  `AuthRepository.probeHost`, 4 new tests.

## Verdict

**Architecture holds; behaviour does not, in two places.** Both PRs are faithfully structured:
the runner is pure Kotlin over seams (`MoveToHermesJournalStorage`, `MoveToHermesReadTransport`,
`MoveToHermesWrites`, `MoveRunningProbe`), the journal is the only state, the fold is last-wins per
`ChangeKey` exactly as `MoveToHermesProgress.swift` does it, no endpoint or JSON shape was invented,
and the parity pin was not touched. The 22 move tests and the 4 `#170` tests all pass as written
(measured, below).

Against that, two must-fix defects:

1. **#172's journal is appended from up to four coroutines at once**, while the storage that
   production uses derives its line number from `written.size + 1`. iOS cannot hit this because its
   journal and runner are `@MainActor`. Reproduced: a pass over two chats pauses `SaveFailed`, one
   sequence collides, and the second chat's write is never sent.
2. **#173 classifies a 403 by its body**, and swallows every remaining status into "not a
   dashboard". iOS classifies **only** a 401 by body shape and reports 403/5xx as a refusal. The
   new test pins the wrong contract, and the wrong contract came from issue #170's own text.

Because the tests agree with the code, neither defect is visible to the suite; both need a test
that would have failed.

## Findings

### MF1 — a 403 from `/api/status` is read as the webui's gate, and 5xx as "not a dashboard"

* **severity:** must-fix (issue filed, see § Filed issues)
* **android:** `AuthRepository.kt:126-134` — `when (reply.statusCode) { 401, 403 -> { status ?:
  throw ApiError.Http(...); return null } … else -> return null }` (`:128`, `:133`).
  `HermesApiClient.kt:106-110` hands both codes to the probe as `HostStatusReply` instead of an
  error, on the premise that "a 401/403 from this public route is classified by its body shape".
* **test that locks it in:** `AuthRepositoryTest.kt:574-600` — `for (code in listOf(401, 403))`
  (`:578`) asserts `probeServer` returns null for both, and
  `AddServerProbeTest.kt:109-117` then asserts the sheet submits on the webui path.
* **iOS evidence:** `HermesConnection.swift:655-665`
  ```swift
  case 200: guard let body else { throw BotFailure.notDashboard }; return body
  case 401: throw body?.fields != nil ? BotFailure.notDashboard : BotFailure.blocked
  case 404: throw BotFailure.notDashboard
  case 400 where onlyHostRefusalIs400 && …: throw BotFailure.notDashboard
  case let code: throw BotFailure.rejected(code)
  ```
  Only a **401** is body-classified. A 403 — and a 500, and a 400 on the plain `status()` call —
  reaches `case let code: throw BotFailure.rejected(code)`, a refusal the sheet shows, and the
  webui add path is never entered. `BotProtocol.swift:39-47` says the same in words: "a JSON 401
  (the webui's auth gate)" for `notDashboard`, "a 401 whose body is not a JSON object" for
  `blocked`.
* **where the wrong contract came from:** issue #170's body, written by the tick-37 architect,
  reads "a JSON-object 401/**403** … classifies as `notDashboard`" — a reading of
  `BotProtocol.swift:38-49` that the Swift code does not support. The implementation followed the
  issue; the test followed the implementation.
* **why it matters:** an address that answers 403 with a JSON body is a dashboard in front of an
  access proxy (or a dashboard refusing the route), not a webui. Today the sheet silently moves to
  the webui sign-in for it, and iOS would have said "this request was refused". A 5xx is the same
  shape of mistake: `else -> return null` (`:133`) makes a dashboard that is restarting look like
  a webui, and the tap proceeds to `addServer` (`SettingsViewModel.kt:1225-1233`) instead of
  reporting the failure.
* **acceptance:** (a) `probeHost` body-classifies 401 only; 403/500/other non-success statuses
  surface as `ApiError.Http(code, body)` and never return null; (b) the test loops over 401 only
  and gains a 403 case asserting the error, with `HermesConnection.swift:655-665` named in the
  comment; (c) `ApiError.kt:33-37` copy stays the copy for a refused public probe.

### MF2 — the journal is appended concurrently, and its sequence is `written.size + 1`

* **severity:** must-fix (issue filed, see § Filed issues)
* **android:**
  * `MoveJournalDatabase.kt:199-210` — `val seq = written.size + 1` computed **before** a
    suspending `dao.insertLine(...)`, into `written = ArrayList(...)` with no lock; the row's
    primary key is `(journalKey, seq)` with `OnConflictStrategy.ABORT` (`:46-62`, `:75-76`).
  * `MoveToHermesRunner.kt:285-294` — `willDispatch` (which appends `Changing`) runs inside
    `MoveToHermesReconcile.apply`, which fans out through `MoveToHermesRequests.map`
    (`MoveToHermesScan.kt:22-27`: `async` per session group, `PER_SERVER = 4`).
* **iOS evidence:** `MoveToHermesJournal.swift:97` — `@MainActor final class MoveToHermesJournal`
  — and `MoveToHermesRunner.swift:322` — `@MainActor @Observable final class MoveToHermesRunner`.
  Every `journal.append` in the iOS pass (`MoveToHermesRunner.swift:585-592`, called from
  `reconcile` at `:654`, `:668`) is therefore serialized on the main actor: two appends can never
  compute the same line number. The iOS design assumes serialization; the Android port kept the
  algorithm and dropped the isolation.
* **reproduced, not inferred.** A scratch test (deleted before commit) drove the production
  `MoveToHermesRunner.reconcile` over two chats against a storage that copies those three lines
  (`seq = written.size + 1`, a suspending insert, duplicate sequence → `MoveJournalFailure`), with
  `runTest`'s single-threaded scheduler:
  ```
  tick39 state=Paused(pause=SaveFailed) writes=[title:Chat a1b2c3d4] seqs=[1, 2, 3, 4] failures=1
  ```
  Two chats were enough. The first chat's write went out, the second's never did, and the pass
  paused `SaveFailed` — i.e. a Move of any two-or-more chats can never finish a pass, only resume
  into the same collision.
* **second-order:** `written += event` on a plain `ArrayList` is safe only while the runner is
  driven from one thread. If it is ever driven from `Dispatchers.Default` (a worker, an
  instrumentation test), an interleaved `add` can drop an element, after which every later append
  reuses a sequence already on disk and fails until the journal is reopened.
* **why the suite misses it:** the test fake appends without a suspension point
  (`MoveToHermesRunnerTest.kt:296-299`), so `runTest` never interleaves two appends even though
  the production DAO does.
* **acceptance:** one line per intent, numbered `1..n`, whatever the concurrency — a `Mutex` around
  sequence-plus-insert in `RoomMoveJournal` (or an explicit single-writer channel); a runner test
  with ≥3 chats whose journal suspends between computing the sequence and storing it, asserting
  contiguous sequences, no `SaveFailed`, and every planned write sent exactly once.

### SF1 — a repeat move finishes as a silent success

* **severity:** should-fix
* **android:** `MoveToHermesProgress.kt:136-137` builds `targets` as
  `MoveToHermesReconcile.targets(review.entries, emptyMap(), review.firstMove)`; with
  `firstMove = false` and no import outcomes, `targets` is empty, so `unplannedTargets` and
  `operationsToApply` are empty, `runPass` finds no work left and calls `finish`
  (`MoveToHermesRunner.kt:256-259`). The result is `MoveToHermesState.Finished` with
  `changesApplied = 0` and nothing that says why.
* **iOS evidence:** `MoveToHermesReconcile.targets` takes the import outcomes and, for a repeat
  move, returns **only the chats it imported** (`MoveToHermesReconcile.swift`, `targets` /
  `ImportOutcome.Imported`); the report then carries `copied`/`alreadyThere`, which Android's
  report deliberately lacks (`MoveToHermesProgress.kt:10-17`). A row with no import outcome is not
  a finished move on iOS — it is a move that had nothing to do *because the import decided so*.
* **why it matters:** #147 will wire "Copy Missing Chats Again". Nothing in Android computes
  `firstMove` (no move record, `decisions.md` § F8), so either the screen hard-codes `true` and the
  flag is dead, or it passes `false` and the user is told a move finished having done nothing.
* **acceptance:** `start` rejects `firstMove = false` with a `MoveStartFailure` that names the
  missing import step, or the report gains a "nothing to reconcile: this build has no import"
  line. Either way a repeat move must not report `Finished` with an empty report.

### SF2 — the write half is still documented as absent

* **severity:** should-fix
* **android:** `MoveToHermesTransport.kt:9-11` — "the `session.workspace.move` write lands with
  issue #144, so the write half stays an interface with no production implementation yet" — while
  `HermesApiMoveWrites` implements it at `MoveToHermesWrites.kt:59-62`, and `HermesApiMoveReads`
  implements the read half. `#172` added 1,985 lines to this package and left the comment.
* **iOS evidence:** n/a (doc rot); the tick-37 review already recorded the same stale comment
  (`decisions.md` § Tick 37, "Two stale comments"), so this is an unfixed carry-over, not a new
  defect.
* **why it matters:** #147's implementer reads this file first; it says the runner has no write
  transport when it has one.

### N1 — no production caller, and that is the issue's own scope

* **severity:** note
* `grep -rn "MoveToHermesRunner\|RoomMoveJournalStorage\|MoveJournalDatabase.create"` over
  `android/app/src/main` returns only declarations; the runner is constructed in tests only.
  `#146`'s scope says "No UI: expose a callable API plus state, and unit-test it with fakes", and
  `decisions.md` § F8 states "Nothing in the app calls the runner yet — #147 owns the screen". So
  this is a correctly declared gap, not a hidden feature — but it must stay visible in PHASES /
  the board until #147 lands, because F8's `done` row must not read as "Move to Hermes works".

### N2 — `RoomMoveJournalStorage` is the one unexecuted class

* **severity:** note
* No emulator, no instrumentation test: the DAO's SQL, the PK abort MF2 depends on, the FK cascade
  and `withTransaction` have never run. `decisions.md` § F8 says so itself. Until an
  instrumentation test exists, the storage is a schema, not a component.

### N3 — every read follows redirects; iOS treats a cross-host redirect as `blocked`

* **severity:** note (pre-existing, not introduced by #173)
* `HermesApiClient.kt:686` and `:700` call `client.newCall` (redirect-following); only sign-in uses
  the no-redirect client (`:140-142`). `hostStatus` now uses the same following client
  (`HermesApiClient.kt:93`). iOS's `exchange` throws `BotFailure.blocked` when the final URL's host
  differs or the reply is a 3xx (`HermesConnection.swift:684-691`), so an access-proxy sign-in page
  reads as "blocked" on iOS and as "not a dashboard, try the webui path" here. `#173` did not
  create the difference, but it is the path where it costs the user the right message.

### N4 — `hostStatus` is now a second response-reading path

* **severity:** note
* `HermesApiClient.kt:97-124` duplicates the read/limit/close/`ApiError` sequence of
  `executeDataWithHeaders` (`:745-773`) minus the `401 → ApiError.Unauthorized` rule. The split is
  deliberate and documented (`:81-86`), and it is the only way to keep the 401's body. Cost: any
  future change to the shared error mapping has to be mirrored here.

### N5 — ledger and commit references

* **severity:** note
* `docs/porting/upstream-ledger.tsv:241` — row `122adb7a` is still `port-topic`, which is right
  (the feature is partial: no screen, no import, no drafts). But `PORTING.md:25` documents an
  `android_sha` column the TSV does not have, and `#173`'s commit cites
  `[ios BotProtocol.swift:38-49 #170]` — a file:line, not an upstream sha, so the commit is not
  greppable from the ledger. Rule 4 ("ledger or it didn't happen") is satisfied in spirit by #172
  (`[ios 122adb7a #146]`) and only nominally by #173.

### N6 — the caller branch is verified by reading, not by a test

* **severity:** note
* `#170`'s acceptance asked for "unit tests for both branches + the webui fall-through". The tests
  cover `AuthRepository.probeServer` (`AuthRepositoryTest.kt:574-660`) and the pure transitions
  (`AddServerProbeTest.kt:109-117`); `SettingsViewModel.detectOrAddServer`
  (`SettingsViewModel.kt:1213-1257`) — the branch that decides "probe returned null → `addServer`"
  — has no test in this tree (no Robolectric). It reads correctly, and the `NeedsPassword` arm
  records `webuiAnswered` (`:1149-1159`), which is what the second tap relies on. It is still the
  one link in the chain no test exercises.

## Iron-rule check

| rule | verdict | evidence |
|---|---|---|
| **1 — pin** | **holds** | `UPSTREAM_PARITY_TAG` = `v2.2.0`; neither merge touches it or `.codex-tmp/ios-2.2`; `#172` cites `[ios 122adb7a #146]`, `#173` cites `BotProtocol.swift:38-49` (file:line, no sha — N5). The tree the review read is the pinned one. |
| **4 — fixes 1:1, features by topic** | **holds** | `#173` is one fix commit (`f36ead3c`) with its own tests; `#172` is one topic branch (`956ecdca`) carrying runner+journal+codec+storage+decisions together, not a replay of upstream commits. The split between the two is clean (settings/probe vs move). |
| **5 — re-implementation** | **holds, one note** | No second implementation of an existing Android class: the runner/journal/move types are new ports of iOS types, `MoveJournalClaims` mirrors `MoveToHermesJournal.claimed`, and `ChangeKey(id, profile, field)` is the iOS `ChangeKey`. The one duplication is `executeHostStatus` vs `executeDataWithHeaders` (N4), forced by the 401 rule and documented. |
| **6 — ledger** | **fails, bookkeeping only** | No ledger row moved for either PR; `122adb7a` stays `port-topic` (correct — the feature is incomplete), but `PORTING.md:25` names an `android_sha` column the TSV does not have, and `#173` carries no upstream sha (N5). Nothing here claims a port that did not happen; the record is just not greppable. |
| **11 — no invented behaviour** | **fails once (MF1)** | Every endpoint and payload checked resolves to the pinned tree: `/api/status` as a path constant (not an `Endpoint`, keeping `ci/endpoint_parity.py`'s path set equal, `HermesApiClient.kt:79-86`), `HostStatusReply` adding no field to the host's answer, `session.workspace.move` unchanged. The invention is the **403** branch: `401, 403` where iOS has `401` alone (`AuthRepository.kt:128` vs `HermesConnection.swift:659`), inherited from issue #170's text. |
| *also checked* — tests pin a contract iOS has | **fails once (MF1)** | `AuthRepositoryTest.kt:578`'s `listOf(401, 403)` is the only test in either PR that asserts a contract the reference does not have. The move tests assert the iOS cases and their names match the behaviour (resume after a partial run, per-chat folder count, settle-never-resend); the `SaveFailed` and `Cancelled` tests rely on the fake's non-suspending append, which is why they miss MF2. |

## Gaps

* **No Room execution.** The storage, DAO, schema, PK abort and FK cascade never ran (no emulator,
  no instrumentation test) — MF2's collision was shown against a stand-in that copies the three
  production lines, not against `hermex-move.db`.
* **Scope of the measurement.** Ran `:app:testDebugUnitTest` for `com.uzairansar.hermex.move.*`,
  `AuthRepositoryTest`, `AddServerProbeTest`, `ApiErrorTest` — 146 tests, 0 failures
  (MoveToHermesRunner 13, Journal 9, Reconcile 24, Scan 15, Writes 13, Drafts 11, ApiReads 5,
  AuthRepository 29, AddServerProbe 10, ApiError 8, Title 9). The full suite, `lintDebug` and
  `ci/endpoint_parity.py` did **not** run in this tick.
* **No host was contacted.** The 403/5xx/redirect classification comes from the Swift source, not
  from a hermes-webui or a proxy actually answering; no `/api/status` was curled at `v2.2.0`.
* **No move can be observed end to end.** No screen (#147), no import (`WebuiSessionTransfer`), no
  draft store and no move record: the runner can only be exercised from tests, so `start`'s
  `firstMove` has no producer and SF1 cannot be seen by a user yet.
* **Cancellation is only tested mid-write.** The pass's other cancellation windows (between the
  settle read and the next dispatch, inside `MoveToHermesRequests.map`) are unexercised; the code
  checks `isActive` at `MoveToHermesRunner.kt:257`, `:276`, `:282` and `MoveToHermesReconcile.kt:215`,
  `:228`, which is the right shape, but nothing proves it.

## Filed issues

| finding | issue |
|---|---|
| MF1 | #176 — *port(settings): classify `/api/status` as iOS does — a 403 is a refusal, not the webui gate* |
| MF2 | #177 — *port(move): serialize journal appends so concurrent writes cannot collide on the line sequence* |

SF1/SF2 and the notes (N1–N6) were **not** filed as issues: SF1 is unobservable until #147 wires
the screen, and SF2 is a one-line comment fix in whatever touches the package next.

## What this review does not prove

That the two defects are the only ones. #172 is the first PR in this tree to write durable state
from a coroutine fan-out, and #173 rewrote the one probe every Add Server tap depends on; both
deserve a second reader with a device. No Gradle task other than the four test classes above ran,
and nothing was merged, closed or relabelled by this review.
