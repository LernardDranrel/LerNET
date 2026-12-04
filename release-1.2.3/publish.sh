#!/usr/bin/env bash
set -euo pipefail
repo=LernardDranrel/LerNET
tag=v1.2.3
test "$GITHUB_REPOSITORY" = "$repo"
root=$PWD
cd packages
manifest=SHA256SUMS-1.2.3.txt
names=(LerNET-1.2.3-android.apk LerNET-1.2.3-install.exe LerNET-1.2.3-windows-portable.zip "$manifest")
expected=$(jq -er .source "$root/release-1.2.3/release.json")
previous=$(gh api "repos/$repo/commits/v1.2.2" --jq .sha)
test "$previous" = "1918130880624a1b9d2e48706f15120989401449"
latest=$(gh api "repos/$repo/releases/latest" --jq .tag_name)
[[ "$latest" == v1.2.2 || "$latest" == "$tag" ]]
if git ls-remote --exit-code origin "refs/tags/$tag"; then
    test "$(gh api "repos/$repo/commits/$tag" --jq .sha)" = "$expected"
else
    gh api --method POST "repos/$repo/git/refs" -f ref="refs/tags/$tag" -f sha="$expected"
fi
test "$(gh api "repos/$repo/commits/$tag" --jq .sha)" = "$expected"
sha256sum --strict --check "$manifest"
notes="$RUNNER_TEMP/lernet-1.2.3-notes.md"
cp "$root/release-1.2.3/notes.md" "$notes"
if [[ "$ARM_TEST_RESULT" == true ]]; then
    echo >> "$notes"
    echo "На отдельной машине ARM64 обе релизные версии открылись в Android. Тестовый профиль VLESS остался выбран после обновления." >> "$notes"
else
    echo >> "$notes"
    echo "Установку релизных ARM64 APK поверх предыдущей версии проверил системный установщик Android. Сохранение выбранного профиля проверено на копиях обоих релизных APK, в которых только нативные библиотеки заменены на x86_64 и использована временная тестовая подпись." >> "$notes"
fi
if gh release view "$tag" --repo "$repo" --json isDraft --jq .isDraft > "$RUNNER_TEMP/is-draft"; then
    draft=$(cat "$RUNNER_TEMP/is-draft")
else
    gh release create "$tag" --repo "$repo" --verify-tag --target "$expected" --draft --title "LerNET 1.2.3" --notes-file "$notes"
    draft=true
fi
check_assets() {
    local metadata="$1" name bytes
    jq -e '(.assets|length)==4' "$metadata" >/dev/null
    for name in "${names[@]}"; do
        bytes=$(sha256sum "$name" | awk '{print $1}')
        jq -e --arg name "$name" --arg sum "sha256:$bytes" '.assets[] | select(.name==$name and .state=="uploaded" and .digest==$sum)' "$metadata" >/dev/null
    done
}
if [[ "$draft" == "true" ]]; then
    gh release upload "$tag" "${names[@]}" --repo "$repo" --clobber
    release_id=$(gh release view "$tag" --repo "$repo" --json databaseId --jq .databaseId)
    gh api "repos/$repo/releases/$release_id" > "$RUNNER_TEMP/draft.json"
    check_assets "$RUNNER_TEMP/draft.json"
    gh release edit "$tag" --repo "$repo" --draft=false --latest
fi
public="$RUNNER_TEMP/lernet-public"
mkdir -p "$public"
for attempt in $(seq 1 10); do
    curl -fsSL --retry 3 "https://api.github.com/repos/$repo/releases/latest?check=$GITHUB_RUN_ID-$attempt" > "$public/latest.json"
    if jq -e --arg tag "$tag" '.tag_name==$tag and .draft==false and .prerelease==false' "$public/latest.json" >/dev/null; then break; fi
    sleep 4
done
jq -e --arg tag "$tag" '.tag_name==$tag and .draft==false and .prerelease==false' "$public/latest.json" >/dev/null
check_assets "$public/latest.json"
if [[ "$draft" == false && "$ARM_TEST_RESULT" == true ]] && ! jq -e '.body | contains("На отдельной машине ARM64")' "$public/latest.json" >/dev/null; then
    gh release edit "$tag" --repo "$repo" --notes-file "$notes"
fi
for name in "${names[@]}"; do
    curl -fsSL --retry 3 "https://github.com/$repo/releases/download/$tag/$name?revision=$expected" -o "$public/$name"
    cmp "$name" "$public/$name"
done
cd "$public"
sha256sum --strict --check "$manifest"
echo "Stable release $tag is publicly downloadable and matches all verified packages." | tee -a "$GITHUB_STEP_SUMMARY"
cat "$manifest" >> "$GITHUB_STEP_SUMMARY"
