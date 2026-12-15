#!/usr/bin/env bash
# Build the KoggHome product inputs as a user-installed test APK. No platform keys.
set -euo pipefail
set +x
umask 077
if [[ $# != 1 || "$1" != *.apk || -e "$1" || -L "$1" ]]; then
  echo 'Usage: bash platform/avd/build-product-app.sh "$RUNNER_TEMP/KOGG-OS.apk" (new file)' >&2
  exit 2
fi
runner=$(realpath -e -- "${RUNNER_TEMP:?Missing runner temporary directory}")
parent=$(realpath -e -- "$(dirname -- "$1")")
if [[ "$runner" == / || "$parent/" != "$runner/"* ]]; then
  echo "The APK must stay under RUNNER_TEMP." >&2
  exit 2
fi
out="$parent/$(basename -- "$1")"
sdk="${ANDROID_HOME:?Missing Android SDK}/platforms/android-35/android.jar"
tools="$ANDROID_HOME/build-tools/35.0.1"
if [[ -n "${JAVA_HOME_17_X64:-}" ]]; then
  export JAVA_HOME="$JAVA_HOME_17_X64"
  export PATH="$JAVA_HOME/bin:$PATH"
fi
[[ -f app/AndroidManifest.xml && -f "$sdk" && -x "$tools/aapt2" ]] || {
  echo "Run from the repository root with Android SDK 35 and build-tools 35.0.1." >&2
  exit 2
}
work=$(mktemp -d "$runner/kogg-product.XXXXXXXX")
trap 'rm -rf -- "$work"' EXIT
mkdir "$work/generated" "$work/classes" "$work/dex"

# KoggHome/Android.bp adds SettingsManifest.xml as a library manifest. Keep the
# main manifest first so the alias follows its target and the app SDKs prevail.
cat > "$work/pom.xml" <<'POM'
<project xmlns="http://maven.apache.org/POM/4.0.0">
  <modelVersion>4.0.0</modelVersion>
  <groupId>dev.kogg</groupId><artifactId>lab-tools</artifactId><version>1</version>
  <repositories>
    <repository><id>central</id><url>https://repo.maven.apache.org/maven2/</url></repository>
    <repository><id>google</id><url>https://dl.google.com/dl/android/maven2/</url></repository>
  </repositories>
  <dependencies>
    <dependency>
      <groupId>com.android.tools.build</groupId><artifactId>manifest-merger</artifactId>
      <version>31.13.0</version>
    </dependency>
  </dependencies>
</project>
POM
mvn -B -q -ntp -f "$work/pom.xml" org.apache.maven.plugins:maven-dependency-plugin:3.8.1:build-classpath \
  "-Dmdep.outputFile=$work/classpath"
export KOGG_MERGED_MANIFEST="$work/AndroidManifest.xml"
java -cp "$(cat "$work/classpath")" com.android.manifmerger.Merger \
  --lenientUsesSdkInManifestHandling true --remove-tools-declarations \
  --main app/AndroidManifest.xml --libs platform/settings/SettingsManifest.xml \
  --out "$KOGG_MERGED_MANIFEST"
python3 -B -m unittest discover -s platform/tests

"$tools/aapt2" compile --dir app/res -o "$work/resources.zip"
"$tools/aapt2" link -I "$sdk" --manifest "$KOGG_MERGED_MANIFEST" \
  --java "$work/generated" -A app/assets -o "$work/unsigned.apk" "$work/resources.zip"
mapfile -d '' -t sources < <(find app/src "$work/generated" -type f -name '*.java' -print0)
javac --release 8 -encoding UTF-8 -classpath "$sdk" -d "$work/classes" "${sources[@]}"
jar cf "$work/classes.jar" -C "$work/classes" .
"$tools/d8" --release --min-api 26 --lib "$sdk" --output "$work/dex" "$work/classes.jar"
(cd "$work/dex" && jar uf "$work/unsigned.apk" classes*.dex)
"$tools/zipalign" 4 "$work/unsigned.apk" "$work/aligned.apk"

# A new debug identity per job prevents this APK from replacing a release.
KOGG_LAB_PASS=$(python3 -c 'import secrets; print(secrets.token_hex(24))')
export KOGG_LAB_PASS
keytool -genkeypair -noprompt -keystore "$work/debug.p12" -storetype PKCS12 \
  -alias androiddebugkey -keyalg RSA -keysize 2048 -validity 2 \
  -dname 'CN=KOGG emulator test' -storepass:env KOGG_LAB_PASS -keypass:env KOGG_LAB_PASS
"$tools/apksigner" sign --ks "$work/debug.p12" --ks-key-alias androiddebugkey \
  --ks-pass env:KOGG_LAB_PASS --key-pass env:KOGG_LAB_PASS --v4-signing-enabled false \
  --out "$work/signed.apk" "$work/aligned.apk"
unset KOGG_LAB_PASS
"$tools/apksigner" verify --verbose "$work/signed.apk"
"$tools/zipalign" -c 4 "$work/signed.apk"
ln -T -- "$work/signed.apk" "$out"
echo "Verified KOGG product app for this emulator job."
