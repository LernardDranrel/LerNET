#!/usr/bin/env bash
set -euo pipefail
repo=LernardDranrel/LerNET
tag=v1.6.0
test "$GITHUB_REPOSITORY" = "$repo"
source=$(jq -er .source release-1.6.0/build.json)
manifest=SHA256SUMS-1.6.0.txt
names=(LerNET-1.6.0-install.exe LerNET-1.6.0-windows-portable.zip LerNET-1.6.0-android.apk "$manifest")
assets=()
for file in "${names[@]}"; do assets+=("packages/$file"); done
( cd packages; sha256sum --strict -c "$manifest" )
test "$(gh api "repos/$repo/git/ref/heads/main" --jq .object.sha)" = "$source"
test "$(wc -l < "packages/$manifest")" = 3
test "$(sha256sum packages/LerNET-1.6.0-android.apk | cut -d' ' -f1)" = "$(jq -er .apk_sha256 release-1.6.0/build.json)"
if ! gh release view "$tag" --repo "$repo" >/dev/null 2>&1; then
    test "$(gh api "repos/$repo/releases/latest" --jq .tag_name)" = "v1.5.1"
    gh release create "$tag" "${assets[@]}" --repo "$repo" --target "$source" --latest --title 'LerNET 1.6.0' --notes-file release-1.6.0/notes.md
fi
test "$(gh api "repos/$repo/git/ref/tags/$tag" --jq .object.sha)" = "$source"
test "$(gh api "repos/$repo/releases/latest" --jq .tag_name)" = "$tag"
fresh="$RUNNER_TEMP/lernet-160-public"
mkdir -p "$fresh"
gh release download "$tag" --repo "$repo" --dir "$fresh"
for file in "${names[@]}"; do cmp "packages/$file" "$fresh/$file"; done
( cd "$fresh"; sha256sum --strict -c "$manifest" )
gh api "repos/$repo/releases/latest" > "$fresh/feed.json"
jq -e --arg sha "$source" '.target_commitish==$sha and .tag_name=="v1.6.0" and (.draft|not) and (.prerelease|not) and (.assets | length)==4' "$fresh/feed.json" >/dev/null
for file in "${names[@]}"; do
  digest=$(sha256sum "$fresh/$file" | cut -d ' ' -f1)
  jq -e --arg name "$file" --arg digest "sha256:$digest" '.assets | any(.name==$name and .digest==$digest)' "$fresh/feed.json" >/dev/null
done
unzip -q "$fresh/LerNET-1.6.0-windows-portable.zip" 'LerNET/app/*.jar' -d "$fresh/client"
java -cp "$fresh/client/LerNET/app/*" release-1.6.0/ReleaseFeedCheck.java "$fresh/feed.json" 1.6.0 1.5.1
printf 'Stable release verified on GitHub\n' >> "$GITHUB_STEP_SUMMARY"
