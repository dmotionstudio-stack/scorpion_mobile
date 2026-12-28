#!/usr/bin/env bash
# Copies the APK of one release to the website's Cloudflare R2 bucket: android/<version>/ first, then android/latest.json last, so the website
# (scorpionai.tech/android) never points at a file that is not there yet.
#
#   copy-to-r2.sh <version> <folder with Scorpion-Android-<version>.apk and SHA256SUMS-android>
#
# When the folder also has Scorpion-Android-small-<version>.apk (the app without the built-in model; releases up to 0.1.14 have none), it goes along.
#
# Needs R2_ACCOUNT_ID, R2_ACCESS_KEY_ID, R2_SECRET_ACCESS_KEY and R2_BUCKET in the environment (the workflows set them from the repository secrets).
# Spaces and line breaks around a secret (they come with a copy and paste) are taken away first: one of them in the account ID made the address invalid.
# When an upload fails, the tool's own message is shown as an error on the run page (it never holds a secret).
set -u
v="$1"
dir="$2"
f="Scorpion-Android-$v.apk"
s="Scorpion-Android-small-$v.apk"

trim() { printf "%s" "$1" | tr -d "[:space:]"; }
export AWS_ACCESS_KEY_ID="$(trim "${R2_ACCESS_KEY_ID:-}")"
export AWS_SECRET_ACCESS_KEY="$(trim "${R2_SECRET_ACCESS_KEY:-}")"
R2_BUCKET="$(trim "${R2_BUCKET:-}")"
R2_ENDPOINT="https://$(trim "${R2_ACCOUNT_ID:-}").r2.cloudflarestorage.com"
export AWS_DEFAULT_REGION=auto
export AWS_EC2_METADATA_DISABLED=true
# Newer versions of the tool add checksums that R2 does not take: only when a service needs them.
export AWS_REQUEST_CHECKSUM_CALCULATION=when_required
export AWS_RESPONSE_CHECKSUM_VALIDATION=when_required

echo "::notice title=R2 copy::aws $(aws --version 2>&1 | head -1), copying $f ($(stat -c %s "$dir/$f") bytes) to bucket $R2_BUCKET"

r2() {
  local from="$1" to="$2"
  shift 2
  if ! aws s3 cp "$from" "$to" --endpoint-url "$R2_ENDPOINT" --no-progress "$@" 2> /tmp/r2-error.txt; then
    echo "::error title=R2 upload failed::$(tr '\n' ' ' < /tmp/r2-error.txt | head -c 700)"
    exit 1
  fi
}

bytes=$(stat -c %s "$dir/$f")
sha=$(sha256sum "$dir/$f" | cut -d' ' -f1)
r2 "$dir/$f" "s3://$R2_BUCKET/android/$v/$f"
r2 "$dir/SHA256SUMS-android" "s3://$R2_BUCKET/android/$v/SHA256SUMS-android"
small=""
if [ -f "$dir/$s" ]; then
  r2 "$dir/$s" "s3://$R2_BUCKET/android/$v/$s"
  small=",\"small\":{\"file\":\"$s\",\"bytes\":$(stat -c %s "$dir/$s"),\"sha256\":\"$(sha256sum "$dir/$s" | cut -d' ' -f1)\"}"
fi
printf '{"version":"%s","file":"%s","bytes":%s,"sha256":"%s"%s,"date":"%s"}\n' "$v" "$f" "$bytes" "$sha" "$small" "$(date -u +%Y-%m-%dT%H:%M:%SZ)" > /tmp/latest.json
r2 /tmp/latest.json "s3://$R2_BUCKET/android/latest.json" --content-type application/json
echo "::notice title=R2 copy::Copied $f to R2: scorpionai.tech/android now offers $v."
