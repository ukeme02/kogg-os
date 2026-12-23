# KOGG virtual disk bundle

These offline tools use the Python 3.11+ standard library. The output is for a local Android 16 x86_64 emulator. Never flash it to a phone.

## Reassemble locally

Obtain the original AOSP Android SDK emulator package for `system-images;android-36;default;x86_64` revision 2. Check the original SDK archive against its trusted source and obtain the three delta files from the same trusted KOGG build. The tool checks file consistency. A digest inside the bundle cannot authenticate who created it.

From the repository root, provide the original SDK ZIP, the folder containing the delta files and a new output path. The program streams the ZIP directly and requires free space for the new archive.

```sh
python3 -B platform/bundle/assemble.py x86_64-36_r02.zip delta local-kogg-x86_64.zip
```

The new archive preserves the other SDK members, reconstructs `x86_64/system.img` and uses that build’s `x86_64/VerifiedBootParams.textproto`. Existing output files are never overwritten. Keep this reconstructed archive private.

Check all ZIP entries against the verified original and the matching build record. Follow the [emulator instructions](../image/README.md) to start the result.

```sh
python3 -B platform/bundle/verify_archive.py x86_64-36_r02.zip delta local-kogg-x86_64.zip
```

## Package a development build

Use the unmodified SDK disk, the completed same-size development disk, the matching public emulator boot parameters and an empty or new output folder.

```sh
python3 -B platform/bundle/pack.py sdk/system.img built/system.img built/VerifiedBootParams.textproto delta
python3 -B -m unittest discover -s platform/bundle -v
```

The folder contains `manifest.json`, `system.delta.gz` and `VerifiedBootParams.textproto`. The manifest pins the original disk SHA-256, rebuilt disk SHA-256, compressed delta SHA-256 and boot parameters SHA-256.

Version 2 reads both logical partition tables using the image builder’s layout reader. It records the source offset, destination offset and length of the unchanged vendor partition in the manifest. During assembly the tool buffers about 97 MiB of vendor data from the original SDK in RAM, clears the old extent and copies the data to its new location before applying any changes to the adjacent product area. Both tools reject delta records inside the destination vendor extent.

Inside the gzip stream, each changed 4096-byte block has a little-endian 32-bit block index, a 4096-byte replacement mask and 4096 bytes of target values. A changed position uses a mask byte of 255. Unchanged positions have zero in both arrays. Records appear in ascending order with no repeats. The original disk is required to recover the omitted data.
