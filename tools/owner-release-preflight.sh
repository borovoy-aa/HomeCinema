#!/usr/bin/env bash
# No signing key in this step. Validate authorization and bytes before signing.
set -euo pipefail
: "${REPO:?}" "${RUN_ID:?}" "${SOURCE_SHA:?}" "${INPUT_SHA:?}" "${PREVIOUS_TAG:?}" "${RELEASE_TAG:?}" "${VERSION_CODE:?}" "${RUNNER_TEMP:?}"
[[ "$REPO" == borovoy-aa/HomeCinema && "$RUN_ID" =~ ^[1-9][0-9]{0,15}$ ]]
[[ "$SOURCE_SHA" =~ ^[a-f0-9]{40}$ && "$INPUT_SHA" =~ ^[a-f0-9]{64}$ ]]
[[ "$PREVIOUS_TAG" =~ ^v[0-9]+\.[0-9]+\.[0-9]+(-[a-zA-Z0-9.]+)?$ && "$RELEASE_TAG" =~ ^v[0-9]+\.[0-9]+\.[0-9]+(-[a-zA-Z0-9.]+)?$ ]]
[[ "$PREVIOUS_TAG" != "$RELEASE_TAG" && "$VERSION_CODE" =~ ^[1-9][0-9]{0,8}$ ]]
dir="$RUNNER_TEMP/node01-release"
mkdir -p "$dir"
gh api "repos/$REPO/actions/runs/$RUN_ID" > "$dir/run.json"
jq -e --arg sha "$SOURCE_SHA" '
  .head_sha==$sha and .head_repository.full_name=="borovoy-aa/HomeCinema"
  and .workflow_id==463798350 and .event=="push"
  and .status=="completed" and .conclusion=="success"
' "$dir/run.json" >/dev/null
gh api --method GET "repos/$REPO/actions/runs" -f head_sha="$SOURCE_SHA" -f event=push -f per_page=100 > "$dir/runs.json"
# Require successful last run of each exact workflow at the exact commit.
jq -e --arg sha "$SOURCE_SHA" '
  [.workflow_runs[]|select(.head_sha==$sha and .head_repository.full_name=="borovoy-aa/HomeCinema" and .event=="push")] as $runs
  | [463798350,468031853,468234185] | all(.[]; . as $id |
      ($runs|map(select(.workflow_id==$id))|sort_by(.id)|last|.status=="completed" and .conclusion=="success"))
' "$dir/runs.json" >/dev/null
gh run download "$RUN_ID" -R "$REPO" -n HomeCinema-test-arm64 -D "$dir"
test -f "$dir/app-release.apk"
printf '%s  %s\n' "$INPUT_SHA" "$dir/app-release.apk" | sha256sum -c
gh release view "$PREVIOUS_TAG" -R "$REPO" --json isDraft,assets > "$dir/previous.json"
old_asset="$(jq -er 'select(.isDraft==false) | [.assets[]|.name|select(test("^NODE01-[0-9]+-arm64[.]apk$"))] | select(length==1) | .[0]' "$dir/previous.json")"
gh release download "$PREVIOUS_TAG" -R "$REPO" -p "$old_asset" -O "$dir/previous.apk"
test -s "$dir/previous.apk"
echo "Verified Android, Prowlarr and TV CI on exact source commit; previous APK downloaded."
