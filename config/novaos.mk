NOVAOS_VERSION := 1.0-Alpha
NOVAOS_BRAND := NovaOS
NOVAOS_VENDOR := InfYNova

# OS identity and privacy-first defaults.
PRODUCT_SYSTEM_DEFAULT_PROPERTIES += \
    ro.novaos.brand=$(NOVAOS_BRAND) \
    ro.novaos.version=$(NOVAOS_VERSION) \
    ro.novaos.vendor=$(NOVAOS_VENDOR) \
    ro.novaos.maintainer=InfYNova \
    ro.lineage.version=$(NOVAOS_BRAND)-$(NOVAOS_VERSION) \
    ro.lineage.display.version=$(NOVAOS_BRAND)-$(NOVAOS_VERSION)

PRODUCT_SYSTEM_DEFAULT_PROPERTIES += \
    ro.statsd.enable=false \
    ro.setupwizard.network_required=false \
    persist.sys.fflag.override.settings_enable_sec_app_shortcuts=true \
    ro.config.ringtone=Nova_Ring.ogg \
    ro.config.notification_sound=Nova_Notify.ogg \
    ro.config.alarm_alert=Nova_Alarm.ogg

PRODUCT_COPY_FILES += \
    vendor/novaos/prebuilt/etc/permissions/privapp-permissions-novaos.xml:$(TARGET_COPY_OUT_SYSTEM_EXT)/etc/permissions/privapp-permissions-novaos.xml \
    vendor/novaos/media/bootanimation.zip:$(TARGET_COPY_OUT_PRODUCT)/media/bootanimation.zip \
    vendor/novaos/media/novaos_splash.png:$(TARGET_COPY_OUT_PRODUCT)/media/novaos_splash.png \
    vendor/novaos/media/wallpapers/keyguard_default_wallpaper.png:$(TARGET_COPY_OUT_PRODUCT)/media/wallpapers/keyguard_default_wallpaper.png \
    $(call find-copy-subdir-files,*.ogg,vendor/novaos/media/audio,$(TARGET_COPY_OUT_PRODUCT)/media/audio) \
    $(call find-copy-subdir-files,*.ttf,vendor/novaos/fonts,$(TARGET_COPY_OUT_PRODUCT)/fonts)

PRODUCT_PACKAGES += novaos_fonts_customization.xml

PRODUCT_DEFAULT_DEV_CERTIFICATE := vendor/novaos/keys/releasekey

BOARD_VENDOR_SEPOLICY_DIRS += vendor/novaos/sepolicy
PRODUCT_PACKAGE_OVERLAYS += vendor/novaos/overlay/common

PRODUCT_PACKAGES += NovaAgent
