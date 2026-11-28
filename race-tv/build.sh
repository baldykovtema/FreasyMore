#!/bin/zsh
# Собирает FreasyRace.apk (Гонки на диване для Google TV):  zsh FreasyMore/race-tv/build.sh
set -e
cd "$(dirname "$0")"
export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
./gradlew -q assembleRelease
cp app/build/outputs/apk/release/app-release.apk ../FreasyRace.apk
echo "Готово: $(cd .. && pwd)/FreasyRace.apk"
