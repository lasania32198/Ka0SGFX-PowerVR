# KaosGFX PowerVR - Fork of KaosGFX, but for PowerVR Devices

Non-root (Shizuku) Vulkan driver injector for **PowerVR Rogue GE8322** (Unisoc SC9863A), and other PowerVR devices with your own custom driver.
Fork of [ulolol/Ka0SGFX](https://github.com/ulolol/Ka0SGFX) (AGPL-3.0), reworked for PowerVR:
Adreno/Turnip detection, catalogs and naming were removed.

## How it works
1. Detects the GPU (GL_RENDERER `PowerVR Rogue GE8322`, SoC fallback SC9863A).
2. Patches the target APK (AppComponentFactory bootstrap + hook libs) via Shizuku.
3. At launch, `PowerVrAppComponentFactory` stages the driver into `files/powervr/` and the native bridge
   redirects `dlopen("libvulkan.so")` to the patched PowerVR HAL (libadrenotools namespace loader).

## Driver
`drivers-pkg/PowerVR-GE8322-patched-v5.zip` is the patched stock DDK 24.2 HAL
(render-pass UNUSED-attachment fix, queue-submit NULL timeline fix, indirect-draw features hidden,
emulated `VK_EXT_custom_border_color`). Import it in the Drivers tab or use the built-in catalog entry.

## Build
GitHub Actions (`.github/workflows/build.yml`) builds the debug APK; download the artifact.

License: AGPL-3.0.
