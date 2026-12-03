#!/usr/bin/env bash
# Takes the help's screenshots on one emulator, in each of the app's three
# languages, then draws the help pictures from them (help/README.md).
#
#   ANDROID_SERIAL=emulator-5750 scripts/help-shots.sh <shots-dir> [spec ...]
#
# The pictures always show the latest code, never a published release: the
# script fetches origin, refuses a checkout that does not contain the fetched
# origin/main or has uncommitted changes outside help/, then builds and installs the
# debug app and its test APK from this checkout. The commit is written to
# <shots-dir>/<lang folder>/build.txt with the origin/main it contains, and
# help-annotate.py copies it into each spec it draws ("takenFrom"), so every
# picture says what it shows. A commit not yet on main (a part's own test
# class) is fine: it is main plus that commit.
#
# <shots-dir> is a scratch folder outside the repository: it gets one folder
# of screenshots per language (help-en, help-hi, help-hl), each with
# <name>.png and <name>.nodes.json. Each spec (help/shots/<image>.json, all of
# them when none are named) then becomes help/img/<lang>/<image>.webp.
#
# Pictures come from UxTour#tour and #stateless unless UX_TESTS names other test methods;
# UX_ONLY limits which states are pictured (scripts/ux-screens.sh). They use
# the test fixtures only: personal media (UX_MEDIA) is refused.
# HELP_SKIP_SHOTS=1 draws again from screenshots already in <shots-dir>.
set -euo pipefail

: "${ANDROID_SERIAL:?set ANDROID_SERIAL to your own emulator}"
case "$ANDROID_SERIAL" in
  emulator-*) ;;
  *) echo "Refusing: $ANDROID_SERIAL is not an emulator (ux-screens.sh clears ClearMovie's data)"; exit 2 ;;
esac
if [ -n "${UX_MEDIA:-}" ]; then
  echo "Refusing: UX_MEDIA is set. Help pictures use the test fixtures only, never personal media."
  exit 2
fi
shots="${1:?usage: scripts/help-shots.sh <shots-dir> [spec ...]}"
shift
root="$(cd "$(dirname "$0")/.." && pwd)"
case "$(python3 -c 'import os, sys; print(os.path.realpath(sys.argv[1]))' "$shots")/" in
  "$root"/*) echo "Refusing: put <shots-dir> outside the repository ($root)"; exit 2 ;;
esac
mkdir -p "$shots"

if [ "${HELP_SKIP_SHOTS:-}" != 1 ]; then
  cd "$root"
  git fetch -q origin
  if ! git merge-base --is-ancestor origin/main HEAD; then
    echo "Refusing: this checkout does not contain the latest origin/main. Rebase onto it first."
    exit 2
  fi
  if [ -n "$(git status --porcelain -- . ':!help')" ]; then
    echo "Refusing: there are uncommitted or new files outside help/, so the pictures would not match a commit."
    exit 2
  fi
  commit="$(git rev-parse HEAD)"
  main="$(git rev-parse origin/main)"
  ./gradlew -q installDebug installDebugAndroidTest
  # A phone held upright, light theme, the app's own colours, normal font size.
  # No real export (no config is named "none"): the saving and done sheets are UxTour's stand-ins.
  UX_TESTS="${UX_TESTS:-UxTour#tour UxTour#stateless}" UX_EXPORT_CONFIGS=none \
    "$root/scripts/ux-screens.sh" "$shots" \
    help-en=411,portrait,light,brand,en,1.0 \
    help-hi=411,portrait,light,brand,hi,1.0 \
    help-hl=411,portrait,light,brand,hi-Latn,1.0
  for folder in help-en help-hi help-hl; do
    printf 'commit %s\norigin/main %s\ntaken %s\n' "$commit" "$main" "$(date -u +%Y-%m-%dT%H:%MZ)" \
      >"$shots/$folder/build.txt"
  done
fi
if [ "${HELP_SKIP_SHOTS:-}" = 1 ]; then
  # Drawing again from earlier screenshots: only while main's app is still what they show.
  cd "$root"
  git fetch -q origin
  for folder in help-en help-hi help-hl; do
    taken_main="$(sed -n 's/^origin\/main //p' "$shots/$folder/build.txt" 2>/dev/null)"
    if [ -z "$taken_main" ] || ! git diff --quiet "$taken_main" origin/main -- app; then
      echo "Refusing: origin/main changed the app since the screenshots in $shots/$folder were taken. Take them again."
      exit 2
    fi
  done
fi
python3 "$root/scripts/help-annotate.py" --shots "$shots" "$@"
