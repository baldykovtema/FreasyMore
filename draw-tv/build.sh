#!/bin/zsh
# Собирает FreasyDraw.apk (Рисовалка для Google TV):  zsh FreasyMore/draw-tv/build.sh
set -e
cd "$(dirname "$0")"
export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
./gradlew -q assembleRelease
cp app/build/outputs/apk/release/app-release.apk ../FreasyDraw.apk
echo "Готово: $(cd .. && pwd)/FreasyDraw.apk"
