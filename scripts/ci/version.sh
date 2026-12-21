#!/usr/bin/env bash
set -euo pipefail

fail() { echo "$*" >&2; exit 1; }

# The checked-in version and code are the baseline for a major.minor series.
# Each additional patch advances the Android code by one, including on retries.
number='(0|[1-9][0-9]*)'
semver="$number\.$number\.$number"
read_baseline() {
    local properties version code
    properties=$(tr -d '\r')
    version=$(sed -n 's/^afferfreeVersion=//p' <<< "$properties")
    code=$(sed -n 's/^afferfreeVersionCode=//p' <<< "$properties")
    [[ $version =~ ^$semver$ && $code =~ ^[1-9][0-9]*$ ]] || fail "Invalid Gradle version or code"
    echo "$version $code"
}

version_tag() {
    git tag --list 'v*' --sort=-version:refname "$@" |
        sed -nE "/^v$semver$/p" | sed -n '1p'
}

baseline=$(read_baseline < gradle.properties)
read -r version code <<< "$baseline"
channel=build
case "$GITHUB_EVENT_NAME:$GITHUB_REF" in
    push:refs/heads/main) channel=release ;;
    push:refs/tags/*)
        [[ $GITHUB_REF == "refs/tags/v$version" ]] || fail "Expected tag v$version"
        channel=release
        if [[ $version == 0.* ]]; then channel=prerelease; fi
        ;;
    workflow_dispatch:*)
        if [[ $REQUEST != build ]]; then
            [[ $GITHUB_REF == refs/heads/main ]] || fail "Publish from main"
            [[ $REQUEST == prerelease || $REQUEST == release ]] || fail "Invalid release channel"
            channel=$REQUEST
        fi
        ;;
esac

if [[ $GITHUB_REF == refs/heads/main && $channel != build ]]; then
    series=${version%.*}
    base=${version##*.}
    patch=$base
    existing=$(version_tag --points-at HEAD)
    latest=$(version_tag)
    if [[ -n $existing ]]; then
        # A retry may already have created its tag, even if publishing failed.
        [[ $existing == "v$series."* ]] || fail "Unexpected tag $existing on this commit"
        patch=${existing##*.}
        (( patch >= base )) || fail "Tag $existing predates the project version"
    elif [[ -n $latest ]]; then
        git merge-base --is-ancestor "refs/tags/$latest" HEAD ||
            fail "Refusing to publish a commit that does not include $latest"
        if [[ $latest == "v$series."* ]]; then
            patch=$((${latest##*.} + 1))
            if (( base > patch )); then patch=$base; fi
        else
            highest=$(printf '%s\n' "$latest" "v$version" | sort -V | tail -1)
            [[ $highest == "v$version" ]] || fail "Project version is behind $latest"
        fi
    fi
    code=$((code + patch - base))
    if [[ -n $latest && -z $existing ]]; then
        previous=$(git show "refs/tags/$latest:gradle.properties" | read_baseline)
        read -r previous_version previous_code <<< "$previous"
        previous_code=$((previous_code + ${latest##*.} - ${previous_version##*.}))
        (( code > previous_code )) || fail "Increase afferfreeVersionCode above $previous_code for $latest"
    fi
    version="$series.$patch"
    sed -i -e "s/^afferfreeVersion=.*/afferfreeVersion=$version/" \
        -e "s/^afferfreeVersionCode=.*/afferfreeVersionCode=$code/" gradle.properties
fi

echo "Building v$version (Android code $code, channel $channel)"
printf 'tag=v%s\nchannel=%s\n' "$version" "$channel" >> "$GITHUB_OUTPUT"
