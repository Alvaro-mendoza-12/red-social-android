#!/usr/bin/env bash
set -euo pipefail

manifest="$(dirname "$0")/robolectric-sdks.sha512"
cache="${1:-$HOME/.m2/repository}/org/robolectric/android-all-instrumented"
central='https://repo.maven.apache.org/maven2/org/robolectric/android-all-instrumented'
temporary=''
trap 'if [[ -n "$temporary" ]]; then rm -f -- "$temporary"; fi' EXIT

matches_checksum() {
  printf '%s  %s\n' "$1" "$2" | sha512sum --check --status
}

while read -r digest version; do
  [[ "$digest" =~ ^[0-9a-f]{128}$ && "$version" =~ ^[0-9][[:alnum:]_.-]+$ ]]
  name="android-all-instrumented-$version.jar"
  directory="$cache/$version"
  jar="$directory/$name"
  if [[ -f "$jar" ]] && matches_checksum "$digest" "$jar"; then
    continue
  fi

  mkdir -p "$directory"
  temporary="$(mktemp "$directory/.download.XXXXXXXX")"
  curl --fail --location --silent --show-error --connect-timeout 10 --max-time 240 \
    --retry 4 --retry-max-time 240 --output "$temporary" "$central/$version/$name"
  if ! matches_checksum "$digest" "$temporary"; then
    echo "Robolectric SDK checksum mismatch for $version" >&2
    exit 1
  fi
  mv -f -- "$temporary" "$jar"
  temporary=''
done < "$manifest"
