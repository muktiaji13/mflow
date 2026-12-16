#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ROOT_DIR="$(cd "${SCRIPT_DIR}/.." && pwd)"
DIST_DIR="${ROOT_DIR}/dist"
VERSION="${MFLOW_VERSION:-0.1.1}"

"${ROOT_DIR}/scripts/build-rust-jni.sh"

(
  cd "${ROOT_DIR}/rust"
  cargo clippy --all-targets -- -D warnings
  cargo test
)

(
  cd "${ROOT_DIR}"
  ./gradlew testDebugUnitTest assembleDebug assembleRelease --console=plain
)

mkdir -p "${DIST_DIR}"
cp "${ROOT_DIR}/app/build/outputs/apk/debug/app-debug.apk" \
  "${DIST_DIR}/MFlow-v${VERSION}-debug.apk"

RELEASE_UNSIGNED="${ROOT_DIR}/app/build/outputs/apk/release/app-release-unsigned.apk"
RELEASE_SIGNED="${ROOT_DIR}/app/build/outputs/apk/release/app-release.apk"
TARGET_RELEASE="${DIST_DIR}/MFlow-v${VERSION}-release.apk"

if [[ -f "${RELEASE_SIGNED}" ]]; then
  cp "${RELEASE_SIGNED}" "${TARGET_RELEASE}"
elif [[ -f "${RELEASE_UNSIGNED}" ]]; then
  # Sign distributable release APK using MFLOW_KEYSTORE_PATH if given, else Android debug keystore
  # when apksigner is available so sideloading works cleanly without committing private keys.
  APKSIGNER="${ANDROID_HOME:-/home/mukti/.android-sdk}/build-tools/35.0.0/apksigner"
  if [[ -x "${APKSIGNER}" && -f "${HOME}/.android/debug.keystore" ]]; then
    "${APKSIGNER}" sign \
      --ks "${HOME}/.android/debug.keystore" \
      --ks-pass pass:android \
      --key-pass pass:android \
      --out "${TARGET_RELEASE}" \
      "${RELEASE_UNSIGNED}"
    "${APKSIGNER}" verify "${TARGET_RELEASE}"
  else
    cp "${RELEASE_UNSIGNED}" "${TARGET_RELEASE}"
  fi
fi

(
  cd "${DIST_DIR}"
  sha256sum MFlow-v${VERSION}-*.apk > SHA256SUMS
  cat SHA256SUMS
)
