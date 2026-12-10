#!/usr/bin/env bash
set -euo pipefail
repo=LernardDranrel/LerNET
tag=v1.5.0
test "$GITHUB_REPOSITORY" = "$repo"
source=$(jq -er .source release-1.5.0/build.json)
manifest=SHA256SUMS-1.5.0.txt
names=(LerNET-1.5.0-install.exe LerNET-1.5.0-windows-portable.zip LerNET-1.5.0-android.apk "$manifest")
assets=()
for file in "${names[@]}"; do assets+=("packages/$file"); done
( cd packages; sha256sum --strict -c "$manifest" )
if ! gh release view "$tag" --repo "$repo" >/dev/null 2>&1; then
    gh release create "$tag" "${assets[@]}" --repo "$repo" --target "$source" --latest --title 'LerNET 1.5.0' --notes-file release-1.5.0/notes.md
fi
test "$(gh api "repos/$repo/git/ref/tags/$tag" --jq .object.sha)" = "$source"
test "$(gh api "repos/$repo/releases/latest" --jq .tag_name)" = "$tag"
fresh="$RUNNER_TEMP/lernet-150-public"
mkdir -p "$fresh"
gh release download "$tag" --repo "$repo" --dir "$fresh"
for file in "${names[@]}"; do cmp "packages/$file" "$fresh/$file"; done
( cd "$fresh"; sha256sum --strict -c "$manifest" )
printf 'Stable release verified on GitHub\n' >> "$GITHUB_STEP_SUMMARY"
