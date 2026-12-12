#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ROOT_DIR="$(cd "${SCRIPT_DIR}/.." && pwd)"
RUST_DIR="${ROOT_DIR}/rust"
JNILIBS_DIR="${ROOT_DIR}/app/src/main/jniLibs"

NDK_HOME="${ANDROID_NDK_HOME:-${ANDROID_NDK_ROOT:-/home/mukti/.android-sdk/ndk/26.1.10909125}}"
LLVM_BIN="${NDK_HOME}/toolchains/llvm/prebuilt/linux-x86_64/bin"
STRIP_BIN="${LLVM_BIN}/llvm-strip"
READELF_BIN="${LLVM_BIN}/llvm-readelf"

if [[ ! -x "${STRIP_BIN}" ]]; then
  STRIP_BIN="$(command -v llvm-strip || command -v strip)"
fi
if [[ ! -x "${READELF_BIN}" ]]; then
  READELF_BIN="$(command -v llvm-readelf || command -v readelf || true)"
fi

REMAP_FLAGS="--remap-path-prefix=${ROOT_DIR}=/src --remap-path-prefix=${HOME}/.cargo=/cargo --remap-path-prefix=${HOME}/.rustup=/rustup --remap-path-prefix=${HOME}=/home/builder"
HOST_REMAP_FLAGS="--remap-path-prefix=${ROOT_DIR}=/src --remap-path-prefix=${HOME}/.cargo=/cargo --remap-path-prefix=${HOME}/.rustup=/rustup --remap-path-prefix=${HOME}=/builder"

echo "==> Building host release libmflow_core.so for JVM unit tests..."
(
  cd "${RUST_DIR}"
  RUSTFLAGS="${HOST_REMAP_FLAGS}" cargo build --release --package mflow-core
)
"${STRIP_BIN}" --strip-unneeded "${RUST_DIR}/target/release/libmflow_core.so"

if strings "${RUST_DIR}/target/release/libmflow_core.so" | grep -q "/home/mukti"; then
  echo "ERROR: leaked host home path in target/release/libmflow_core.so"
  exit 1
fi

build_android_target() {
  local rust_target="$1"
  local abi_dir="$2"
  local clang_bin="$3"

  if [[ ! -x "${clang_bin}" ]]; then
    echo "ERROR: NDK compiler not found at ${clang_bin}"
    exit 1
  fi

  echo "==> Building ${abi_dir} (${rust_target}) with 16 KB ELF page alignment..."
  local upper_target
  upper_target="$(echo "${rust_target}" | tr '[:lower:]-' '[:upper:]_')"

  (
    cd "${RUST_DIR}"
    export CC_aarch64_linux_android="${LLVM_BIN}/aarch64-linux-android26-clang"
    export AR_aarch64_linux_android="${LLVM_BIN}/llvm-ar"
    export CC_x86_64_linux_android="${LLVM_BIN}/x86_64-linux-android26-clang"
    export AR_x86_64_linux_android="${LLVM_BIN}/llvm-ar"
    export "CARGO_TARGET_${upper_target}_LINKER=${clang_bin}"
    export "CARGO_TARGET_${upper_target}_AR=${LLVM_BIN}/llvm-ar"
    export RUSTFLAGS="${HOST_REMAP_FLAGS} -C link-arg=-Wl,-z,max-page-size=16384 -C link-arg=-Wl,-z,common-page-size=16384"

    cargo build --release --package mflow-core --target "${rust_target}"
  )

  local out_dir="${JNILIBS_DIR}/${abi_dir}"
  mkdir -p "${out_dir}"
  cp "${RUST_DIR}/target/${rust_target}/release/libmflow_core.so" "${out_dir}/libmflow_core.so"
  "${STRIP_BIN}" --strip-unneeded "${out_dir}/libmflow_core.so"

  if strings "${out_dir}/libmflow_core.so" | grep -q "/home/"; then
    echo "ERROR: leaked /home/ path found in ${out_dir}/libmflow_core.so"
    exit 1
  fi

  if [[ -n "${READELF_BIN:-}" && -x "${READELF_BIN}" ]]; then
    local align_ok
    align_ok="$("${READELF_BIN}" -W -l "${out_dir}/libmflow_core.so" | awk '/LOAD/ {print $NF}' | grep -c '0x4000' || true)"
    if [[ "${align_ok}" -eq 0 ]]; then
      echo "ERROR: ${out_dir}/libmflow_core.so LOAD segments are not 16 KB aligned (0x4000)"
      "${READELF_BIN}" -W -l "${out_dir}/libmflow_core.so" | grep -E 'LOAD|Align'
      exit 1
    fi
  fi

  ls -lh "${out_dir}/libmflow_core.so"
}

build_android_target "aarch64-linux-android" "arm64-v8a" "${LLVM_BIN}/aarch64-linux-android26-clang"
build_android_target "x86_64-linux-android" "x86_64" "${LLVM_BIN}/x86_64-linux-android26-clang"

echo "==> Rust JNI libraries built and verified."
