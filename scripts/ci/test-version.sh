#!/usr/bin/env bash
set -euo pipefail

script="$(cd "$(dirname "$0")" && pwd)/version.sh"
repo=$(mktemp -d)
trap 'rm -rf -- "$repo"' EXIT
cd "$repo"
git init -q -b main
git config user.name 'Release test'
git config user.email 'release@example.invalid'
git config core.autocrlf false
git config commit.gpgsign false
git config tag.gpgsign false
export GITHUB_OUTPUT="$repo/output"
main=refs/heads/main

baseline() {
    printf 'afferfreeVersion=%s\nafferfreeVersionCode=%s\n' "$1" "$2" > gradle.properties
    git add gradle.properties
    git commit -qm "Start $1"
}

run_version() {
    git show HEAD:gradle.properties > gradle.properties
    : > "$GITHUB_OUTPUT"
    GITHUB_EVENT_NAME=$1 GITHUB_REF=$2 REQUEST=$3 bash "$script"
}

check() {
    run_version "$1" "$2" "$3"
    grep -Fxq "tag=v$4" "$GITHUB_OUTPUT"
    grep -Fxq "channel=$6" "$GITHUB_OUTPUT"
    grep -Fxq "afferfreeVersion=$4" gradle.properties
    grep -Fxq "afferfreeVersionCode=$5" gradle.properties
}

reject() {
    if run_version "$@" > log 2>&1; then
        echo "Unexpected success for $*" >&2
        exit 1
    fi
}

baseline 0.3.0 4
git tag -a v0.3.0 -m 'Previous release'
check push refs/tags/v0.3.0 '' 0.3.0 4 prerelease
reject push refs/tags/v0.3.1 ''
reject workflow_dispatch refs/heads/topic release
git commit -q --allow-empty -m 'First merge'
git tag v9.9.9-rc.1
check pull_request refs/pull/1/merge '' 0.3.0 4 build
check workflow_dispatch "$main" build 0.3.0 4 build
check push "$main" '' 0.3.1 5 release
git tag v0.3.1
check push "$main" '' 0.3.1 5 release
git commit -q --allow-empty -m 'Second merge'
check push "$main" '' 0.3.2 6 release
check workflow_dispatch "$main" prerelease 0.3.2 6 prerelease
git tag v0.3.2
git commit -q --allow-empty -m 'Later merge'
git tag v0.3.10
git commit -q --allow-empty -m 'Next merge'
check push "$main" '' 0.3.11 15 release
baseline 0.4.0 14
reject push "$main" ''
baseline 0.4.0 16
check push "$main" '' 0.4.0 16 release
git tag v0.4.0
git switch -q --detach HEAD~1
reject push "$main" ''
echo 'Release version checks passed'
