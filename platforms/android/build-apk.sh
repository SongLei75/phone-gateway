#!/usr/bin/env bash
# Build Android APKs without storing private signing material in this repository.
set -euo pipefail

root="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
config_file=""
config_dir=""
config_installed=false
created_dir=false
aligned=""

cleanup() {
    if [[ -n "$aligned" ]]; then rm -f -- "$aligned"; fi
    if [[ "$config_installed" == true && -n "$config_file" ]]; then rm -f -- "$config_file"; fi
    if [[ "$created_dir" == true && -n "$config_dir" ]]; then rmdir -- "$config_dir" 2>/dev/null || :; fi
}
trap cleanup EXIT

gradle_args=(--no-daemon --max-workers=2 --console=plain)
if [[ -n "${ANDROID_APP_ID_SUFFIX:-}" ]]; then
    gradle_args+=("-PphoneGatewayApplicationIdSuffix=${ANDROID_APP_ID_SUFFIX}")
fi

# An explicit Firebase configuration overrides the optional app-level default
# for this build only. Gradle supports build-type-specific google-services.json.
if [[ -n "${FIREBASE_CONFIG:-}" ]]; then
    [[ -f "$FIREBASE_CONFIG" && -r "$FIREBASE_CONFIG" ]] || {
        echo "FIREBASE_CONFIG must point to a readable google-services.json" >&2
        exit 1
    }
    build_type=debug
    [[ -n "${ANDROID_SIGNERS_FILE:-}" ]] && build_type=release
    config_dir="$root/app/src/$build_type"
    config_file="$config_dir/google-services.json"
    [[ ! -e "$config_file" && ! -L "$config_file" ]] || {
        echo "Refusing to overwrite existing $config_file" >&2
        exit 1
    }
    created_dir=false
    if [[ ! -d "$config_dir" ]]; then
        mkdir -p "$config_dir"
        created_dir=true
    fi
    config_installed=true
    install -m 600 -- "$FIREBASE_CONFIG" "$config_file"
fi

if [[ -z "${ANDROID_SIGNERS_FILE:-}" ]]; then
    (cd "$root" && ./gradlew "${gradle_args[@]}" :app:assembleDebug)
    exit 0
fi

[[ -r "$ANDROID_SIGNERS_FILE" ]] || { echo "Cannot read ANDROID_SIGNERS_FILE" >&2; exit 1; }
[[ -d "${ANDROID_HOME:-}/build-tools" ]] || { echo "ANDROID_HOME/build-tools is required" >&2; exit 1; }

build_tools="$(find "$ANDROID_HOME/build-tools" -mindepth 1 -maxdepth 1 -type d | sort -V | tail -1)"
apksigner="$build_tools/apksigner"
zipalign="$build_tools/zipalign"
[[ -x "$apksigner" && -x "$zipalign" ]] || { echo "Android signing tools not found" >&2; exit 1; }

(cd "$root" && ./gradlew "${gradle_args[@]}" :app:assembleRelease)
unsigned="$root/app/build/outputs/apk/release/app-release-unsigned.apk"
signed="$root/app/build/outputs/apk/release/app-release-signed.apk"
[[ -f "$unsigned" ]] || { echo "Unsigned release APK not found" >&2; exit 1; }

signer_args=()
count=0
while IFS='|' read -r keystore alias passfile extra || [[ -n "$keystore" ]]; do
    [[ -z "$keystore" || "$keystore" == \#* ]] && continue
    [[ -f "$keystore" && -r "$passfile" && -n "$alias" && ( -z "$extra" || -r "$extra" ) ]] || {
        echo "Invalid signing configuration at line $((count + 1))" >&2
        exit 1
    }
    if (( count > 0 )); then signer_args+=(--next-signer); fi
    signer_args+=(--ks "$keystore" --ks-key-alias "$alias" --ks-pass "file:$passfile")
    if [[ -n "$extra" ]]; then signer_args+=(--key-pass "file:$extra"); fi
    ((count += 1))
done < "$ANDROID_SIGNERS_FILE"
(( count >= 1 )) || { echo "Signing configuration contains no signers" >&2; exit 1; }

aligned="$(mktemp "$root/app/build/outputs/apk/release/.aligned.XXXXXXXX.apk")"
"$zipalign" -f 4 "$unsigned" "$aligned"
signing_options=(--v1-signing-enabled false --v2-signing-enabled true --v4-signing-enabled false)
if (( count > 1 )); then
    # APK Signature Scheme v3 does not support multiple simultaneous signers.
    signing_options+=(--v3-signing-enabled false)
fi
"$apksigner" sign "${signing_options[@]}" --out "$signed" "${signer_args[@]}" "$aligned"
"$apksigner" verify --min-sdk-version 28 "$signed"

actual_count="$("$apksigner" verify --verbose --print-certs "$signed" | sed -n 's/^Number of signers: //p')"
[[ "$actual_count" -eq "$count" ]] || {
    echo "Signing verification failed: expected $count signers, found $actual_count" >&2
    exit 1
}
echo "Signed Android APK ($count signers): $signed"
