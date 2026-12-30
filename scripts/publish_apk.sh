#!/usr/bin/env bash
# Publish only after the CI tests and assembly succeed. No ZIP APK artifact.
set -euo pipefail
: "${GITHUB_RUN_NUMBER:?}" "${GITHUB_SHA:?}" "${GITHUB_REPOSITORY:?}" "${ANDROID_HOME:?}" "${GH_TOKEN:?}" "${CLOUDBOT_SIGNER_SHA256:?}"
[[ "$GITHUB_RUN_NUMBER" =~ ^[1-9][0-9]*$ ]]
[[ "$GITHUB_SHA" =~ ^[0-9a-f]{40}$ ]]
[[ "${GITHUB_REF:-}" == "refs/heads/main" ]]
tag="v0.1.$GITHUB_RUN_NUMBER"
version="0.1.$GITHUB_RUN_NUMBER"
source_apk="app/build/outputs/apk/release/app-release.apk"
test -s "$source_apk"
cp "$source_apk" CloudBot.apk
tools="$ANDROID_HOME/build-tools/35.0.0"
signer_report="$("$tools/apksigner" verify --verbose --print-certs CloudBot.apk)"
actual_signer="$(printf '%s\n' "$signer_report" | sed -n 's/^Signer #1 certificate SHA-256 digest: //p')"
[[ "$actual_signer" == "$CLOUDBOT_SIGNER_SHA256" ]]
echo "Permanent signing certificate verified."
badging="$("$tools/aapt" dump badging CloudBot.apk)"
package_line="$(printf '%s\n' "$badging" | sed -n '1p')"
[[ "$package_line" == *"name='com.bulut.cloudbot'"* ]]
[[ "$package_line" == *"versionCode='$GITHUB_RUN_NUMBER'"* ]]
[[ "$package_line" == *"versionName='$version'"* ]]
checksum="$(sha256sum CloudBot.apk | cut -d ' ' -f 1)"
# A retry must never overwrite an existing published APK or move its tag.
if gh release view "$tag" --repo "$GITHUB_REPOSITORY" --json isDraft,assets > existing-release.json 2>/dev/null; then
    actual="$(gh api "repos/$GITHUB_REPOSITORY/git/ref/tags/$tag" --jq '.object.sha')"
    [[ "$actual" == "$GITHUB_SHA" ]]
    jq -e '.isDraft == false and any(.assets[]; .name == "CloudBot.apk" and .size > 0)' existing-release.json >/dev/null
    echo "Existing release verified; no asset overwrite: $tag"
else
    gh release create "$tag" CloudBot.apk --repo "$GITHUB_REPOSITORY" --target "$GITHUB_SHA" \
        --title "CloudBot $version (test)" --prerelease \
        --notes "CI test APK. Build $GITHUB_RUN_NUMBER. Commit $GITHUB_SHA. SHA-256: $checksum. Permanent release signing. Certificate SHA-256: $CLOUDBOT_SIGNER_SHA256."
fi
# Confirm the published release contains the direct APK asset.
gh release view "$tag" --repo "$GITHUB_REPOSITORY" --json isDraft,assets,url > published-release.json
jq -e '.isDraft == false and any(.assets[]; .name == "CloudBot.apk" and .size > 0)' published-release.json >/dev/null
jq -r '.url' published-release.json
