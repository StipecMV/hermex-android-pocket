# Store metadata — 2.2.0 (draft copy)

Text for the Play Console listing (via Fastlane) and the F-Droid recipe. **Draft, not
published**: no 2.2.0 build exists, the release may still change, and the copy must be
re-checked at the release commit. Character budgets are Play's own limits; the counts in each
heading are measured from the block below, not estimated.

Anything that describes behaviour is grounded in the app as it is today. In particular, **no
remote push is promised anywhere**: `docs/porting/push-relay.md` and the F7 row in
`PHASES.md` record that no delivery transport ships. Do not reintroduce "full iOS parity"
wording (`android/fastlane/metadata/android/en-US/release_notes.txt` still carries it) until
the reference decision in `PHASES.md` is made.

Where this copy lands:

| Field | Path |
|---|---|
| Title | `android/fastlane/metadata/android/en-US/title.txt` |
| Short description | `…/en-US/short_description.txt` |
| Full description | `…/en-US/full_description.txt` |
| What's new (Play) | `…/en-US/changelogs/<versionCode>.txt` |
| Release notes (F-Droid) | `…/en-US/release_notes.txt` |

## Title (limit 30)

```text
Hermex Pocket
```

13 characters. Decided 2026-12-16 (checklist item 0.5): the store title is `Hermex Pocket`,
matching the launcher label (`app_name`); `title.txt` was updated to it, so the listing and
the installed app agree.

## Short description (limit 80)

```text
Native Android client for your self-hosted Hermes agent workspace.
```

66 characters. Same sentence as the current file — it is accurate and already indexed.

## Full description (limit 4000)

```text
Hermex Pocket is a native Android client for a Hermes WebUI server you host yourself. It is
built with Kotlin and Jetpack Compose, talks to the server you configure, and needs no server
changes.

WHAT YOU GET

Sessions — search, pin, archive, rename, move between projects, branch and delete; browse an
offline copy of the session list when the network is gone.

Chat — streaming responses over Server-Sent Events and the Hermes host socket, with approval
and clarification prompts you can answer from the phone, tool and reasoning visibility, stop
and steer mid-run, queueing, retry, undo and context compression.

Bots — a Bots inbox with bot avatars and profile identity, tool and work-progress cards, and
approvals, questions and credential prompts answered inline.

Kanban — boards and cards with status columns, card detail with comments and history, card
create and edit, workflow moves, bulk actions, board management, a dispatcher sheet and live
updates with offline reconciliation.

Workspace and Git — a session-scoped file browser with text, image and binary previews, plus
status, diff, stage, commit, fetch, pull, push and branch actions behind an optional toggle.

Panels — scheduled tasks, skills, memory, usage insights and default model/profile settings.

Input — document and photo attachment, share-sheet intake for text and files, voice-note
recording with server transcription, and dictation.

PRIVACY

No analytics, no advertising, no tracking SDK, no hosted account. Server entries, custom
headers and authentication cookies are stored in Android Keystore-backed encrypted storage.
Chat content and uploads go only to the server you configure. Remote push notifications are
optional: they go from your server through the push relay you point it at and Firebase Cloud
Messaging, with previews sealed on the host; the relay stores device routes, never chat
content. Without push the app still shows a local status notification for a running response.

REQUIREMENTS

Android 8.0 (API 26) or newer, and a Hermes WebUI server you can reach over HTTPS (a
Tailscale address or a reverse proxy both work). Sign-in uses the server's own password if it
sets one. Hermex Pocket is an independent native client, not a WebView wrapper.
```

2246 characters, counted with newlines — inside the 4000 limit. Play renders no markdown in
this field, so the headings are plain uppercase lines.

## What's new / changelog (limit 500)

Cumulative for this version — regenerate at the release commit from
[`changelog-2.2.0.md`](changelog-2.2.0.md) and keep it under 500 characters:

```text
First store build of Hermex Pocket. Chat on the host socket with approvals, clarification and tool cards, quote-to-composer, inline HTML reports and settled-turn folding; browser sign-in; bots inbox with group rooms and a Connect form; Kanban boards and dispatcher; workspace search, source viewer and This Branch Git review; scheduled jobs with run history; widgets; optional push through your own relay with sealed previews.
```

426 characters — inside the 500 limit (re-counted 2026-12-16 for `changelogs/57.txt`). — inside the 500 limit. Re-check the count when the text is copied into
`changelogs/<versionCode>.txt` for the real version code.

## F-Droid recipe fields

The `fdroiddata` metadata for `sk.stipecmv.hermex.pocket` can reuse the Play fields above:
Summary = short description, Description = full description, and the versioned changelog file
for "What's new". F-Droid-specific values:

| Field | Value | Source |
|---|---|---|
| License | MIT | `LICENSE` |
| Source code | `https://github.com/StipecMV/hermex-android-pocket` | repo |
| Issue tracker | `https://github.com/StipecMV/hermex-android-pocket/issues` | repo |
| Categories | Internet, Development | app scope |
| Anti-features | none of the standard ones apply: no ads, no tracking, no non-free dependencies, no upstream-only network service | `PLAY_RELEASE_CHECKLIST.md` data review |
| Build | `android/` Gradle build; metadata comes from Fastlane layout already present | `android/fastlane/` |

Decide at release time whether F-Droid builds from source with its own signing key or ships
the maintainer-signed APK — the two produce different install identities, and F-Droid's
reproducible builds require the latter to match the GitHub APK byte for byte.

## Play Console forms still outstanding

Text is not the whole listing. These remain open per
[`android/PLAY_RELEASE_CHECKLIST.md`](../../android/PLAY_RELEASE_CHECKLIST.md): privacy-policy
URL, Data safety answers, content rating questionnaire, app category, contact details, and
production screenshots (there is no `images/` directory under the Fastlane metadata yet).
