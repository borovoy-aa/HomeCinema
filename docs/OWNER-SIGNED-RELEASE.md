# NODE01 owner-signed releases

The build/test workflow never receives the signing key. The separate manual
**NODE01 owner-signed release** workflow lives in the default branch (main),
and checks the exact Android, Prowlarr and TV CI results plus the input APK's
SHA-256. It executes only signing tools from the trusted main revision, not
scripts from the candidate branch or APK. It checks the previous published
phone and TV signer, the same owner certificate after signing, payload parity,
and increasing version codes. The signing job can read but cannot publish.
The separate publish job receives the signed APK and digest, not the key.

One-time setup, on the original private computer or chat holding the existing
owner PKCS12 and password file:
1. In repository Settings → Environments create **node01-owner-signing**. Set
   Deployment branches and tags → Selected branches and tags → one **Branch**
   rule named exactly **main** (no tag or wildcard). Do not add repository-level
   signing secrets. Keep the original key backup privately.
2. In that computer's authenticated GitHub CLI session, use the verified
   tools/install-owner-signing-secret.sh from main with HC_KEYSTORE and
   HC_PASSWORD_FILE pointing to the existing private files. The helper
   checks the owner certificate and the exact main-only policy before upload.
   It sends secrets through standard input to GitHub environment secrets.
   It never prints their values or commits them. If names already exist it
   does not overwrite them. Do not paste the key or password into ChatGPT.
3. Run the workflow with **publish=false**, the exact successful Android run ID,
   commit SHA, digest from CI, prior published tag, target tag and versionCode.
   Confirm both APKs use the existing owner certificate. Then run with publish
   enabled for the approved release (no overwrite or downgrade).

The repository is public. Treat write access to main and changes to this
workflow as security-sensitive; keep candidate development on separate
branches, do not permit untrusted contributors to modify main or grant access
to this environment. Environment secrets are for signing only. An owner review
gate may be added if signing is later delegated to another person. If the
owner key is unavailable, do not generate a substitute; wait for the original
secure environment. The workflow file alone does not establish that secrets
are loaded or signing succeeded.
