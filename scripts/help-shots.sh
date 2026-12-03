#!/usr/bin/env bash
# Takes the help's screenshots on one emulator, in each of the app's three
# languages, then draws the help pictures from them (help/README.md).
#
#   ANDROID_SERIAL=emulator-5750 scripts/help-shots.sh <shots-dir> [spec ...]
#
# <shots-dir> is a scratch folder outside the repository: it gets one folder
# of screenshots per language (help-en, help-hi, help-hl), each with
# <name>.png and <name>.nodes.json. Each spec (help/shots/<image>.json, all of
# them when none are named) then becomes help/img/<lang>/<image>.webp.
#
# Install the debug app and its test APK first
# (./gradlew installDebug installDebugAndroidTest). Pictures come from
# UxTour#tour unless UX_TESTS names other test methods; UX_ONLY limits which
# states are pictured (scripts/ux-screens.sh). The pictures use the test
# fixtures only: personal media (UX_MEDIA) is refused. HELP_SKIP_SHOTS=1
# draws from screenshots already in <shots-dir>.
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
case "$(cd "$(dirname "$shots")" 2>/dev/null && pwd)/" in
  "$root"/*) echo "Refusing: put <shots-dir> outside the repository ($root)"; exit 2 ;;
esac

if [ "${HELP_SKIP_SHOTS:-}" != 1 ]; then
  # A phone held upright, light theme, the app's own colours, normal font size.
  UX_TESTS="${UX_TESTS:-UxTour#tour}" UX_EXPORT_CONFIGS="help-en help-hi help-hl" \
    "$root/scripts/ux-screens.sh" "$shots" \
    help-en=411,portrait,light,brand,en,1.0 \
    help-hi=411,portrait,light,brand,hi,1.0 \
    help-hl=411,portrait,light,brand,hi-Latn,1.0
fi
python3 "$root/scripts/help-annotate.py" --shots "$shots" "$@"
