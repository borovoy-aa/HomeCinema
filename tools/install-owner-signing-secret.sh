#!/usr/bin/env bash
# One-time transfer from the ORIGINAL private execution environment.
# No key or password must ever be sent through chat, logs, repo or artifacts.
set -euo pipefail
set +x
: "${HC_KEYSTORE:?Path to existing owner PKCS12}"
: "${HC_PASSWORD_FILE:?Path to existing private password file}"
repo=borovoy-aa/HomeCinema
env_name=node01-owner-signing
base="repos/$repo/environments/$env_name"
owner=283e593b81c7411c881c38ef08f328adb341f2d603dc5e9bf56d9863aa731537
test -f "$HC_KEYSTORE" && test -s "$HC_PASSWORD_FILE"
cert="$(keytool -exportcert -alias homecinema -storetype PKCS12 -keystore "$HC_KEYSTORE" -storepass:file "$HC_PASSWORD_FILE" | sha256sum | cut -d' ' -f1)"
[[ "$cert" == "$owner" ]] || { echo 'Existing key does not match published owner certificate'; exit 1; }
# Require preconfigured main-only deployment environment; never weaken or
# silently replace an existing policy. GitHub CLI session must be authorized.
gh api "$base" | jq -e '.deployment_branch_policy.custom_branch_policies==true and .deployment_branch_policy.protected_branches==false' >/dev/null
gh api "$base/deployment-branch-policies" | jq -e '.total_count==1 and (.branch_policies|length)==1 and .branch_policies[0].name=="main" and .branch_policies[0].type=="branch"' >/dev/null
# GitHub secret size limit applies to the base64-encoded data.
(( $(wc -c < "$HC_KEYSTORE") <= 36864 ))
names="$(gh secret list -R "$repo" --env "$env_name" --json name)"
if ! jq -e 'any(.[]; .name=="NODE01_OWNER_KEY_B64")' <<<"$names" >/dev/null; then
  base64 -w0 "$HC_KEYSTORE" | gh secret set NODE01_OWNER_KEY_B64 -R "$repo" --env "$env_name"
fi
if ! jq -e 'any(.[]; .name=="NODE01_OWNER_KEY_PASSWORD")' <<<"$names" >/dev/null; then
  IFS= read -r password < "$HC_PASSWORD_FILE" || test -n "${password:-}"
  test -n "$password"
  printf '%s' "$password" | gh secret set NODE01_OWNER_KEY_PASSWORD -R "$repo" --env "$env_name"
  unset password
fi
gh secret list -R "$repo" --env "$env_name" --json name | jq -e '[.[].name] | index("NODE01_OWNER_KEY_B64")!=null and index("NODE01_OWNER_KEY_PASSWORD")!=null' >/dev/null
echo 'Owner certificate verified; both environment secrets exist. Validate with sign-only workflow.'
