NOVAOS_VERSION := 1.0-Alpha
NOVAOS_BRAND := NovaOS
NOVAOS_VENDOR := InfYNova

# OS Identity & Build Properties
PRODUCT_SYSTEM_DEFAULT_PROPERTIES += \
    ro.novaos.version=$(NOVAOS_VERSION) \
    ro.novaos.brand=$(NOVAOS_BRAND) \
    ro.novaos.vendor=$(NOVAOS_VENDOR) \
    ro.lineage.version=$(NOVAOS_BRAND)-$(NOVAOS_VERSION) \
    ro.lineage.display.version=$(NOVAOS_BRAND)-$(NOVAOS_VERSION)

# Privacy-First Core Hardening (Zero Telemetry + Offline Setup)
PRODUCT_SYSTEM_DEFAULT_PROPERTIES += \
    ro.statsd.enable=false \
    ro.setupwizard.network_required=false \
    persist.sys.fflag.override.settings_enable_sec_app_shortcuts=true

# Privileged Permissions Whitelist
PRODUCT_COPY_FILES += \
    vendor/novaos/prebuilt/etc/permissions/privapp-permissions-novaos.xml:$(TARGET_COPY_OUT_SYSTEM_EXT)/etc/permissions/privapp-permissions-novaos.xml

# Custom Bootanimation (Auto-applies when present)
ifneq ($(wildcard vendor/novaos/media/bootanimation.zip),)
PRODUCT_COPY_FILES += \
    vendor/novaos/media/bootanimation.zip:$(TARGET_COPY_OUT_PRODUCT)/media/bootanimation.zip
endif

# Custom Fonts (Auto-applies when .ttf files are placed in vendor/novaos/fonts/)
ifneq ($(wildcard vendor/novaos/fonts/*.ttf),)
PRODUCT_COPY_FILES += $(call find-copy-subdir-files,*.ttf,vendor/novaos/fonts,$(TARGET_COPY_OUT_PRODUCT)/fonts)
endif

# Sign builds with private NovaOS release keys if generated
ifneq ($(wildcard vendor/novaos/keys/releasekey.pk8),)
PRODUCT_DEFAULT_DEV_CERTIFICATE := vendor/novaos/keys/releasekey
endif

# SELinux Policies & Resource Overlays
BOARD_VENDOR_SEPOLICY_DIRS += vendor/novaos/sepolicy
PRODUCT_PACKAGE_OVERLAYS += vendor/novaos/overlay/common
