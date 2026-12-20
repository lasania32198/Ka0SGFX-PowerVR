# PowerVR Bench

Offscreen 1280x720 benchmark that runs the same five workloads (fill rate, shader ALU, texturing,
instanced geometry, 3000 draw calls) through OpenGL ES 3.0 and Vulkan 1.1 and compares frame times.

- OpenGL ES: EGL pbuffer context.
- Vulkan (custom): the bundled patched GE8322 driver, loaded in-process with libadrenotools.
- Vulkan (system): the stock driver, optional.

Every backend runs in a separate process. Shaders are compiled to SPIR-V by CI (`glslangValidator`).
