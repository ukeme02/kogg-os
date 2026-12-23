# Android 16 generic ARM64 development target. Keep the generic board and AVB policy.
# As in AOSP's aosp_arm64_fullmte.mk, derived targets need their own gsi_release
# inheritance because the parent scopes it to TARGET_PRODUCT == aosp_arm64.
PRODUCT_ENFORCE_ARTIFACT_PATH_REQUIREMENTS := relaxed
$(call inherit-product, $(SRC_TARGET_DIR)/product/aosp_arm64.mk)
MODULE_BUILD_FROM_SOURCE ?= true
$(call inherit-product, $(SRC_TARGET_DIR)/product/gsi_release.mk)

PRODUCT_NAME := kogg_arm64
PRODUCT_MODEL := KOGG-OS ARM64 Development
PRODUCT_BRAND := KOGG

# Keep AOSP Quickstep, Settings and SystemUI. KoggHome is an ordinary product app.
PRODUCT_PACKAGES += KoggHome kogg-profile
PRODUCT_PACKAGE_OVERLAYS += device/kogg/arm64/overlay
PRODUCT_ENFORCE_RRO_EXCLUDED_OVERLAYS += device/kogg/arm64/overlay
PRODUCT_COPY_FILES += \
    device/kogg/arm64/bootanimation.zip:$(TARGET_COPY_OUT_PRODUCT)/media/bootanimation.zip \
    packages/apps/KoggHome/assets/nunito_sans.ttf:$(TARGET_COPY_OUT_PRODUCT)/fonts/NunitoSans-12ptExtraLight.ttf \
    packages/apps/KoggHome/assets/OFL.txt:$(TARGET_COPY_OUT_PRODUCT)/etc/licenses/KoggNunitoSans-OFL.txt \
    device/kogg/arm64/fonts_customization.xml:$(TARGET_COPY_OUT_PRODUCT)/etc/fonts_customization.xml
