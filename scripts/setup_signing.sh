#!/usr/bin/env bash
# Execute once, in an authenticated GitHub CLI session owned by Viozey1.
# Generates credentials locally and streams them directly into encrypted Actions Secrets.
# Do not run with bash -x.
set -euo pipefail
set +x
umask 077
repo=Viozey1/CloudBot
for cmd in gh keytool openssl base64 tr; do command -v "$cmd" >/dev/null || { echo "Missing: $cmd" >&2; exit 1; }; done
account="$(gh api user --jq '.login')"
[[ "$account" == "Viozey1" ]] || { echo "Sign in as Viozey1." >&2; exit 1; }
names="$(gh secret list --repo "$repo" --json name --jq '.[].name')"
if [[ -n "${1:-}" ]]; then
  # Resume a failed setup from its original temporary directory, never generate a new key.
  stage="$1"
  [[ -f "$stage/cloudbot-release.p12" && -f "$stage/password" ]] || { echo "Invalid resume directory" >&2; exit 1; }
else
  if printf '%s\n' "$names" | grep -Eq '^CLOUDBOT_KEYSTORE_(B64|PASSWORD)$'; then
    echo "Signing secrets already exist or setup was interrupted; refusing to rotate." >&2
    exit 1
  fi
  stage="$(mktemp -d "${TMPDIR:-/tmp}/cloudbot-signing.XXXXXX")"
  openssl rand -hex 32 | tr -d '\n' > "$stage/password"
  keytool -genkeypair -alias cloudbot -keyalg RSA -keysize 3072 -validity 10000 \
    -keystore "$stage/cloudbot-release.p12" -storetype PKCS12 \
    -storepass:file "$stage/password" -keypass:file "$stage/password" \
    -dname "CN=CloudBot, O=CloudBot, C=TR" -noprompt
fi
trap 'echo "Setup did not finish. Secure temporary files retained at $stage; resume with that directory." >&2' ERR
keytool -list -alias cloudbot -keystore "$stage/cloudbot-release.p12" -storetype PKCS12 -storepass:file "$stage/password" >/dev/null
if ! printf '%s\n' "$names" | grep -qx CLOUDBOT_KEYSTORE_B64; then
  base64 "$stage/cloudbot-release.p12" | tr -d '\n' | gh secret set CLOUDBOT_KEYSTORE_B64 --repo "$repo"
fi
if ! printf '%s\n' "$names" | grep -qx CLOUDBOT_KEYSTORE_PASSWORD; then
  gh secret set CLOUDBOT_KEYSTORE_PASSWORD --repo "$repo" < "$stage/password"
fi
names="$(gh secret list --repo "$repo" --json name --jq '.[].name')"
printf '%s\n' "$names" | grep -qx CLOUDBOT_KEYSTORE_B64
printf '%s\n' "$names" | grep -qx CLOUDBOT_KEYSTORE_PASSWORD
echo "Both GitHub Actions secret names verified. Signing certificate SHA-256:"
keytool -exportcert -alias cloudbot -keystore "$stage/cloudbot-release.p12" -storetype PKCS12 -storepass:file "$stage/password" | sha256sum
echo "Key and password uploaded to repository secrets. Remove temporary files after successful first signed CI, or retain only as an offline backup with your consent."
echo "Private staging directory: $stage (do not share)"
trap - ERR
