#!/usr/bin/env bash
set -euo pipefail
[[ "$GITHUB_ACTIONS" == true && "$KOGG_HOST" == github-hosted && "$RUNNER_OS" == Linux ]]
work="$RUNNER_TEMP"
python3 -B -m unittest discover -s platform/arm64 -v
bash platform/avd/build-product-app.sh "$work/KoggHome.apk"
bash platform/image/overlays.sh
python3 -m pip install --disable-pip-version-check --only-binary=:all: Pillow==11.3.0
python3 platform/image_art/boot_animation.py "$work/bootanimation.zip" --preview arm64-results/boot-design.png
python3 -B -u platform/arm64/product.py "$work" "$GITHUB_SHA" | tee arm64-results/image.txt
python3 -B platform/arm64/delta.py pack "$work/base.img" "$work/system.img" arm64-delta
hash=$(sha256sum "$work/system.img" | cut -d' ' -f1)
python3 -B platform/arm64/verify_download.py "$work/system.img" --size "$(stat -c %s "$work/system.img")" --sha256 "$hash" | tee arm64-results/check.json
python3 -B platform/arm64/delta.py apply "$work/base.img.gz" arm64-delta "$work/rebuilt.img.gz"
python3 -B platform/arm64/verify_download.py "$work/rebuilt.img.gz" --size "$(stat -c %s "$work/system.img")" --sha256 "$hash" | tee arm64-results/reconstruction.json
gzip -dc "$work/rebuilt.img.gz" | cmp - "$work/system.img"
echo 'Reconstructed ARM64 partition byte-for-byte matched the signed system.' | tee -a arm64-results/image.txt
tail -3 arm64-results/image.txt >> "$GITHUB_STEP_SUMMARY"
