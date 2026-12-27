#!/bin/zsh
# Builds the signed release APK and publishes it as a GitHub release, so phones can install and
# update it with Obtainium (see the README).
#
#   android/release.sh                        # notes: the commit subjects since the last release
#   android/release.sh "What changed"         # your own notes
#   android/release.sh music "What changed"   # Stow Music instead of Stow
#
# Bump versionCode and versionName in the app's build.gradle.kts and push that commit first. The
# release is tagged v<versionName> on the pushed commit. Stow Music is released in its own repository,
# kimdobinn/stow-music (Obtainium takes one app a repository), and the commit here gets the tag
# music-v<versionName>.
set -euo pipefail

script_dir=${0:A:h}
repo_root=${script_dir:h}
cd "$script_dir"

module=app; app=Stow; prefix=v; repo=kimdobinn/stow; target=(--target "$(git rev-parse HEAD)")
if [[ ${1:-} == music ]]; then
  module=music; app="Stow Music"; prefix=music-v; repo=kimdobinn/stow-music; target=(); shift
fi

[[ -f keystore/keystore.properties ]] || { echo "No signing key in android/keystore/." >&2; exit 1; }

version=$(sed -nE 's/^ *versionName = "(.*)"/\1/p' $module/build.gradle.kts)
[[ -n $version ]] || { echo "Couldn't read versionName from $module/build.gradle.kts." >&2; exit 1; }
tag="$prefix$version"

if [[ -n $(git status --porcelain) ]]; then
  echo "Commit your changes first." >&2; exit 1
fi
git fetch --quiet origin
if [[ $(git rev-parse HEAD) != $(git rev-parse '@{upstream}') ]]; then
  echo "Push (or pull) first: this commit isn't the one on GitHub." >&2; exit 1
fi
if git rev-parse --quiet --verify "refs/tags/$tag" >/dev/null || gh release view "v$version" --repo $repo >/dev/null 2>&1; then
  echo "$tag is already released. Bump versionName (and versionCode) in $module/build.gradle.kts." >&2; exit 1
fi

./gradlew -q ":${module}:assembleRelease"
apk="$repo_root/${app// /-}-$version.apk"
cp "$module/build/outputs/apk/release/$module-release.apk" "$apk"

if (( $# > 0 )); then
  notes=$1
else
  previous=$(git describe --tags --abbrev=0 --match "$prefix*" 2>/dev/null || true)
  notes=$(git log --format='- %s' ${previous:+$previous..}HEAD -- "$module" core | head -20)
fi

gh release create "v$version" "$apk" --repo $repo "${target[@]}" --title "$app $version" --notes "$notes"
if [[ $module == music ]]; then git tag "$tag"; git push --quiet origin "$tag"; fi
git fetch --quiet --tags origin
echo "Released $tag with $(basename "$apk")."
