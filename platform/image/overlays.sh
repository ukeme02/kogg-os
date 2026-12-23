#!/usr/bin/env bash
# Build two immutable product RROs without requesting any privileged permissions.
set -euo pipefail
tools="$ANDROID_HOME/build-tools/35.0.1"
res=platform/product/overlay/frameworks/base
temp=$(mktemp -d "$RUNNER_TEMP/overlay.XXXXXX")
trap 'rm -rf -- "$temp"' EXIT
export KOGG_TEMP_PASS
KOGG_TEMP_PASS=$(openssl rand -hex 24)
keytool -genkeypair -noprompt -keystore "$temp/dev.p12" -storetype PKCS12 \
  -alias overlay -keyalg RSA -keysize 2048 -validity 30 -dname 'CN=KOGG virtual RRO' \
  -storepass:env KOGG_TEMP_PASS -keypass:env KOGG_TEMP_PASS
build_rro() {
  local name=$1 package=$2 target=$3 path=$4
  local dir="$temp/$name"
  mkdir -p "$dir/res/values"
  cp "$res/$path/res/values/kogg.xml" "$dir/res/values/kogg.xml"
  if [[ "$target" == com.android.systemui ]]; then
    cp platform/image/tiles.xml "$dir/res/values/"
  fi
  cat > "$dir/AndroidManifest.xml" <<EOF
<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="$package"
    android:versionCode="1" android:versionName="0.1">
    <uses-sdk android:minSdkVersion="35" android:targetSdkVersion="35"/>
    <overlay android:targetPackage="$target" android:isStatic="true" android:priority="980"/>
    <application android:hasCode="false"/>
</manifest>
EOF
  "$tools/aapt2" compile --dir "$dir/res" -o "$dir/compiled.zip"
  "$tools/aapt2" link -I "$ANDROID_HOME/platforms/android-35/android.jar" \
    --no-resource-deduping --no-resource-removal --manifest "$dir/AndroidManifest.xml" \
    -o "$dir/resources.apk" "$dir/compiled.zip"
  "$tools/zipalign" -f 4 "$dir/resources.apk" "$dir/aligned.apk"
  "$tools/apksigner" sign --ks "$temp/dev.p12" --ks-pass env:KOGG_TEMP_PASS \
    --v4-signing-enabled false --out "$RUNNER_TEMP/$name.apk" "$dir/aligned.apk"
  "$tools/apksigner" verify "$RUNNER_TEMP/$name.apk"
}
build_rro KoggFramework dev.kogg.framework android core/res
build_rro KoggSystemUI dev.kogg.systemui com.android.systemui packages/SystemUI
