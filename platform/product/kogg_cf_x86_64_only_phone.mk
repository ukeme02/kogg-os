# A development product for the Android 16 x86_64 virtual phone only.
$(call inherit-product, device/google/cuttlefish/vsoc_x86_64_only/phone/aosp_cf.mk)

PRODUCT_NAME := kogg_cf_x86_64_only_phone
PRODUCT_MODEL := KOGG-OS Virtual Phone
PRODUCT_BRAND := KOGG

# Keep Quickstep for overview, gestures and an alternative Home.
PRODUCT_PACKAGES += KoggHome

# Compile the two resource overlays into this product, including SystemUI-res.
PRODUCT_PACKAGE_OVERLAYS += device/kogg/cuttlefish/overlay
PRODUCT_ENFORCE_RRO_EXCLUDED_OVERLAYS += device/kogg/cuttlefish/overlay

PRODUCT_COPY_FILES += \
    packages/apps/KoggHome/assets/nunito_sans.ttf:$(TARGET_COPY_OUT_PRODUCT)/fonts/NunitoSans-12ptExtraLight.ttf \
    packages/apps/KoggHome/assets/OFL.txt:$(TARGET_COPY_OUT_PRODUCT)/etc/licenses/KoggNunitoSans-OFL.txt \
    device/kogg/cuttlefish/fonts_customization.xml:$(TARGET_COPY_OUT_PRODUCT)/etc/fonts_customization.xml
