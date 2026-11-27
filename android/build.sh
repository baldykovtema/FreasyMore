#!/bin/zsh
# Собирает FreasyCast.apk:  zsh FreasyCast/android/build.sh
set -e
cd "$(dirname "$0")"
export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
./gradlew -q assembleRelease
mkdir -p ../dist
cp app/build/outputs/apk/release/app-release.apk ../dist/FreasyCast.apk
echo "Готово: $(cd ../dist && pwd)/FreasyCast.apk"
