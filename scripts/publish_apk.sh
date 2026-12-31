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
    mkdir -p update-assets
    # Build direct deltas from the five most recent earlier signed releases.
    prior="$(gh release list --repo "$GITHUB_REPOSITORY" --limit 30 --json tagName,isDraft |
        jq -r '.[] | select(.isDraft == false) | .tagName' |
        grep -E '^v0\.1\.[0-9]+$' | sed 's/v0\.1\.//' | sort -nr | awk -v current="$GITHUB_RUN_NUMBER" '$1 < current' | head -n 5 || true)"
    newest_prior="$(printf '%s\n' "$prior" | head -n 1)"
    for build in $prior; do
        work="$(mktemp -d)"
        delta="update-assets/CloudBot-$build-$GITHUB_RUN_NUMBER.delta"
        echo "Preparing direct delta from v0.1.$build"
        downloaded=false
        for attempt in 1 2 3; do
            if gh release download "v0.1.$build" --repo "$GITHUB_REPOSITORY" --pattern CloudBot.apk --dir "$work" --clobber; then downloaded=true; break; fi
            sleep 2
        done
        if [[ "$downloaded" == true ]] &&
            "$tools/apksigner" verify --print-certs "$work/CloudBot.apk" > "$work/signature.txt" &&
            grep -Fxq "Signer #1 certificate SHA-256 digest: $CLOUDBOT_SIGNER_SHA256" "$work/signature.txt" &&
            python3 scripts/delta.py create "$work/CloudBot.apk" CloudBot.apk "$delta" &&
            python3 scripts/delta.py apply "$work/CloudBot.apk" "$delta" "$work/rebuilt.apk" &&
            cmp -s CloudBot.apk "$work/rebuilt.apk" &&
            "$tools/apksigner" verify "$work/rebuilt.apk"; then
            echo "Verified delta v0.1.$build -> $version: $(stat -c %s "$delta") bytes; APK: $(stat -c %s CloudBot.apk) bytes"
            if [[ "$(stat -c %s "$delta")" -ge "$(stat -c %s CloudBot.apk)" ]]; then
                echo "::warning::Verified patch is not smaller than APK; updater will offer full APK."
            fi
        else
            rm -f "$delta"
            echo "::warning::No usable delta from v0.1.$build; full APK available."
            if [[ "$build" == "$newest_prior" ]]; then
                echo "::error::Direct delta from the most recent signed release is required."
                rm -rf "$work"
                exit 1
            fi
        fi
        rm -rf "$work"
    done
    python3 scripts/delta.py manifest "$GITHUB_RUN_NUMBER" CloudBot.apk update-assets
    shopt -s nullglob
    assets=(CloudBot.apk update-assets/CloudBot-update.json update-assets/*.delta)
    gh release create "$tag" "${assets[@]}" --repo "$GITHUB_REPOSITORY" --target "$GITHUB_SHA" \
        --title "CloudBot $version (test)" --prerelease \
        --notes "CI test APK. Build $GITHUB_RUN_NUMBER. Commit $GITHUB_SHA. SHA-256: $checksum. Permanent release signing. Certificate SHA-256: $CLOUDBOT_SIGNER_SHA256."
fi
# Confirm the published release contains the direct APK asset.
gh release view "$tag" --repo "$GITHUB_REPOSITORY" --json isDraft,assets,url > published-release.json
jq -e '.isDraft == false and any(.assets[]; .name == "CloudBot.apk" and .size > 0) and any(.assets[]; .name == "CloudBot-update.json" and .size > 0)' published-release.json >/dev/null
jq -r '.url' published-release.json

