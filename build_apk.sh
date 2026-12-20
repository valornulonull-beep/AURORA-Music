#!/usr/bin/env bash
# Compila o APK assinado e divide em partes de no máximo 30 MB.
# Requer: Android SDK (ANDROID_HOME) + Gradle (ou ./gradlew) + zip.
set -e
cd "$(dirname "$0")"
GRADLE=./gradlew; [ -x "$GRADLE" ] || GRADLE=gradle
$GRADLE :app:assembleRelease
APK=app/build/outputs/apk/release/app-release.apk
mkdir -p dist && rm -f dist/AURORA_Music_v0.6.5.*
cp "$APK" dist/AURORA_Music_v0.6.5.apk
# Divide em partes de 30 MB (30*1024*1024 bytes): AURORA_Music_v0.6.5.apk.part01, part02...
( cd dist && split -b 30M -d AURORA_Music_v0.6.5.apk AURORA_Music_v0.6.5.apk.part && sha256sum AURORA_Music_v0.6.5.apk > SHA256.txt )
ls -lh dist
echo "Para juntar:  Linux/Mac: cat AURORA_Music_v0.6.5.apk.part* > AURORA_Music_v0.6.5.apk"
echo "              Windows:   copy /b AURORA_Music_v0.6.5.apk.part00+AURORA_Music_v0.6.5.apk.part01+... AURORA_Music_v0.6.5.apk"
