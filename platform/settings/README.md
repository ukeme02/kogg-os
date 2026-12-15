# Mini screen in Android Settings

The virtual product adds two shortcuts after device setup.

* **Settings → Display → Mini screen** opens Mini screen controls.
* **Settings → Notifications → Privacy → Mini screen alerts** jumps to message previews, voice replies and pop-up controls. This shortcut leaves notification access unchanged.

The regular APK and the product also support the app settings link from Android's notification listener page where available. All three routes open the existing `dev.rearclock.play20c/.MainActivity`. Verify that Back returns to the page you used.

The [product module](../KoggHome/Android.bp) includes [SettingsManifest.xml](SettingsManifest.xml) through Soong’s [additional manifests](https://android.googlesource.com/platform/build/soong/+/refs/tags/android-16.0.0_r4/java/aar.go#509). The [Android manifest merger](https://developer.android.com/build/manage-manifests#merge_policies) combines declarations for the existing activity and adds the product-only alias. No additional permissions, privileged installation or platform signing are required.

## Android 16 discovery

1. [SettingsLib](https://android.googlesource.com/platform/frameworks/base/+/refs/tags/android-16.0.0_r4/packages/SettingsLib/Tile/src/com/android/settingslib/drawer/TileUtils.java#269) queries system apps for `com.android.settings.action.EXTRA_SETTINGS` after provisioning. Sideloading an APK on a stock phone does not qualify it as a system app.
2. [DashboardFragmentRegistry](https://android.googlesource.com/platform/packages/apps/Settings/+/refs/tags/android-16.0.0_r4/src/com/android/settings/dashboard/DashboardFragmentRegistry.java#88) maps the [display category](https://android.googlesource.com/platform/frameworks/base/+/refs/tags/android-16.0.0_r4/packages/SettingsLib/src/com/android/settingslib/drawer/CategoryKey.java#36) to Display settings. [DashboardFragment](https://android.googlesource.com/platform/packages/apps/Settings/+/refs/tags/android-16.0.0_r4/src/com/android/settings/dashboard/DashboardFragment.java#608) places the preference in [category_other](https://android.googlesource.com/platform/packages/apps/Settings/+/refs/tags/android-16.0.0_r4/res/xml/display_settings.xml#140) when that group exists.
3. [DashboardFeatureProviderImpl](https://android.googlesource.com/platform/packages/apps/Settings/+/refs/tags/android-16.0.0_r4/src/com/android/settings/dashboard/DashboardFeatureProviderImpl.java#215) launches the activity with the action in the preference metadata.
4. [SettingsLib caches dashboard entries by component](https://android.googlesource.com/platform/frameworks/base/+/refs/tags/android-16.0.0_r4/packages/SettingsLib/Tile/src/com/android/settingslib/drawer/TileUtils.java#400). An [activity alias](https://developer.android.com/guide/topics/manifest/activity-alias-element) gives Notifications a separate entry without another launcher icon. The [Notifications category](https://android.googlesource.com/platform/packages/apps/Settings/+/refs/tags/android-16.0.0_r4/src/com/android/settings/dashboard/DashboardFragmentRegistry.java#109) uses the [Privacy group](https://android.googlesource.com/platform/packages/apps/Settings/+/refs/tags/android-16.0.0_r4/res/xml/configure_notification_settings.xml#85). Its action is `dev.rearclock.play20c.NOTIFICATION_SETTINGS`.
5. [MoreSettingsPreferenceController](https://android.googlesource.com/platform/packages/apps/Settings/+/refs/tags/android-16.0.0_r4/src/com/android/settings/applications/specialaccess/notificationaccess/MoreSettingsPreferenceController.java#41) queries the listener's package for [ACTION_SETTINGS_HOME](https://developer.android.com/reference/android/service/notification/NotificationListenerService#ACTION_SETTINGS_HOME). The regular manifest exposes that action only on MainActivity.

## Check the manifest

Run `python3 platform/tests/test_settings.py` from the repository root. To check the compiled product’s merged XML, set `KOGG_MERGED_MANIFEST` to the path of KoggHome’s **text** `manifest_merger/AndroidManifest.xml` intermediate before running the test. The tests check discovery metadata, launcher preservation and permissions. Confirm the entry and navigation separately on a provisioned virtual device.
