#!/bin/zsh
set -eu
cd "${0:A:h}/../.."
export JAVA_HOME="$PWD/.tools/jdk/Contents/Home"
export ANDROID_HOME="$PWD/.tools/sdk"
export ANDROID_USER_HOME="$PWD/.tools/android"
export PATH="$JAVA_HOME/bin:$PATH"
umask 077
work="$(mktemp -d "$PWD/.tools/key.XXXXXXXX")"
trap 'rm -f "$work/ReceiveKey.class" "$work/receiver.jar"; rmdir "$work"' EXIT
javac --release 8 -d "$work" tools/tv-key/ReceiveKey.java
"$ANDROID_HOME/build-tools/35.0.0/d8" --min-api 31 --lib "$ANDROID_HOME/platforms/android-35/android.jar" --output "$work/receiver.jar" "$work/ReceiveKey.class"
java -Djava.awt.headless=true tools/tv-key/SendKey.java "$work/receiver.jar" "${1:-save}"
