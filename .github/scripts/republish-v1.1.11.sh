#!/usr/bin/env bash
set -euo pipefail
repo=LernardDranrel/LerNET
tag=v1.1.11
release=460697678
endpoint="repos/$repo/releases/$release"
base=6d8b3c3680090606fef00d67285d108883ec60c1
oldtag=d44aa3b41bd25214d5e2f3ea7c68cfba5cc01f4d
source=$(<release-commit.txt)
[[ "$GITHUB_REPOSITORY" == "$repo" && "$source" =~ ^[a-f0-9]{40}$ ]]
dir="$PWD/uploads/$tag"
manifest=SHA256SUMS-1.1.11.txt
apk=LerNET-1.1.11-android.apk
names=(LerNET-1.1.11-install.exe LerNET-1.1.11-windows-portable.zip "$manifest")
declare -A previous=(
  [LerNET-1.1.11-install.exe]=c3e34842b457a24017b7c2ec72d307c849c776b638581af9bcf42d4807060d16
  [LerNET-1.1.11-windows-portable.zip]=38ced4597acdad192eb6311b3098183869daaca65c910830c20405ab94eca7fa
  [$manifest]=0745d2e90ec9b1ccbe5270150c7e655ccfc0e75fa3f5883bf70c054aa5920937
  [$apk]=62800c6c955e8a6cf0b4fa31d749bda62ae5cf4baa50da837e1ccb117a655fb5)
tmp=$(mktemp -d)
canonical_digest() { sha256sum "$dir/$1" | cut -d' ' -f1; }
asset_list() { gh api "$endpoint/assets?per_page=100&check=$RANDOM" > "$tmp/assets"; }
asset_id() { jq -er --arg n "$1" --arg d "sha256:$2" '.[] | select(.name==$n and .state=="uploaded" and .digest==$d) | .id' "$tmp/assets"; }
rename_asset() { gh api -X PATCH "repos/$repo/releases/assets/$1" -f "name=$2" --silent; }
refs() { git ls-remote origin "refs/tags/$tag" "refs/tags/$tag^{}" refs/heads/codex/stabilization; }
has_ref() { grep -Fqx "$1"$'\t'"$2" <<< "$3"; }
before="$tmp/before.json"
gh api "$endpoint?check=$RANDOM" > "$before"
jq -e --arg tag "$tag" '.tag_name==$tag and (.draft or .prerelease or .immutable | not)' "$before" >/dev/null
(cd "$dir" && sha256sum --strict -c "$manifest")
[[ $(canonical_digest "$apk") == "${previous[$apk]}" ]]
diff -u <(printf '%s\n' "$apk" "${names[0]}" "${names[1]}" | sort) <(awk '{print $2}' "$dir/$manifest" | sort)
git fetch --no-tags origin refs/heads/codex/fix-1.1.11
[[ "$(git rev-parse FETCH_HEAD)" == "$source" ]]
asset_list
asset_id "$apk" "${previous[$apk]}" >/dev/null
current=$(refs)
if has_ref "$source" "refs/tags/$tag^{}" "$current" && has_ref "$source" refs/heads/codex/stabilization "$current"; then
    for name in "${names[@]}"; do asset_id "$name" "$(canonical_digest "$name")" >/dev/null; done
    [[ $(jq length "$tmp/assets") -eq 4 && $(jq -r '.body' "$before") == "$(<"$dir/RELEASE_NOTES.md")" ]]
    exit 0
fi
has_ref "$base" refs/heads/codex/stabilization "$current"
has_ref "$oldtag" "refs/tags/$tag" "$current"
declare -A oldid newid
for name in "${names[@]}"; do oldid[$name]=$(asset_id "$name" "${previous[$name]}"); done
prefix="repair-${source:0:10}-"
backup="previous-${source:0:10}-"
mkdir "$tmp/download"
for name in "${names[@]}"; do
    staged="$prefix$name"
    digest=$(canonical_digest "$name")
    if ! jq -e --arg n "$staged" 'any(.[]; .name==$n)' "$tmp/assets" >/dev/null; then
        ln "$dir/$name" "$tmp/$staged" 2>/dev/null || cp "$dir/$name" "$tmp/$staged"
        gh release upload "$tag" "$tmp/$staged" --repo "$repo"
        asset_list
    fi
    newid[$name]=$(asset_id "$staged" "$digest")
    gh api -H 'Accept: application/octet-stream' "repos/$repo/releases/assets/${newid[$name]}" > "$tmp/download/$name"
    cmp "$dir/$name" "$tmp/download/$name"
done
git config user.name github-actions
git config user.email '41898282+github-actions[bot]@users.noreply.github.com'
git fetch --no-tags origin "refs/tags/$tag:refs/tags/$tag"
git tag -fa "$tag" "$source" -m 'LerNET 1.1.11 — Windows connection recovery'
newtag=$(git rev-parse "refs/tags/$tag")
rotated=(); activated=(); moved=false; edited=false
rollback() {
    result=$?
    trap - ERR
    set +e
    if $moved; then git push --atomic "--force-with-lease=refs/tags/$tag:$newtag" "--force-with-lease=refs/heads/codex/stabilization:$source" origin "$oldtag:refs/tags/$tag" "$base:refs/heads/codex/stabilization"; fi
    if $edited; then jq -r .body "$before" > "$tmp/previous.md"; gh release edit "$tag" --repo "$repo" --target "$base" --notes-file "$tmp/previous.md"; fi
    for name in "${activated[@]}"; do rename_asset "${newid[$name]}" "$prefix$name"; done
    for name in "${rotated[@]}"; do rename_asset "${oldid[$name]}" "$name"; done
    exit "$result"
}
trap rollback ERR
for name in "${names[@]}"; do
    rename_asset "${oldid[$name]}" "$backup$name"; rotated+=("$name")
    rename_asset "${newid[$name]}" "$name"; activated+=("$name")
done
git push --atomic "--force-with-lease=refs/tags/$tag:$oldtag" "--force-with-lease=refs/heads/codex/stabilization:$base" origin "refs/tags/$tag:refs/tags/$tag" "$source:refs/heads/codex/stabilization"
moved=true
gh release edit "$tag" --repo "$repo" --target "$source" --notes-file "$dir/RELEASE_NOTES.md"
edited=true
current=$(refs)
has_ref "$source" "refs/tags/$tag^{}" "$current"
asset_list
for name in "${names[@]}"; do asset_id "$name" "$(canonical_digest "$name")" >/dev/null; done
asset_id "$apk" "${previous[$apk]}" >/dev/null
gh api "$endpoint?check=$RANDOM" > "$tmp/after.json"
[[ "$(jq -r .body "$tmp/after.json")" == "$(<"$dir/RELEASE_NOTES.md")" ]]
trap - ERR
for name in "${names[@]}"; do
    [[ "$(asset_id "$backup$name" "${previous[$name]}")" == "${oldid[$name]}" ]]
    gh api -X DELETE "repos/$repo/releases/assets/${oldid[$name]}"
done
asset_list
[[ $(jq length "$tmp/assets") -eq 4 ]]
[[ $(gh api "repos/$repo/releases/latest?check=$RANDOM" --jq .id) == "$release" ]]
printf 'Verified %s at %s\n' "$tag" "$source"
