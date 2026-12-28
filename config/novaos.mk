NOVAOS_VERSION := 1.0-Alpha
NOVAOS_BRAND := NovaOS
NOVAOS_VENDOR := InfYNova

# OS Identity & Build Telemetry
PRODUCT_SYSTEM_DEFAULT_PROPERTIES += \
    ro.novaos.version=$(NOVAOS_VERSION) \
    ro.novaos.brand=$(NOVAOS_BRAND) \
    ro.novaos.vendor=$(NOVAOS_VENDOR) \
    ro.lineage.version=$(NOVAOS_BRAND)-$(NOVAOS_VERSION) \
    ro.lineage.display.version=$(NOVAOS_BRAND)-$(NOVAOS_VERSION)

# Privacy-First Core Hardening (Zero Telemetry + Offline Setup + Default Sounds)
PRODUCT_SYSTEM_DEFAULT_PROPERTIES += \
    ro.statsd.enable=false \
    ro.setupwizard.network_required=false \
    persist.sys.fflag.override.settings_enable_sec_app_shortcuts=true \
    ro.config.ringtone=Nova_Ring.ogg \
    ro.config.notification_sound=Nova_Notify.ogg \
    ro.config.alarm_alert=Nova_Alarm.ogg

# Privileged App Whitelist & Acoustic Suite
PRODUCT_COPY_FILES += \
    vendor/novaos/prebuilt/etc/permissions/privapp-permissions-novaos.xml:$(TARGET_COPY_OUT_SYSTEM_EXT)/etc/permissions/privapp-permissions-novaos.xml \
    $(call find-copy-subdir-files,*.ogg,vendor/novaos/media/audio,$(TARGET_COPY_OUT_PRODUCT)/media/audio)

ifneq ($(wildcard vendor/novaos/media/bootanimation.zip),)
PRODUCT_COPY_FILES += \
    vendor/novaos/media/bootanimation.zip:$(TARGET_COPY_OUT_PRODUCT)/media/bootanimation.zip
endif

ifneq ($(wildcard vendor/novaos/fonts/*.ttf),)
PRODUCT_COPY_FILES += $(call find-copy-subdir-files,*.ttf,vendor/novaos/fonts,$(TARGET_COPY_OUT_PRODUCT)/fonts)
endif

ifneq ($(wildcard vendor/novaos/keys/releasekey.pk8),)
PRODUCT_DEFAULT_DEV_CERTIFICATE := vendor/novaos/keys/releasekey
endif

BOARD_VENDOR_SEPOLICY_DIRS += vendor/novaos/sepolicy
PRODUCT_PACKAGE_OVERLAYS += vendor/novaos/overlay/common
