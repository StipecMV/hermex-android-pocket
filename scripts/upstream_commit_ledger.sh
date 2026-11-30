#!/usr/bin/env bash
# Build a porting-ledger seed from an upstream repo's commit window.
#
# usage: upstream_commit_ledger.sh OWNER/REPO SINCE UNTIL [PER_PAGE]
#        SINCE/UNTIL are ISO-8601 timestamps, e.g. 2026-08-24T00:00:00Z
#
# Emits TSV: sha  date  kind  area  status  message
# status: port-1to1 (fix/perf), port-topic (feat), skip-platform (OS/Apple-only), todo
set -euo pipefail

REPO="${1:?usage: upstream_commit_ledger.sh OWNER/REPO SINCE UNTIL [PER_PAGE]}"
SINCE="${2:?missing SINCE timestamp}"
UNTIL="${3:?missing UNTIL timestamp}"
PER="${4:-100}"

gh api --paginate "repos/${REPO}/commits?since=${SINCE}&until=${UNTIL}&per_page=${PER}" \
  --jq '[.[] | {sha: .sha[0:8], date: (.commit.author.date[0:10]), msg: (.commit.message | split("\n")[0])}] | .[] | [.sha, .date, .msg] | @tsv' \
| awk -F'\t' 'BEGIN { OFS="\t"; print "sha", "date", "kind", "area", "status", "message" }
{
  msg = $3; kind = "other"; area = "-";
  if (match(msg, /^[a-z]+\([^)]+\)/)) {
    split(substr(msg, RSTART, RLENGTH), parts, "(");
    kind = parts[1]; area = parts[2]; gsub(/\)/, "", area);
  }
  status = "todo";
  low = tolower(msg);
  if (low ~ /(live-activity|activitykit|widgetkit|watch ?app|watchos|carplay|app ?intents?|testflight|xcstrings|swiftui|uikit|app ?store|dynamic island|sf ?symbol|iphone|ipad|macos)/) {
    status = "skip-platform";
  } else if (kind == "fix" || kind == "perf") {
    status = "port-1to1";
  } else if (kind == "feat") {
    status = "port-topic";
  }
  print $1, $2, kind, area, status, msg;
}'
