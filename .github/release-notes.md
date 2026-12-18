# KaosGFX PowerVR v2.1.1 Preview

**The first public preview of KaosGFX adapted for Imagination Technologies PowerVR GPUs.**

KaosGFX-PowerVR brings custom Vulkan driver injection to PowerVR Android devices, starting with the PowerVR Rogue GE8322.

This release introduces a PowerVR-focused implementation of the original KaosGFX project, replacing its Adreno-specific driver handling with a custom PowerVR driver pipeline.

## What's included

### PowerVR support
- PowerVR Rogue GE8322 GPU detection.
- Unisoc SC9863A fallback identification.
- PowerVR-specific driver handling.
- Custom Vulkan driver package management.

### Runtime driver injection
- Shizuku-powered APK patching.
- AppComponentFactory bootstrap integration.
- Custom PowerVR driver staging.
- Vulkan library redirection at application launch.
- Native bridge integration using the libadrenotools namespace loader.

### GE8322 Vulkan driver
Includes the patched stock PowerVR DDK 24.2 driver package.

Driver modifications include:
- Render-pass unused-attachment fix.
- Queue-submit NULL timeline fix.
- Adjusted indirect-draw feature reporting.
- Emulated `VK_EXT_custom_border_color`.

### Interface and performance
- Material 3 Expressive interface with Monet dynamic colour.
- Google Sans Flex typography.
- Optimised release build (R8 code and resource shrinking, baseline profile) instead of a debug build.
- Near-instant tab switching: screens stay loaded once opened.
- Faster launch: lazy initialisation, GPU detection off the main thread, catalog fetch deferred until the first frame.
- Parallel app scanning with smaller cached icons, tuned for eMMC storage and large APKs.

## Testing and compatibility

**Primary device:** Mobicel Spectra J2  
**GPU:** PowerVR Rogue GE8322  
**Android:** Android 15

### Confirmed observations

- Custom Vulkan driver successfully loaded through the KaosGFX PowerVR pipeline.
- Starling Android Horizon successfully initialized using the custom driver.
- Performance remained limited when entering the game itself.

### Additional testing

**Payback 3:** The game crashed during loading on the Spectra J2. Similar crashes have reportedly occurred on other devices, so the cause has not been established.

Payback 3 remains an unconfirmed compatibility test. Although it doesn't have to do with the GPU driver.

### Compatibility status

This preview demonstrates successful custom driver loading on the GE8322, but does not guarantee successful gameplay, performance, or compatibility across Vulkan applications and PowerVR devices.

## Requirements

- Android 10 or newer. (Android 11 recommended for Shizuku's Wireless Debugging Feature)
- Shizuku installed and running.
- Compatible PowerVR GPU.
- Compatible target application.
- Custom PowerVR Vulkan driver package.

## Known limitations

- Experimental PowerVR device compatibility.
- Target applications require APK patching.
- Vulkan compatibility varies between applications.
- Performance and stability are not guaranteed.
- Signed with a debug key, so each build may need the previous one uninstalled first; not intended as a stable production release.

## Credits

- Original Ka0SGFX project and contributors.
- Imagination Technologies.
- Shizuku developers.
- libadrenotools contributors.
- Contributors to the GE8322 Vulkan driver modifications.

## License

KaosGFX PowerVR source code is licensed under AGPL-3.0.

Third-party components and proprietary driver binaries retain their respective licensing terms.

**This is an experimental preview. Use it at your own risk.**

**Full Changelog**: https://github.com/lasania32198/Ka0SGFX-PowerVR/commits/main
