# PowerVR Bench

Offscreen 1280x720 benchmark that runs the same five workloads (fill rate, shader ALU, texturing,
instanced geometry, 3000 draw calls) through OpenGL ES 3.0 and Vulkan 1.1 and compares frame times.

- OpenGL ES: EGL pbuffer context.
- Vulkan (custom): the bundled patched GE8322 driver, loaded in-process with libadrenotools.
- Vulkan (system): the stock driver, optional.

Every backend runs in a separate process. Shaders are compiled to SPIR-V by CI (`glslangValidator`).

## 3D scene and draw paths
A 48x48 heightfield of lit, depth-tested cubes (one draw per cube, orbiting camera) is rendered in
OpenGL ES and in Vulkan. Vulkan also runs the scene through single indirect draws and multi-draw-indirect
(via firstVertex and via firstInstance). The indirect paths use the driver's real hardware features
(read through the core query, which the Features2 hook does not touch) and each frame is compared with the
plain-draw frame, so a mis-rendering driver path is reported as "IMAGE WRONG". Partial results survive a crash.
