#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ROOT_DIR="$(cd "${SCRIPT_DIR}/.." && pwd)"
DIST_DIR="${ROOT_DIR}/dist"
VERSION="${MFLOW_VERSION:-0.1.2}"

if [[ -z "${MFLOW_KEYSTORE_PATH:-}" && -f "${HOME}/.android/mflow-release.env" ]]; then
  set -a
  # shellcheck disable=SC1091
  source "${HOME}/.android/mflow-release.env"
  set +a
fi

"${ROOT_DIR}/scripts/build-rust-jni.sh"

(
  cd "${ROOT_DIR}/rust"
  cargo clippy --all-targets -- -D warnings
  cargo test
)

GRADLE_FLAGS=(
  --no-daemon
  --max-workers=1
  --console=plain
  "-Dorg.gradle.jvmargs=-Xmx1920m -XX:MaxMetaspaceSize=768m -Dfile.encoding=UTF-8"
)

(
  cd "${ROOT_DIR}"
  ./gradlew "${GRADLE_FLAGS[@]}" testDebugUnitTest assembleDebug
  ./gradlew "${GRADLE_FLAGS[@]}" assembleRelease
)

mkdir -p "${DIST_DIR}"
cp "${ROOT_DIR}/app/build/outputs/apk/debug/app-debug.apk" \
  "${DIST_DIR}/MFlow-v${VERSION}-debug.apk"

RELEASE_UNSIGNED="${ROOT_DIR}/app/build/outputs/apk/release/app-release-unsigned.apk"
RELEASE_SIGNED="${ROOT_DIR}/app/build/outputs/apk/release/app-release.apk"
TARGET_RELEASE="${DIST_DIR}/MFlow-v${VERSION}-release.apk"
APKSIGNER="${ANDROID_HOME:-/home/mukti/.android-sdk}/build-tools/35.0.0/apksigner"

if [[ -f "${RELEASE_SIGNED}" ]]; then
  cp "${RELEASE_SIGNED}" "${TARGET_RELEASE}"
elif [[ -f "${RELEASE_UNSIGNED}" ]]; then
  # Only fall back to debug keystore if no persistent release keystore is configured.
  if [[ -x "${APKSIGNER}" && -f "${HOME}/.android/debug.keystore" ]]; then
    "${APKSIGNER}" sign \
      --ks "${HOME}/.android/debug.keystore" \
      --ks-pass pass:android \
      --key-pass pass:android \
      --out "${TARGET_RELEASE}" \
      "${RELEASE_UNSIGNED}"
  else
    cp "${RELEASE_UNSIGNED}" "${TARGET_RELEASE}"
  fi
fi

if [[ -x "${APKSIGNER}" ]]; then
  "${APKSIGNER}" verify --print-certs "${TARGET_RELEASE}"
  "${APKSIGNER}" verify --print-certs "${DIST_DIR}/MFlow-v${VERSION}-debug.apk"
fi

(
  cd "${DIST_DIR}"
  sha256sum "MFlow-v${VERSION}-debug.apk" "MFlow-v${VERSION}-release.apk" > SHA256SUMS
  cat SHA256SUMS
)
