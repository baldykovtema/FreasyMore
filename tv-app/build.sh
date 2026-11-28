#!/bin/zsh
# Собирает FreasyMoreTV.apk (меню всех игр FreasyMore для Google TV):  zsh FreasyMore/tv-app/build.sh
set -e
cd "$(dirname "$0")"
export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
./gradlew -q assembleRelease
cp app/build/outputs/apk/release/app-release.apk ../FreasyMoreTV.apk
echo "Готово: $(cd .. && pwd)/FreasyMoreTV.apk"
