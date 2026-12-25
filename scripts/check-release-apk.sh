#!/usr/bin/env bash
# Checks the minified release APK for problems unit tests can't see. Run after assembleRelease.
set -uo pipefail
cd "$(dirname "$0")/.."
APK=$(ls app/build/outputs/apk/release/*.apk | head -1)
ANALYZER=$(ls "$ANDROID_HOME"/cmdline-tools/*/bin/apkanalyzer | head -1)
MAPPING=app/build/outputs/mapping/release/mapping.txt
DEX=$("$ANALYZER" dex packages --defined-only "$APK")
status=0
# Navigation looks these up by reflection while the app starts: each needs its instance and serializer.
for route in HomeRoute LibraryRoute SettingsRoute SearchRoute LikedRoute; do
  short=$(sed -n "s/^app\.materialbox\.music\.ui\.$route -> \(.*\):$/\1/p" "$MAPPING")
  if [ -n "$short" ] && grep -qE "[[:space:]]${short//./\\.} .*INSTANCE" <<< "$DEX" && grep -qE "[[:space:]]${short//./\\.} .*serializer\(\)" <<< "$DEX"; then echo "route kept: $route"
  else echo "::error::R8 removed parts of $route; the app would crash at launch"; status=1; fi
done
# Pages that take details have their serializer in a companion instead.
for route in AlbumRoute ArtistRoute AddonAlbumRoute PlaylistRoute; do
  if grep -qE "app\.materialbox\.music\.ui\.$route\\\$Companion .*serializer\(\)" <<< "$DEX"; then echo "route kept: $route"
  else echo "::error::R8 removed parts of $route; the app would crash at launch"; status=1; fi
done
# Android creates these by the name in the manifest.
for cls in MusicApp MainActivity player.PlaybackService player.OfflineService update.InstallResult; do
  if grep -qE "^C .*app\.materialbox\.music\.${cls//./\\.}$" <<< "$DEX"; then echo "class kept: $cls"
  else echo "::error::R8 removed or renamed $cls"; status=1; fi
done
exit $status
