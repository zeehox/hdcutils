#!/usr/bin/env bash
# Builds the release APK and publishes it to docs/ (GitHub Pages) together with latest.json,
# which the app polls for in-app updates.
# Usage: tools/release.sh "更新内容"
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$ROOT"
NOTE="${1:-}"

[[ -f keystore.properties ]] || { echo "keystore.properties missing, release APK would be unsigned" >&2; exit 1; }

./gradlew -q assembleRelease

GRADLE=app/build.gradle.kts
CODE=$(sed -nE 's/^\s*versionCode = ([0-9]+).*/\1/p' "$GRADLE")
NAME=$(sed -nE 's/^\s*versionName = "([^"]+)".*/\1/p' "$GRADLE")
FILE="harmony-hdc-helper-$NAME.apk"

rm -f docs/harmony-hdc-helper-*.apk
cp app/build/outputs/apk/release/app-release.apk "docs/$FILE"
SHA=$(sha256sum "docs/$FILE" | cut -d' ' -f1)
SIZE=$(stat -c %s "docs/$FILE")
MB=$(awk "BEGIN { printf \"%.1f\", $SIZE / 1048576 }")

python3 - "$CODE" "$NAME" "$FILE" "$SHA" "$SIZE" "$NOTE" > docs/latest.json <<'EOF'
import json, sys
code, name, file, sha, size, note = sys.argv[1:]
print(json.dumps({"versionCode": int(code), "versionName": name, "url": file,
                  "sha256": sha, "size": int(size), "note": note}, ensure_ascii=False, indent=2))
EOF

sed -i -E \
    -e "s/harmony-hdc-helper-[0-9.]+\.apk/$FILE/g" \
    -e "s/[0-9a-f]{64}/$SHA/g" \
    -e "s/鸿蒙HDC助手 v[0-9.]+/鸿蒙HDC助手 v$NAME/g" \
    -e "s/约 [0-9.]+ MB/约 $MB MB/g" \
    docs/index.html

echo "v$NAME ($CODE) -> docs/$FILE  $SHA  $MB MB"
