#!/usr/bin/env bash
set -euo pipefail
sdk="${ANDROID_HOME:-${ANDROID_SDK_ROOT:?Android SDK missing}}"
export PATH="$sdk/platform-tools:$sdk/emulator:$sdk/cmdline-tools/latest/bin:$PATH"
# System image for a real package-manager install on Android 15.
set +o pipefail
yes | sdkmanager --install "platform-tools" "emulator" "system-images;android-35;google_apis;x86_64"
set -o pipefail
echo no | avdmanager create avd --force --name rainshine-smoke --package "system-images;android-35;google_apis;x86_64"
if [ -e /dev/kvm ]; then sudo chmod a+rw /dev/kvm; fi
nohup emulator -avd rainshine-smoke -no-window -no-audio -no-boot-anim -gpu swiftshader_indirect -no-snapshot -memory 3072 > /tmp/rainshine-emulator.log 2>&1 &
timeout 360 adb wait-for-device
timeout 300 sh -c 'until [ "$(adb shell getprop sys.boot_completed | tr -d "\r")" = "1" ]; do sleep 5; done'
adb shell input keyevent 82
