#!/bin/zsh
# Собирает FreasyCroc.apk (Крокодил для Google TV):  zsh FreasyMore/croc-tv/build.sh
set -e
cd "$(dirname "$0")"
export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
./gradlew -q assembleRelease
cp app/build/outputs/apk/release/app-release.apk ../FreasyCroc.apk
echo "Готово: $(cd .. && pwd)/FreasyCroc.apk"
