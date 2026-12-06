#!/usr/bin/env bash
set -euo pipefail

repo=LernardDranrel/LerNET
tag=v1.3.0
test "$GITHUB_REPOSITORY" = "$repo"
source_sha=$(jq -er .source release-1.3.0/build.json)
test "$(gh api "repos/$repo/commits/v1.2.3" --jq .sha)" = 6e4bda5062f5b27dce78a24fef268a6067775033
latest=$(gh api "repos/$repo/releases/latest" --jq .tag_name)
[[ "$latest" == v1.2.3 || "$latest" == "$tag" ]]

if ! gh api "repos/$repo/git/ref/tags/$tag" >/dev/null 2>&1; then
    gh api --method POST "repos/$repo/git/refs" -f "ref=refs/tags/$tag" -f "sha=$source_sha" >/dev/null
fi
test "$(gh api "repos/$repo/commits/$tag" --jq .sha)" = "$source_sha"

notes="$PWD/release-1.3.0/notes.md"
cd packages
manifest=SHA256SUMS-1.3.0.txt
names=(LerNET-1.3.0-android.apk LerNET-1.3.0-install.exe LerNET-1.3.0-windows-portable.zip "$manifest")
sha256sum --strict -c "$manifest"

if ! gh release view "$tag" --repo "$repo" >/dev/null 2>&1; then
    gh release create "$tag" --repo "$repo" --verify-tag --draft --title 'LerNET 1.3.0 · Световод' --notes-file "$notes"
fi

check_assets() {
    local metadata=$1 name digest
    jq -e '(.assets | length) == 4' "$metadata" >/dev/null
    for name in "${names[@]}"; do
        digest="sha256:$(sha256sum "$name" | cut -d ' ' -f1)"
        jq -e --arg name "$name" --arg digest "$digest" \
            '.assets[] | select(.name==$name and .state=="uploaded" and .digest==$digest)' "$metadata" >/dev/null
    done
}

release=$(gh release view "$tag" --repo "$repo" --json databaseId,isDraft)
id=$(jq -er .databaseId <<< "$release")
receipt="$RUNNER_TEMP/lernet-release.json"
if jq -e .isDraft <<< "$release" >/dev/null; then
    gh release upload "$tag" --repo "$repo" "${names[@]}" --clobber
    gh api "repos/$repo/releases/$id" > "$receipt"
    check_assets "$receipt"
    gh release edit "$tag" --repo "$repo" --draft=false --latest
fi

downloads="$RUNNER_TEMP/lernet-public"
mkdir -p "$downloads"
for attempt in $(seq 1 10); do
    curl -fsSL --retry 3 "https://api.github.com/repos/$repo/releases/latest?run=$GITHUB_RUN_ID-$attempt" > "$receipt"
    if jq -e --arg tag "$tag" '.tag_name==$tag and .draft==false and .prerelease==false' "$receipt" >/dev/null; then break; fi
    sleep 4
done
jq -e --arg tag "$tag" '.tag_name==$tag and .draft==false and .prerelease==false' "$receipt" >/dev/null
check_assets "$receipt"
for name in "${names[@]}"; do
    curl -fsSL --retry 3 "https://github.com/$repo/releases/download/$tag/$name?revision=$source_sha" -o "$downloads/$name"
    cmp "$name" "$downloads/$name"
done
cd "$downloads"
sha256sum --strict -c "$manifest"
echo "LerNET $tag is public. All downloaded files match the tested packages." | tee -a "$GITHUB_STEP_SUMMARY"
