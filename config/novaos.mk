# NovaOS Core Product Configuration (InfYNova)
NOVAOS_VERSION := 1.0-Alpha
NOVAOS_BRAND := NovaOS
NOVAOS_VENDOR := InfYNova

# System & Build Identity
PRODUCT_SYSTEM_DEFAULT_PROPERTIES += \
    ro.novaos.version=$(NOVAOS_VERSION) \
    ro.novaos.brand=$(NOVAOS_BRAND) \
    ro.novaos.vendor=$(NOVAOS_VENDOR) \
    ro.lineage.version=$(NOVAOS_BRAND)-$(NOVAOS_VERSION) \
    ro.lineage.display.version=$(NOVAOS_BRAND)-$(NOVAOS_VERSION)

# Privacy-First Hardening Defaults
PRODUCT_SYSTEM_DEFAULT_PROPERTIES += \
    ro.statsd.enable=false \
    persist.sys.fflag.override.settings_enable_sec_app_shortcuts=true \
    ro.setupwizard.network_required=false

# Privileged App Permissions Whitelist for NovaOS Agentic Apps
PRODUCT_COPY_FILES += \
    vendor/novaos/prebuilt/etc/permissions/privapp-permissions-novaos.xml:$(TARGET_COPY_OUT_SYSTEM_EXT)/etc/permissions/privapp-permissions-novaos.xml

# Custom Bootanimation (Auto-applies if bootanimation.zip is placed in vendor/novaos/media/)
ifneq ($(wildcard vendor/novaos/media/bootanimation.zip),)
PRODUCT_COPY_FILES += \
    vendor/novaos/media/bootanimation.zip:$(TARGET_COPY_OUT_PRODUCT)/media/bootanimation.zip
endif

# NovaOS Resource Overlays (Settings, Framework strings, Wallpaper)
PRODUCT_PACKAGE_OVERLAYS += vendor/novaos/overlay/common
