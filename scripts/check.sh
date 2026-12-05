#!/usr/bin/env bash
# Every local check, in the Nix dev shell; stops at the first failure. kirizuku-api (api/) has its own.
set -euo pipefail

cd "$(dirname "${BASH_SOURCE[0]}")/.."

if [[ -z "${KIRIZUKU_CHECK_IN_DEV_SHELL:-}" ]]; then
  KIRIZUKU_CHECK_IN_DEV_SHELL=1 exec nix develop --command "${BASH_SOURCE[0]}" "$@"
fi

current="setup"

finish() {
  local -r status=$?
  if ((status == 0)); then
    printf '\nAll checks passed.\n'
  else
    printf '\nFAILED (exit %d): %s\n' "$status" "$current" >&2
  fi
}
trap finish EXIT

step() {
  current=$1
  printf '\n==> %s\n' "$current"
}

step "Formatting (ktfmt, shellharden, shfmt, nixfmt)"
git ls-files -co --exclude-standard -z '*.kt' '*.kts' ':!api/**' \
  | xargs -0 ktfmt --kotlinlang-style --enable-editorconfig --dry-run --set-exit-if-changed --quiet
git ls-files -co --exclude-standard -z '*.sh' ':!api/**' | xargs -0 shellharden --check
git ls-files -co --exclude-standard -z '*.sh' ':!api/**' | xargs -0 shfmt -d
nixfmt --check flake.nix

step "Shell (shellcheck)"
git ls-files -co --exclude-standard -z '*.sh' ':!api/**' | xargs -0 shellcheck --enable=all

step "Kotlin, Java and Android (detekt, lint, unit tests)"
gradle check

step "Release build"
gradle :manager:assembleRelease
