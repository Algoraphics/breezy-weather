#!/usr/bin/env bash
set -euo pipefail
mkdir -p /tmp/rainshine-old
gh release download v6.2.3 -R breezy-weather/breezy-weather --pattern breezy-weather-v6.2.3_standard.apk --dir /tmp/rainshine-old
gh release download rainshine-preview-37728b88f5-52581386598 --pattern Rainshine-preview.apk --dir /tmp/rainshine-old
echo '186c76c6946b66f974cdb3858981d93ac9755e993934429894d1f0ca4760a3ee  /tmp/rainshine-old/breezy-weather-v6.2.3_standard.apk' | sha256sum -c
echo 'ec724f4bddb5ce4d109b546008f343f1721d296e42745596e6fb394d3fcec630  /tmp/rainshine-old/Rainshine-preview.apk' | sha256sum -c
"${ANDROID_HOME}/build-tools/37.0.0/apksigner" verify --verbose /tmp/rainshine-old/Rainshine-preview.apk || echo "Original APK signature check failed"
adb install /tmp/rainshine-old/breezy-weather-v6.2.3_standard.apk
result="$(adb install /tmp/rainshine-old/Rainshine-preview.apk 2>&1 || true)"
printf '%s\n' "$result"
summary="$(printf '%s' "$result" | tr '\n' ' ' | cut -c1-130)"
gh api "repos/$GITHUB_REPOSITORY/statuses/$GITHUB_SHA" -f state=success -f context=rainshine/old-install -f "description=$summary" -f "target_url=https://github.com/$GITHUB_REPOSITORY/actions/runs/$GITHUB_RUN_ID"

result="$(adb install dist/Rainshine-universal-preview.apk 2>&1)" || {
  printf '%s\n' "$result"
  summary="$(printf '%s' "$result" | tr '\n' ' ' | cut -c1-130)"
  gh api "repos/$GITHUB_REPOSITORY/statuses/$GITHUB_SHA" -f state=failure -f context=rainshine/new-install -f "description=$summary"
  exit 1
}
printf '%s\n' "$result"
adb shell pm path org.breezyweather
adb shell pm path com.ethanrabb.weather
adb shell am start -W -n com.ethanrabb.weather/org.breezyweather.ui.main.MainActivity
sleep 8
adb shell pidof com.ethanrabb.weather
gh api "repos/$GITHUB_REPOSITORY/statuses/$GITHUB_SHA" -f state=success -f context=rainshine/new-install -f description="Installed and launched on API 35 alongside stock Breezy" -f "target_url=https://github.com/$GITHUB_REPOSITORY/actions/runs/$GITHUB_RUN_ID"
