#!/usr/bin/env bash
set -euo pipefail

repo=LernardDranrel/LerNET
tag=v1.3.0
test "$GITHUB_REPOSITORY" = "$repo"
spec="$PWD/release-1.3.0/build.json"
notes="$PWD/release-1.3.0/notes.md"
source_sha=$(jq -er .source "$spec")
old_sha=$(jq -er .previous_source "$spec")
release_id=$(jq -er .release_id "$spec")
stage="replacement-${source_sha:0:12}-"
backup="previous-${source_sha:0:12}-"
release_api="repos/$repo/releases/$release_id"
tag_ref="refs/tags/$tag"
remote="https://github.com/$repo.git"
metadata="$RUNNER_TEMP/lernet-release.json"
downloads="$RUNNER_TEMP/lernet-public"
staged="$RUNNER_TEMP/lernet-stage"
manifest=SHA256SUMS-1.3.0.txt
names=(LerNET-1.3.0-android.apk LerNET-1.3.0-install.exe LerNET-1.3.0-windows-portable.zip "$manifest")
declare -A old_ids new_ids digests
moving=false
committed=false

gh auth setup-git --hostname github.com
cd packages
sha256sum --strict -c "$manifest"
mkdir -p "$downloads" "$staged"

ref() { gh api "repos/$repo/git/ref/tags/$tag" --jq .object.sha; }
asset_api() { echo "repos/$repo/releases/assets/$1"; }
asset_name() { gh api "$(asset_api "$1")" --jq .name; }
rename_asset() {
    gh api --method PATCH "$(asset_api "$1")" -f "name=$2" --jq .name | grep -Fxq "$2"
}
asset_id() {
    jq -er --arg name "$1" --arg digest "$2" \
        '.assets[] | select(.name==$name and .state=="uploaded" and .digest==$digest) | .id' "$metadata"
}
refresh() { gh api "$release_api" > "$metadata"; }
check_packages() {
    local name
    jq -e --arg tag "$tag" --argjson id "$release_id" \
        '.id==$id and .tag_name==$tag and .draft==false and .prerelease==false' "$metadata" >/dev/null || return 1
    for name in "${names[@]}"; do asset_id "$name" "${digests[$name]}" >/dev/null || return 1; done
}

rollback_if_interrupted() {
    local result=$1 name
    trap - EXIT
    if "$moving" && ! "$committed"; then
        set +e
        echo 'Replacement interrupted; restoring the preceding release files and tag.' >&2
        for name in "${names[@]}"; do
            if [[ "$(asset_name "${new_ids[$name]}")" == "$name" ]]; then
                rename_asset "${new_ids[$name]}" "$stage$name"
            fi
            if [[ "$(asset_name "${old_ids[$name]}")" == "$backup$name" ]]; then
                rename_asset "${old_ids[$name]}" "$name"
            fi
        done
        if [[ "$(ref)" == "$source_sha" ]]; then
            git push "--force-with-lease=$tag_ref:$source_sha" "$remote" "$old_sha:$tag_ref"
        fi
    fi
    exit "$result"
}
trap 'rollback_if_interrupted "$?"' EXIT
trap 'exit 130' INT
trap 'exit 143' TERM

refresh
jq -e --arg tag "$tag" '.tag_name==$tag and .draft==false and .prerelease==false and .immutable!=true' "$metadata" >/dev/null
test "$(gh api "repos/$repo/releases/latest" --jq .id)" = "$release_id"
for name in "${names[@]}"; do
    digests[$name]="sha256:$(sha256sum "$name" | cut -d ' ' -f1)"
    old_ids[$name]=$(jq -er --arg name "$name" '.previous_assets[$name].id' "$spec")
done

current_ref=$(ref)
if [[ "$current_ref" == "$old_sha" ]]; then
    for name in "${names[@]}"; do
        old_digest=$(jq -er --arg name "$name" '.previous_assets[$name].digest' "$spec")
        if ! jq -e --argjson id "${old_ids[$name]}" --arg digest "$old_digest" --arg old "$name" --arg held "$backup$name" \
            '.assets | any(.id==$id and .digest==$digest and (.name==$old or .name==$held))' "$metadata" >/dev/null; then
            echo "Original release asset has changed: $name" >&2
            exit 1
        fi
        id=$(asset_id "$stage$name" "${digests[$name]}" || true)
        if [[ -z "$id" && "$(asset_name "${old_ids[$name]}")" == "$backup$name" ]]; then
            id=$(asset_id "$name" "${digests[$name]}" || true)
        fi
        if [[ -z "$id" ]]; then
            cp "$name" "$staged/$stage$name"
            gh release upload "$tag" --repo "$repo" "$staged/$stage$name"
            refresh
            id=$(asset_id "$stage$name" "${digests[$name]}")
        fi
        new_ids[$name]=$id
    done

    test "$(ref)" = "$old_sha"
    moving=true
    for name in "${names[@]}"; do
        if [[ "$(asset_name "${old_ids[$name]}")" == "$name" ]]; then
            rename_asset "${old_ids[$name]}" "$backup$name"
        fi
        if [[ "$(asset_name "${new_ids[$name]}")" == "$stage$name" ]]; then
            rename_asset "${new_ids[$name]}" "$name"
        fi
    done
    refresh
    check_packages
    git push "--force-with-lease=$tag_ref:$old_sha" "$remote" "$source_sha:$tag_ref"
elif [[ "$current_ref" != "$source_sha" ]]; then
    echo "Unexpected public tag: $current_ref" >&2
    exit 1
fi

test "$(ref)" = "$source_sha"
ready=false
for attempt in $(seq 1 16); do
    if curl -fsSL --retry 2 --max-time 25 "https://api.github.com/repos/$repo/releases/latest?run=$GITHUB_RUN_ID-$attempt" -o "$metadata" &&
       check_packages &&
       [[ "$(curl -fsSL --retry 2 --max-time 25 "https://api.github.com/repos/$repo/commits/$tag?run=$GITHUB_RUN_ID-$attempt" | jq -er .sha)" == "$source_sha" ]]; then
        ready=true
        break
    fi
    sleep 5
done
"$ready"
for name in "${names[@]}"; do
    curl -fsSL --retry 3 --max-time 180 "https://github.com/$repo/releases/download/$tag/$name?revision=$source_sha" -o "$downloads/$name"
    cmp "$name" "$downloads/$name"
done
(cd "$downloads"; sha256sum --strict -c "$manifest")

committed=true
gh release edit "$tag" --repo "$repo" --notes-file "$notes"
refresh
for name in "${names[@]}"; do
    if jq -e --argjson id "${old_ids[$name]}" --arg backup "$backup$name" '.assets | any(.id==$id and .name==$backup)' "$metadata" >/dev/null; then
        gh api --method DELETE "$(asset_api "${old_ids[$name]}")" >/dev/null
    fi
done
refresh
check_packages
jq -e '(.assets | length) == 4' "$metadata" >/dev/null
echo "LerNET $tag now points to $source_sha. The three public downloads and their manifest match the tested packages." | tee -a "$GITHUB_STEP_SUMMARY"
