# Mini screen in Android Settings

The virtual product adds **Settings → Display → Mini screen**. After Android setup, open Display and look for the entry in the display controls group. It should launch `dev.rearclock.play20c/.MainActivity`. Back should return to Display.

The [product module](../KoggHome/Android.bp) includes [SettingsManifest.xml](SettingsManifest.xml) through Soong’s [additional manifests](https://android.googlesource.com/platform/build/soong/+/refs/tags/android-16.0.0_r4/java/aar.go#509). The [Android manifest merger](https://developer.android.com/build/manage-manifests#merge_policies) combines the two declarations of the same activity and retains both intent filters. The regular APK keeps its original manifest. No additional permissions, privileged installation or platform signing are required.

## Android 16 discovery

1. [SettingsLib](https://android.googlesource.com/platform/frameworks/base/+/refs/tags/android-16.0.0_r4/packages/SettingsLib/Tile/src/com/android/settingslib/drawer/TileUtils.java#269) queries system apps for `com.android.settings.action.EXTRA_SETTINGS` after provisioning. Sideloading an APK on a stock phone does not qualify it as a system app.
2. [DashboardFragmentRegistry](https://android.googlesource.com/platform/packages/apps/Settings/+/refs/tags/android-16.0.0_r4/src/com/android/settings/dashboard/DashboardFragmentRegistry.java#88) maps the [display category](https://android.googlesource.com/platform/frameworks/base/+/refs/tags/android-16.0.0_r4/packages/SettingsLib/src/com/android/settingslib/drawer/CategoryKey.java#36) to Display settings. [DashboardFragment](https://android.googlesource.com/platform/packages/apps/Settings/+/refs/tags/android-16.0.0_r4/src/com/android/settings/dashboard/DashboardFragment.java#608) places the preference in [category_other](https://android.googlesource.com/platform/packages/apps/Settings/+/refs/tags/android-16.0.0_r4/res/xml/display_settings.xml#140) when that group exists.
3. [DashboardFeatureProviderImpl](https://android.googlesource.com/platform/packages/apps/Settings/+/refs/tags/android-16.0.0_r4/src/com/android/settings/dashboard/DashboardFeatureProviderImpl.java#215) launches the activity with the action in the preference metadata.

## Check the manifest

Run `python3 platform/tests/test_settings.py` from the repository root. To check the compiled product’s merged XML, set `KOGG_MERGED_MANIFEST` to the path of KoggHome’s **text** `manifest_merger/AndroidManifest.xml` intermediate before running the test. The tests check discovery metadata, launcher preservation and permissions. Confirm the entry and navigation separately on a provisioned virtual device.
