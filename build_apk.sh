#!/usr/bin/env bash
# Compila o APK assinado e divide em partes de no máximo 30 MB.
# Requer: JDK 17, Android SDK 35, Gradle 8.11.1 e Python 3.14.
set -euo pipefail
cd "$(dirname "$0")"

GRADLE=./gradlew
if [ ! -x "$GRADLE" ]; then
    GRADLE=gradle
fi

VERSION_NAME="$(sed -n 's/.*versionName[[:space:]]*=[[:space:]]*"\([^"]*\)".*/\1/p' app/build.gradle.kts | head -n 1)"
if [ -z "$VERSION_NAME" ]; then
    echo "ERRO: não foi possível obter versionName de app/build.gradle.kts." >&2
    exit 1
fi

"$GRADLE" :app:assembleRelease
APK="app/build/outputs/apk/release/app-release.apk"
if [ ! -s "$APK" ]; then
    echo "ERRO: Gradle terminou sem gerar $APK." >&2
    exit 1
fi

mkdir -p dist
OUTPUT="AURORA_Music_v${VERSION_NAME}.apk"
rm -f "dist/${OUTPUT}" "dist/${OUTPUT}.part"* "dist/SHA256_${VERSION_NAME}.txt"
cp "$APK" "dist/${OUTPUT}"

(
    cd dist
    split -b 30M -d "$OUTPUT" "${OUTPUT}.part"
    sha256sum "$OUTPUT" > "SHA256_${VERSION_NAME}.txt"
)

ls -lh "dist/${OUTPUT}" "dist/${OUTPUT}.part"* "dist/SHA256_${VERSION_NAME}.txt"
echo "Para juntar: cat ${OUTPUT}.part* > ${OUTPUT}"
