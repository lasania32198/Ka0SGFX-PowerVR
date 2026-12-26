#include "common.h"
#include <cstring>
#include <dlfcn.h>
#include <adrenotools/driver.h>
#define VK_NO_PROTOTYPES
#include <vulkan/vulkan.h>
#include "spv_data.h"

#define VK_INSTANCE_FNS(X) \
    X(DestroyInstance) X(EnumeratePhysicalDevices) X(GetPhysicalDeviceProperties) \
    X(GetPhysicalDeviceMemoryProperties) X(GetPhysicalDeviceQueueFamilyProperties) X(GetPhysicalDeviceFeatures) \
    X(CreateDevice) X(GetDeviceProcAddr)

#define VK_DEVICE_FNS(X) \
    X(GetDeviceQueue) X(CreateCommandPool) X(AllocateCommandBuffers) X(BeginCommandBuffer) \
    X(EndCommandBuffer) X(ResetCommandBuffer) X(CmdBeginRenderPass) X(CmdEndRenderPass) \
    X(CmdBindPipeline) X(CmdSetViewport) X(CmdSetScissor) X(CmdDraw) X(CmdPushConstants) \
    X(CmdBindDescriptorSets) X(CmdCopyBufferToImage) X(CmdPipelineBarrier) X(QueueSubmit) \
    X(DeviceWaitIdle) X(CreateFence) X(WaitForFences) X(ResetFences) X(CreateImage) \
    X(GetImageMemoryRequirements) X(AllocateMemory) X(BindImageMemory) X(CreateImageView) \
    X(CreateRenderPass) X(CreateFramebuffer) X(CreateShaderModule) X(CreatePipelineLayout) \
    X(CreateGraphicsPipelines) X(CreateDescriptorSetLayout) X(CreateDescriptorPool) \
    X(AllocateDescriptorSets) X(UpdateDescriptorSets) X(CreateSampler) X(CreateBuffer) \
    X(GetBufferMemoryRequirements) X(BindBufferMemory) X(MapMemory) X(UnmapMemory) \
    X(CmdDrawIndirect) X(CmdCopyImageToBuffer)

struct Fns {
    PFN_vkGetInstanceProcAddr gipa = nullptr;
    PFN_vkCreateInstance CreateInstance = nullptr;
#define D(n) PFN_vk##n n = nullptr;
    VK_INSTANCE_FNS(D)
    VK_DEVICE_FNS(D)
#undef D
};

static Fns f;

static void check(VkResult r, const char *what) {
    if (r != VK_SUCCESS) throw std::runtime_error(std::string(what) + " failed: VkResult " + std::to_string((int)r));
}
#define VK(call) check((call), #call)

static uint32_t findMem(const VkPhysicalDeviceMemoryProperties &mp, uint32_t bits, VkMemoryPropertyFlags want) {
    for (uint32_t i = 0; i < mp.memoryTypeCount; i++)
        if ((bits & (1u << i)) && (mp.memoryTypes[i].propertyFlags & want) == want) return i;
    throw std::runtime_error("no suitable Vulkan memory type");
}

struct PushConst {
    int32_t base;
    int32_t pad;
    float layer;
    float time;
};

std::string runVulkan(bool custom, const std::string &hookDir, const std::string &driverDir,
                      const std::string &driverName, int frames) {
    // ---- 1. Get the loader entry point (custom driver through libadrenotools, or the system one).
    void *handle = nullptr;
    if (custom) {
        std::string dir = driverDir;
        if (!dir.empty() && dir.back() != '/') dir.push_back('/');
        handle = adrenotools_open_libvulkan(RTLD_NOW | RTLD_LOCAL, ADRENOTOOLS_DRIVER_CUSTOM, nullptr,
                                            hookDir.c_str(), dir.c_str(), driverName.c_str(), nullptr, nullptr);
        if (!handle) throw std::runtime_error(std::string("adrenotools_open_libvulkan failed: ") + (dlerror() ? dlerror() : "?"));
    } else {
        handle = dlopen("libvulkan.so", RTLD_NOW | RTLD_LOCAL);
        if (!handle) throw std::runtime_error(std::string("dlopen libvulkan.so failed: ") + (dlerror() ? dlerror() : "?"));
    }
    f.gipa = (PFN_vkGetInstanceProcAddr)dlsym(handle, "vkGetInstanceProcAddr");
    if (!f.gipa) throw std::runtime_error("vkGetInstanceProcAddr not found");
    f.CreateInstance = (PFN_vkCreateInstance)f.gipa(nullptr, "vkCreateInstance");
    if (!f.CreateInstance) throw std::runtime_error("vkCreateInstance not found");

    // ---- 2. Instance, physical device, device.
    VkApplicationInfo ai{VK_STRUCTURE_TYPE_APPLICATION_INFO};
    ai.pApplicationName = "PowerVR Bench";
    ai.apiVersion = VK_API_VERSION_1_1;
    VkInstanceCreateInfo ici{VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO};
    ici.pApplicationInfo = &ai;
    VkInstance inst = VK_NULL_HANDLE;
    VK(f.CreateInstance(&ici, nullptr, &inst));
#define LI(n) f.n = (PFN_vk##n)f.gipa(inst, "vk" #n);
    VK_INSTANCE_FNS(LI)
#undef LI

    uint32_t pdCount = 0;
    VK(f.EnumeratePhysicalDevices(inst, &pdCount, nullptr));
    if (pdCount == 0) throw std::runtime_error("no Vulkan physical devices");
    std::vector<VkPhysicalDevice> pds(pdCount);
    VK(f.EnumeratePhysicalDevices(inst, &pdCount, pds.data()));
    VkPhysicalDevice pd = pds[0];

    VkPhysicalDeviceProperties props;
    f.GetPhysicalDeviceProperties(pd, &props);
    VkPhysicalDeviceMemoryProperties mp;
    f.GetPhysicalDeviceMemoryProperties(pd, &mp);
    LOGI("Vulkan: %s api %u.%u.%u driver 0x%x", props.deviceName, VK_VERSION_MAJOR(props.apiVersion),
         VK_VERSION_MINOR(props.apiVersion), VK_VERSION_PATCH(props.apiVersion), props.driverVersion);

    // Real hardware support, read through the core entry point (our Features2 hook only hides things from wgpu).
    VkPhysicalDeviceFeatures supported{};
    f.GetPhysicalDeviceFeatures(pd, &supported);
    const bool hasMDI = supported.multiDrawIndirect == VK_TRUE;
    const bool hasFirstInst = supported.drawIndirectFirstInstance == VK_TRUE;
    LOGI("core features: multiDrawIndirect=%d drawIndirectFirstInstance=%d", hasMDI, hasFirstInst);

    char headBuf[1024];
    snprintf(headBuf, sizeof(headBuf),
             "{\"backend\":\"%s\",\"device\":\"%s\",\"api\":\"Vulkan %u.%u.%u, driver 0x%x\",\"vendor\":\"0x%x\","
             "\"features\":{\"multiDrawIndirect\":%s,\"drawIndirectFirstInstance\":%s},\"tests\":[",
             custom ? "vulkan-custom" : "vulkan-system", jsonEscape(props.deviceName).c_str(),
             VK_VERSION_MAJOR(props.apiVersion), VK_VERSION_MINOR(props.apiVersion),
             VK_VERSION_PATCH(props.apiVersion), props.driverVersion, props.vendorID,
             hasMDI ? "true" : "false", hasFirstInst ? "true" : "false");
    const std::string head = headBuf;

    uint32_t qfCount = 0;
    f.GetPhysicalDeviceQueueFamilyProperties(pd, &qfCount, nullptr);
    std::vector<VkQueueFamilyProperties> qfs(qfCount);
    f.GetPhysicalDeviceQueueFamilyProperties(pd, &qfCount, qfs.data());
    uint32_t qf = UINT32_MAX;
    for (uint32_t i = 0; i < qfCount; i++)
        if (qfs[i].queueFlags & VK_QUEUE_GRAPHICS_BIT) { qf = i; break; }
    if (qf == UINT32_MAX) throw std::runtime_error("no graphics queue");

    float prio = 1.0f;
    VkDeviceQueueCreateInfo qci{VK_STRUCTURE_TYPE_DEVICE_QUEUE_CREATE_INFO};
    qci.queueFamilyIndex = qf;
    qci.queueCount = 1;
    qci.pQueuePriorities = &prio;
    VkDeviceCreateInfo dci{VK_STRUCTURE_TYPE_DEVICE_CREATE_INFO};
    dci.queueCreateInfoCount = 1;
    dci.pQueueCreateInfos = &qci;
    VkPhysicalDeviceFeatures enabled{};
    enabled.multiDrawIndirect = supported.multiDrawIndirect;
    enabled.drawIndirectFirstInstance = supported.drawIndirectFirstInstance;
    dci.pEnabledFeatures = &enabled;
    VkDevice dev = VK_NULL_HANDLE;
    VK(f.CreateDevice(pd, &dci, nullptr, &dev));
#define LD(n) f.n = (PFN_vk##n)f.GetDeviceProcAddr(dev, "vk" #n);
    VK_DEVICE_FNS(LD)
#undef LD

    VkQueue queue;
    f.GetDeviceQueue(dev, qf, 0, &queue);

    // ---- 3. Command pool / buffer / fence.
    VkCommandPoolCreateInfo cpci{VK_STRUCTURE_TYPE_COMMAND_POOL_CREATE_INFO};
    cpci.flags = VK_COMMAND_POOL_CREATE_RESET_COMMAND_BUFFER_BIT;
    cpci.queueFamilyIndex = qf;
    VkCommandPool pool;
    VK(f.CreateCommandPool(dev, &cpci, nullptr, &pool));
    VkCommandBufferAllocateInfo cbai{VK_STRUCTURE_TYPE_COMMAND_BUFFER_ALLOCATE_INFO};
    cbai.commandPool = pool;
    cbai.level = VK_COMMAND_BUFFER_LEVEL_PRIMARY;
    cbai.commandBufferCount = 1;
    VkCommandBuffer cb;
    VK(f.AllocateCommandBuffers(dev, &cbai, &cb));
    VkFenceCreateInfo fci{VK_STRUCTURE_TYPE_FENCE_CREATE_INFO};
    VkFence fence;
    VK(f.CreateFence(dev, &fci, nullptr, &fence));

    // ---- 4. Render target.
    auto makeImage = [&](uint32_t w, uint32_t h, VkImageUsageFlags usage, VkImage &img, VkImageView &view) {
        VkImageCreateInfo ii{VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO};
        ii.imageType = VK_IMAGE_TYPE_2D;
        ii.format = VK_FORMAT_R8G8B8A8_UNORM;
        ii.extent = {w, h, 1};
        ii.mipLevels = 1;
        ii.arrayLayers = 1;
        ii.samples = VK_SAMPLE_COUNT_1_BIT;
        ii.tiling = VK_IMAGE_TILING_OPTIMAL;
        ii.usage = usage;
        ii.initialLayout = VK_IMAGE_LAYOUT_UNDEFINED;
        VK(f.CreateImage(dev, &ii, nullptr, &img));
        VkMemoryRequirements mr;
        f.GetImageMemoryRequirements(dev, img, &mr);
        VkMemoryAllocateInfo mai{VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO};
        mai.allocationSize = mr.size;
        mai.memoryTypeIndex = findMem(mp, mr.memoryTypeBits, VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT);
        VkDeviceMemory mem;
        VK(f.AllocateMemory(dev, &mai, nullptr, &mem));
        VK(f.BindImageMemory(dev, img, mem, 0));
        VkImageViewCreateInfo vi{VK_STRUCTURE_TYPE_IMAGE_VIEW_CREATE_INFO};
        vi.image = img;
        vi.viewType = VK_IMAGE_VIEW_TYPE_2D;
        vi.format = VK_FORMAT_R8G8B8A8_UNORM;
        vi.subresourceRange = {VK_IMAGE_ASPECT_COLOR_BIT, 0, 1, 0, 1};
        VK(f.CreateImageView(dev, &vi, nullptr, &view));
    };

    VkImage colorImg;
    VkImageView colorView;
    makeImage(W, H, VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT, colorImg, colorView);

    VkAttachmentDescription att{};
    att.format = VK_FORMAT_R8G8B8A8_UNORM;
    att.samples = VK_SAMPLE_COUNT_1_BIT;
    att.loadOp = VK_ATTACHMENT_LOAD_OP_CLEAR;
    att.storeOp = VK_ATTACHMENT_STORE_OP_STORE;
    att.stencilLoadOp = VK_ATTACHMENT_LOAD_OP_DONT_CARE;
    att.stencilStoreOp = VK_ATTACHMENT_STORE_OP_DONT_CARE;
    att.initialLayout = VK_IMAGE_LAYOUT_UNDEFINED;
    att.finalLayout = VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL;
    VkAttachmentReference ref{0, VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL};
    VkSubpassDescription sp{};
    sp.pipelineBindPoint = VK_PIPELINE_BIND_POINT_GRAPHICS;
    sp.colorAttachmentCount = 1;
    sp.pColorAttachments = &ref;
    VkRenderPassCreateInfo rpci{VK_STRUCTURE_TYPE_RENDER_PASS_CREATE_INFO};
    rpci.attachmentCount = 1;
    rpci.pAttachments = &att;
    rpci.subpassCount = 1;
    rpci.pSubpasses = &sp;
    VkRenderPass rp;
    VK(f.CreateRenderPass(dev, &rpci, nullptr, &rp));

    VkFramebufferCreateInfo fbci{VK_STRUCTURE_TYPE_FRAMEBUFFER_CREATE_INFO};
    fbci.renderPass = rp;
    fbci.attachmentCount = 1;
    fbci.pAttachments = &colorView;
    fbci.width = W;
    fbci.height = H;
    fbci.layers = 1;
    VkFramebuffer fb;
    VK(f.CreateFramebuffer(dev, &fbci, nullptr, &fb));

    // ---- 5. Sampled texture, uploaded through a staging buffer.
    VkImage texImg;
    VkImageView texView;
    makeImage(TEX_SIZE, TEX_SIZE, VK_IMAGE_USAGE_SAMPLED_BIT | VK_IMAGE_USAGE_TRANSFER_DST_BIT, texImg, texView);

    const VkDeviceSize texBytes = (VkDeviceSize)TEX_SIZE * TEX_SIZE * 4;
    VkBufferCreateInfo bci{VK_STRUCTURE_TYPE_BUFFER_CREATE_INFO};
    bci.size = texBytes;
    bci.usage = VK_BUFFER_USAGE_TRANSFER_SRC_BIT;
    VkBuffer staging;
    VK(f.CreateBuffer(dev, &bci, nullptr, &staging));
    VkMemoryRequirements bmr;
    f.GetBufferMemoryRequirements(dev, staging, &bmr);
    VkMemoryAllocateInfo bmai{VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO};
    bmai.allocationSize = bmr.size;
    bmai.memoryTypeIndex = findMem(mp, bmr.memoryTypeBits,
                                   VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT | VK_MEMORY_PROPERTY_HOST_COHERENT_BIT);
    VkDeviceMemory smem;
    VK(f.AllocateMemory(dev, &bmai, nullptr, &smem));
    VK(f.BindBufferMemory(dev, staging, smem, 0));
    void *mapped = nullptr;
    VK(f.MapMemory(dev, smem, 0, texBytes, 0, &mapped));
    unsigned char *px = (unsigned char *)mapped;
    for (int y = 0; y < TEX_SIZE; y++)
        for (int x = 0; x < TEX_SIZE; x++) {
            unsigned char *p = px + ((size_t)y * TEX_SIZE + x) * 4;
            p[0] = (unsigned char)(x ^ y);
            p[1] = (unsigned char)(x * 3 + y);
            p[2] = (unsigned char)(y * 5 - x);
            p[3] = 255;
        }
    f.UnmapMemory(dev, smem);

    {
        VkCommandBufferBeginInfo bi{VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO};
        bi.flags = VK_COMMAND_BUFFER_USAGE_ONE_TIME_SUBMIT_BIT;
        VK(f.BeginCommandBuffer(cb, &bi));
        VkImageMemoryBarrier b1{VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER};
        b1.srcAccessMask = 0;
        b1.dstAccessMask = VK_ACCESS_TRANSFER_WRITE_BIT;
        b1.oldLayout = VK_IMAGE_LAYOUT_UNDEFINED;
        b1.newLayout = VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL;
        b1.srcQueueFamilyIndex = VK_QUEUE_FAMILY_IGNORED;
        b1.dstQueueFamilyIndex = VK_QUEUE_FAMILY_IGNORED;
        b1.image = texImg;
        b1.subresourceRange = {VK_IMAGE_ASPECT_COLOR_BIT, 0, 1, 0, 1};
        f.CmdPipelineBarrier(cb, VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT, VK_PIPELINE_STAGE_TRANSFER_BIT, 0, 0, nullptr, 0,
                             nullptr, 1, &b1);
        VkBufferImageCopy region{};
        region.imageSubresource = {VK_IMAGE_ASPECT_COLOR_BIT, 0, 0, 1};
        region.imageExtent = {(uint32_t)TEX_SIZE, (uint32_t)TEX_SIZE, 1};
        f.CmdCopyBufferToImage(cb, staging, texImg, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, 1, &region);
        VkImageMemoryBarrier b2 = b1;
        b2.srcAccessMask = VK_ACCESS_TRANSFER_WRITE_BIT;
        b2.dstAccessMask = VK_ACCESS_SHADER_READ_BIT;
        b2.oldLayout = VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL;
        b2.newLayout = VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL;
        f.CmdPipelineBarrier(cb, VK_PIPELINE_STAGE_TRANSFER_BIT, VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT, 0, 0, nullptr,
                             0, nullptr, 1, &b2);
        VK(f.EndCommandBuffer(cb));
        VkSubmitInfo si{VK_STRUCTURE_TYPE_SUBMIT_INFO};
        si.commandBufferCount = 1;
        si.pCommandBuffers = &cb;
        VK(f.QueueSubmit(queue, 1, &si, fence));
        VK(f.WaitForFences(dev, 1, &fence, VK_TRUE, UINT64_MAX));
        VK(f.ResetFences(dev, 1, &fence));
    }

    VkSamplerCreateInfo sci{VK_STRUCTURE_TYPE_SAMPLER_CREATE_INFO};
    sci.magFilter = VK_FILTER_LINEAR;
    sci.minFilter = VK_FILTER_LINEAR;
    sci.mipmapMode = VK_SAMPLER_MIPMAP_MODE_NEAREST;
    sci.addressModeU = sci.addressModeV = sci.addressModeW = VK_SAMPLER_ADDRESS_MODE_REPEAT;
    sci.maxLod = 0.0f;
    VkSampler sampler;
    VK(f.CreateSampler(dev, &sci, nullptr, &sampler));

    VkDescriptorSetLayoutBinding dlb{};
    dlb.binding = 0;
    dlb.descriptorType = VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER;
    dlb.descriptorCount = 1;
    dlb.stageFlags = VK_SHADER_STAGE_FRAGMENT_BIT;
    VkDescriptorSetLayoutCreateInfo dlci{VK_STRUCTURE_TYPE_DESCRIPTOR_SET_LAYOUT_CREATE_INFO};
    dlci.bindingCount = 1;
    dlci.pBindings = &dlb;
    VkDescriptorSetLayout dsl;
    VK(f.CreateDescriptorSetLayout(dev, &dlci, nullptr, &dsl));
    VkDescriptorPoolSize dps{VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER, 1};
    VkDescriptorPoolCreateInfo dpci{VK_STRUCTURE_TYPE_DESCRIPTOR_POOL_CREATE_INFO};
    dpci.maxSets = 1;
    dpci.poolSizeCount = 1;
    dpci.pPoolSizes = &dps;
    VkDescriptorPool dpool;
    VK(f.CreateDescriptorPool(dev, &dpci, nullptr, &dpool));
    VkDescriptorSetAllocateInfo dsai{VK_STRUCTURE_TYPE_DESCRIPTOR_SET_ALLOCATE_INFO};
    dsai.descriptorPool = dpool;
    dsai.descriptorSetCount = 1;
    dsai.pSetLayouts = &dsl;
    VkDescriptorSet dset;
    VK(f.AllocateDescriptorSets(dev, &dsai, &dset));
    VkDescriptorImageInfo dii{sampler, texView, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL};
    VkWriteDescriptorSet wds{VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET};
    wds.dstSet = dset;
    wds.dstBinding = 0;
    wds.descriptorCount = 1;
    wds.descriptorType = VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER;
    wds.pImageInfo = &dii;
    f.UpdateDescriptorSets(dev, 1, &wds, 0, nullptr);

    // ---- 6. Pipelines.
    VkPushConstantRange pcr{VK_SHADER_STAGE_VERTEX_BIT | VK_SHADER_STAGE_FRAGMENT_BIT, 0, sizeof(PushConst)};
    VkPipelineLayoutCreateInfo plci{VK_STRUCTURE_TYPE_PIPELINE_LAYOUT_CREATE_INFO};
    plci.setLayoutCount = 1;
    plci.pSetLayouts = &dsl;
    plci.pushConstantRangeCount = 1;
    plci.pPushConstantRanges = &pcr;
    VkPipelineLayout layout;
    VK(f.CreatePipelineLayout(dev, &plci, nullptr, &layout));

    auto mkShader = [&](const unsigned char *code, size_t len) {
        VkShaderModuleCreateInfo smci{VK_STRUCTURE_TYPE_SHADER_MODULE_CREATE_INFO};
        smci.codeSize = len;
        smci.pCode = (const uint32_t *)code;
        VkShaderModule m;
        VK(f.CreateShaderModule(dev, &smci, nullptr, &m));
        return m;
    };
    auto mkPipe = [&](const unsigned char *vs, size_t vsLen, const unsigned char *fs, size_t fsLen, bool blend,
                      VkPipelineLayout lay, VkRenderPass pass, bool depth) {
        VkPipelineShaderStageCreateInfo st[2]{};
        st[0].sType = st[1].sType = VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO;
        st[0].stage = VK_SHADER_STAGE_VERTEX_BIT;
        st[0].module = mkShader(vs, vsLen);
        st[0].pName = "main";
        st[1].stage = VK_SHADER_STAGE_FRAGMENT_BIT;
        st[1].module = mkShader(fs, fsLen);
        st[1].pName = "main";
        VkPipelineVertexInputStateCreateInfo vi{VK_STRUCTURE_TYPE_PIPELINE_VERTEX_INPUT_STATE_CREATE_INFO};
        VkPipelineInputAssemblyStateCreateInfo ia{VK_STRUCTURE_TYPE_PIPELINE_INPUT_ASSEMBLY_STATE_CREATE_INFO};
        ia.topology = VK_PRIMITIVE_TOPOLOGY_TRIANGLE_LIST;
        VkPipelineViewportStateCreateInfo vp{VK_STRUCTURE_TYPE_PIPELINE_VIEWPORT_STATE_CREATE_INFO};
        vp.viewportCount = 1;
        vp.scissorCount = 1;
        VkPipelineRasterizationStateCreateInfo rs{VK_STRUCTURE_TYPE_PIPELINE_RASTERIZATION_STATE_CREATE_INFO};
        rs.polygonMode = VK_POLYGON_MODE_FILL;
        rs.cullMode = VK_CULL_MODE_NONE;
        rs.frontFace = VK_FRONT_FACE_COUNTER_CLOCKWISE;
        rs.lineWidth = 1.0f;
        VkPipelineMultisampleStateCreateInfo ms{VK_STRUCTURE_TYPE_PIPELINE_MULTISAMPLE_STATE_CREATE_INFO};
        ms.rasterizationSamples = VK_SAMPLE_COUNT_1_BIT;
        VkPipelineColorBlendAttachmentState cba{};
        cba.colorWriteMask = VK_COLOR_COMPONENT_R_BIT | VK_COLOR_COMPONENT_G_BIT | VK_COLOR_COMPONENT_B_BIT |
                             VK_COLOR_COMPONENT_A_BIT;
        cba.blendEnable = blend ? VK_TRUE : VK_FALSE;
        cba.srcColorBlendFactor = VK_BLEND_FACTOR_SRC_ALPHA;
        cba.dstColorBlendFactor = VK_BLEND_FACTOR_ONE_MINUS_SRC_ALPHA;
        cba.colorBlendOp = VK_BLEND_OP_ADD;
        cba.srcAlphaBlendFactor = VK_BLEND_FACTOR_ONE;
        cba.dstAlphaBlendFactor = VK_BLEND_FACTOR_ONE_MINUS_SRC_ALPHA;
        cba.alphaBlendOp = VK_BLEND_OP_ADD;
        VkPipelineColorBlendStateCreateInfo cbs{VK_STRUCTURE_TYPE_PIPELINE_COLOR_BLEND_STATE_CREATE_INFO};
        cbs.attachmentCount = 1;
        cbs.pAttachments = &cba;
        VkDynamicState dyn[2] = {VK_DYNAMIC_STATE_VIEWPORT, VK_DYNAMIC_STATE_SCISSOR};
        VkPipelineDynamicStateCreateInfo ds{VK_STRUCTURE_TYPE_PIPELINE_DYNAMIC_STATE_CREATE_INFO};
        ds.dynamicStateCount = 2;
        ds.pDynamicStates = dyn;
        VkGraphicsPipelineCreateInfo gpci{VK_STRUCTURE_TYPE_GRAPHICS_PIPELINE_CREATE_INFO};
        gpci.stageCount = 2;
        gpci.pStages = st;
        gpci.pVertexInputState = &vi;
        gpci.pInputAssemblyState = &ia;
        gpci.pViewportState = &vp;
        gpci.pRasterizationState = &rs;
        gpci.pMultisampleState = &ms;
        gpci.pColorBlendState = &cbs;
        gpci.pDynamicState = &ds;
        VkPipelineDepthStencilStateCreateInfo dsc{VK_STRUCTURE_TYPE_PIPELINE_DEPTH_STENCIL_STATE_CREATE_INFO};
        dsc.depthTestEnable = VK_TRUE;
        dsc.depthWriteEnable = VK_TRUE;
        dsc.depthCompareOp = VK_COMPARE_OP_LESS;
        gpci.pDepthStencilState = depth ? &dsc : nullptr;
        gpci.layout = lay;
        gpci.renderPass = pass;
        gpci.subpass = 0;
        VkPipeline pipe;
        VK(f.CreateGraphicsPipelines(dev, VK_NULL_HANDLE, 1, &gpci, nullptr, &pipe));
        return pipe;
    };

    VkPipeline pFill = mkPipe(SPV_quad_vert, SPV_quad_vert_len, SPV_fill_frag, SPV_fill_frag_len, true, layout, rp, false);
    VkPipeline pAlu = mkPipe(SPV_quad_vert, SPV_quad_vert_len, SPV_alu_frag, SPV_alu_frag_len, false, layout, rp, false);
    VkPipeline pTex = mkPipe(SPV_quad_vert, SPV_quad_vert_len, SPV_tex_frag, SPV_tex_frag_len, false, layout, rp, false);
    VkPipeline pInst = mkPipe(SPV_inst_vert, SPV_inst_vert_len, SPV_inst_frag, SPV_inst_frag_len, false, layout, rp, false);


    // ---- 6b. 3D scene resources: depth buffer, render pass, pipelines, indirect buffers, readback buffer.
    VkImage depthImg;
    VkImageView depthView;
    {
        VkImageCreateInfo ii{VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO};
        ii.imageType = VK_IMAGE_TYPE_2D;
        ii.format = VK_FORMAT_D16_UNORM;
        ii.extent = {(uint32_t)W, (uint32_t)H, 1};
        ii.mipLevels = 1;
        ii.arrayLayers = 1;
        ii.samples = VK_SAMPLE_COUNT_1_BIT;
        ii.tiling = VK_IMAGE_TILING_OPTIMAL;
        ii.usage = VK_IMAGE_USAGE_DEPTH_STENCIL_ATTACHMENT_BIT;
        ii.initialLayout = VK_IMAGE_LAYOUT_UNDEFINED;
        VK(f.CreateImage(dev, &ii, nullptr, &depthImg));
        VkMemoryRequirements mr;
        f.GetImageMemoryRequirements(dev, depthImg, &mr);
        VkMemoryAllocateInfo mai{VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO};
        mai.allocationSize = mr.size;
        mai.memoryTypeIndex = findMem(mp, mr.memoryTypeBits, VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT);
        VkDeviceMemory mem;
        VK(f.AllocateMemory(dev, &mai, nullptr, &mem));
        VK(f.BindImageMemory(dev, depthImg, mem, 0));
        VkImageViewCreateInfo vi{VK_STRUCTURE_TYPE_IMAGE_VIEW_CREATE_INFO};
        vi.image = depthImg;
        vi.viewType = VK_IMAGE_VIEW_TYPE_2D;
        vi.format = VK_FORMAT_D16_UNORM;
        vi.subresourceRange = {VK_IMAGE_ASPECT_DEPTH_BIT, 0, 1, 0, 1};
        VK(f.CreateImageView(dev, &vi, nullptr, &depthView));
    }

    VkAttachmentDescription satt[2]{};
    satt[0] = att;
    satt[1].format = VK_FORMAT_D16_UNORM;
    satt[1].samples = VK_SAMPLE_COUNT_1_BIT;
    satt[1].loadOp = VK_ATTACHMENT_LOAD_OP_CLEAR;
    satt[1].storeOp = VK_ATTACHMENT_STORE_OP_DONT_CARE;
    satt[1].stencilLoadOp = VK_ATTACHMENT_LOAD_OP_DONT_CARE;
    satt[1].stencilStoreOp = VK_ATTACHMENT_STORE_OP_DONT_CARE;
    satt[1].initialLayout = VK_IMAGE_LAYOUT_UNDEFINED;
    satt[1].finalLayout = VK_IMAGE_LAYOUT_DEPTH_STENCIL_ATTACHMENT_OPTIMAL;
    VkAttachmentReference dref{1, VK_IMAGE_LAYOUT_DEPTH_STENCIL_ATTACHMENT_OPTIMAL};
    VkSubpassDescription ssp{};
    ssp.pipelineBindPoint = VK_PIPELINE_BIND_POINT_GRAPHICS;
    ssp.colorAttachmentCount = 1;
    ssp.pColorAttachments = &ref;
    ssp.pDepthStencilAttachment = &dref;
    VkRenderPassCreateInfo srpci{VK_STRUCTURE_TYPE_RENDER_PASS_CREATE_INFO};
    srpci.attachmentCount = 2;
    srpci.pAttachments = satt;
    srpci.subpassCount = 1;
    srpci.pSubpasses = &ssp;
    VkRenderPass srp;
    VK(f.CreateRenderPass(dev, &srpci, nullptr, &srp));

    VkImageView sviews[2] = {colorView, depthView};
    VkFramebufferCreateInfo sfbci{VK_STRUCTURE_TYPE_FRAMEBUFFER_CREATE_INFO};
    sfbci.renderPass = srp;
    sfbci.attachmentCount = 2;
    sfbci.pAttachments = sviews;
    sfbci.width = W;
    sfbci.height = H;
    sfbci.layers = 1;
    VkFramebuffer sfb;
    VK(f.CreateFramebuffer(dev, &sfbci, nullptr, &sfb));

    VkPushConstantRange spcr{VK_SHADER_STAGE_VERTEX_BIT, 0, sizeof(Mat4)};
    VkPipelineLayoutCreateInfo splci{VK_STRUCTURE_TYPE_PIPELINE_LAYOUT_CREATE_INFO};
    splci.pushConstantRangeCount = 1;
    splci.pPushConstantRanges = &spcr;
    VkPipelineLayout slayout;
    VK(f.CreatePipelineLayout(dev, &splci, nullptr, &slayout));
    VkPipeline pScene = mkPipe(SPV_scene_vert, SPV_scene_vert_len, SPV_scene_frag, SPV_scene_frag_len, false, slayout, srp, true);
    VkPipeline pSceneInst = mkPipe(SPV_scene_inst_vert, SPV_scene_inst_vert_len, SPV_scene_frag, SPV_scene_frag_len, false, slayout, srp, true);

    auto makeHostBuffer = [&](VkDeviceSize size, VkBufferUsageFlags usage, VkBuffer &buf, void **map) {
        VkBufferCreateInfo b{VK_STRUCTURE_TYPE_BUFFER_CREATE_INFO};
        b.size = size;
        b.usage = usage;
        VK(f.CreateBuffer(dev, &b, nullptr, &buf));
        VkMemoryRequirements r;
        f.GetBufferMemoryRequirements(dev, buf, &r);
        VkMemoryAllocateInfo a{VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO};
        a.allocationSize = r.size;
        a.memoryTypeIndex = findMem(mp, r.memoryTypeBits, VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT | VK_MEMORY_PROPERTY_HOST_COHERENT_BIT);
        VkDeviceMemory m;
        VK(f.AllocateMemory(dev, &a, nullptr, &m));
        VK(f.BindBufferMemory(dev, buf, m, 0));
        VK(f.MapMemory(dev, m, 0, size, 0, map));
    };

    VkBuffer indA, indB, readBuf;
    void *mapA, *mapB, *mapRead;
    makeHostBuffer(sizeof(VkDrawIndirectCommand) * SCENE_CUBES, VK_BUFFER_USAGE_INDIRECT_BUFFER_BIT, indA, &mapA);
    makeHostBuffer(sizeof(VkDrawIndirectCommand) * SCENE_CUBES, VK_BUFFER_USAGE_INDIRECT_BUFFER_BIT, indB, &mapB);
    makeHostBuffer((VkDeviceSize)W * H * 4, VK_BUFFER_USAGE_TRANSFER_DST_BIT, readBuf, &mapRead);
    for (int c = 0; c < SCENE_CUBES; c++) {
        // A: the cube is selected through firstVertex. B: through firstInstance.
        ((VkDrawIndirectCommand *)mapA)[c] = {(uint32_t)CUBE_VERTS, 1u, (uint32_t)(c * CUBE_VERTS), 0u};
        ((VkDrawIndirectCommand *)mapB)[c] = {(uint32_t)CUBE_VERTS, 1u, 0u, (uint32_t)c};
    }

    auto recordScene = [&](int mode, float t) {
        VK(f.ResetCommandBuffer(cb, 0));
        VkCommandBufferBeginInfo bi{VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO};
        bi.flags = VK_COMMAND_BUFFER_USAGE_ONE_TIME_SUBMIT_BIT;
        VK(f.BeginCommandBuffer(cb, &bi));
        VkClearValue clears[2]{};
        clears[0].color = {{0.53f, 0.81f, 0.92f, 1.0f}};
        clears[1].depthStencil = {1.0f, 0};
        VkRenderPassBeginInfo rpbi{VK_STRUCTURE_TYPE_RENDER_PASS_BEGIN_INFO};
        rpbi.renderPass = srp;
        rpbi.framebuffer = sfb;
        rpbi.renderArea = {{0, 0}, {(uint32_t)W, (uint32_t)H}};
        rpbi.clearValueCount = 2;
        rpbi.pClearValues = clears;
        f.CmdBeginRenderPass(cb, &rpbi, VK_SUBPASS_CONTENTS_INLINE);
        VkViewport vpt{0, 0, (float)W, (float)H, 0.0f, 1.0f};
        VkRect2D sc{{0, 0}, {(uint32_t)W, (uint32_t)H}};
        f.CmdSetViewport(cb, 0, 1, &vpt);
        f.CmdSetScissor(cb, 0, 1, &sc);
        f.CmdBindPipeline(cb, VK_PIPELINE_BIND_POINT_GRAPHICS, mode == S_MDI_FI ? pSceneInst : pScene);
        Mat4 vp = sceneVP(t);
        f.CmdPushConstants(cb, slayout, VK_SHADER_STAGE_VERTEX_BIT, 0, sizeof(Mat4), vp.m);
        const uint32_t stride = sizeof(VkDrawIndirectCommand);
        switch (mode) {
        case S_PLAIN:
            for (int c = 0; c < SCENE_CUBES; c++) f.CmdDraw(cb, CUBE_VERTS, 1, c * CUBE_VERTS, 0);
            break;
        case S_IND1:
            for (int c = 0; c < SCENE_CUBES; c++) f.CmdDrawIndirect(cb, indA, (VkDeviceSize)c * stride, 1, stride);
            break;
        case S_MDI:
            f.CmdDrawIndirect(cb, indA, 0, SCENE_CUBES, stride);
            break;
        case S_MDI_FI:
            f.CmdDrawIndirect(cb, indB, 0, SCENE_CUBES, stride);
            break;
        }
        f.CmdEndRenderPass(cb);
        VK(f.EndCommandBuffer(cb));
    };
    auto submitCb = [&]() {
        VkSubmitInfo si{VK_STRUCTURE_TYPE_SUBMIT_INFO};
        si.commandBufferCount = 1;
        si.pCommandBuffers = &cb;
        VK(f.QueueSubmit(queue, 1, &si, fence));
    };
    auto waitFence = [&]() {
        VK(f.WaitForFences(dev, 1, &fence, VK_TRUE, UINT64_MAX));
        VK(f.ResetFences(dev, 1, &fence));
    };
    // Renders one frame at a fixed camera and copies it back as RGBA8.
    auto captureFrame = [&](int mode, std::vector<uint8_t> &out) {
        recordScene(mode, 0.5f);
        submitCb();
        waitFence();
        VK(f.ResetCommandBuffer(cb, 0));
        VkCommandBufferBeginInfo bi{VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO};
        bi.flags = VK_COMMAND_BUFFER_USAGE_ONE_TIME_SUBMIT_BIT;
        VK(f.BeginCommandBuffer(cb, &bi));
        VkImageMemoryBarrier b{VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER};
        b.srcAccessMask = VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT;
        b.dstAccessMask = VK_ACCESS_TRANSFER_READ_BIT;
        b.oldLayout = VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL;
        b.newLayout = VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL;
        b.srcQueueFamilyIndex = VK_QUEUE_FAMILY_IGNORED;
        b.dstQueueFamilyIndex = VK_QUEUE_FAMILY_IGNORED;
        b.image = colorImg;
        b.subresourceRange = {VK_IMAGE_ASPECT_COLOR_BIT, 0, 1, 0, 1};
        f.CmdPipelineBarrier(cb, VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT, VK_PIPELINE_STAGE_TRANSFER_BIT, 0, 0,
                             nullptr, 0, nullptr, 1, &b);
        VkBufferImageCopy region{};
        region.imageSubresource = {VK_IMAGE_ASPECT_COLOR_BIT, 0, 0, 1};
        region.imageExtent = {(uint32_t)W, (uint32_t)H, 1};
        f.CmdCopyImageToBuffer(cb, colorImg, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL, readBuf, 1, &region);
        VK(f.EndCommandBuffer(cb));
        submitCb();
        waitFence();
        out.assign((uint8_t *)mapRead, (uint8_t *)mapRead + (size_t)W * H * 4);
    };

    std::vector<uint8_t> refFrame;

    // ---- 7. The tests.
    std::string tests;
    for (int k = 0; k < T_COUNT; k++) {
        const TestDef &t = TESTS[k];
        int nf = std::max(10, frames / t.divisor);
        auto push = [&](int base, float layerV, float time) {
            PushConst pc{base, 0, layerV, time};
            f.CmdPushConstants(cb, layout, VK_SHADER_STAGE_VERTEX_BIT | VK_SHADER_STAGE_FRAGMENT_BIT, 0,
                               sizeof(PushConst), &pc);
        };
        auto submit = [&](int i) {
            float time = (float)i * 0.01f;
            VK(f.ResetCommandBuffer(cb, 0));
            VkCommandBufferBeginInfo bi{VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO};
            bi.flags = VK_COMMAND_BUFFER_USAGE_ONE_TIME_SUBMIT_BIT;
            VK(f.BeginCommandBuffer(cb, &bi));
            VkClearValue clear{};
            clear.color = {{0.1f, 0.1f, 0.15f, 1.0f}};
            VkRenderPassBeginInfo rpbi{VK_STRUCTURE_TYPE_RENDER_PASS_BEGIN_INFO};
            rpbi.renderPass = rp;
            rpbi.framebuffer = fb;
            rpbi.renderArea = {{0, 0}, {(uint32_t)W, (uint32_t)H}};
            rpbi.clearValueCount = 1;
            rpbi.pClearValues = &clear;
            f.CmdBeginRenderPass(cb, &rpbi, VK_SUBPASS_CONTENTS_INLINE);
            VkViewport vpt{0, 0, (float)W, (float)H, 0.0f, 1.0f};
            VkRect2D sc{{0, 0}, {(uint32_t)W, (uint32_t)H}};
            f.CmdSetViewport(cb, 0, 1, &vpt);
            f.CmdSetScissor(cb, 0, 1, &sc);
            switch (k) {
            case T_FILL:
                f.CmdBindPipeline(cb, VK_PIPELINE_BIND_POINT_GRAPHICS, pFill);
                for (int l = 0; l < FILL_LAYERS; l++) { push(0, (float)l, time); f.CmdDraw(cb, 6, 1, 0, 0); }
                break;
            case T_ALU:
                f.CmdBindPipeline(cb, VK_PIPELINE_BIND_POINT_GRAPHICS, pAlu);
                for (int l = 0; l < ALU_LAYERS; l++) { push(0, (float)l, time); f.CmdDraw(cb, 6, 1, 0, 0); }
                break;
            case T_TEX:
                f.CmdBindPipeline(cb, VK_PIPELINE_BIND_POINT_GRAPHICS, pTex);
                f.CmdBindDescriptorSets(cb, VK_PIPELINE_BIND_POINT_GRAPHICS, layout, 0, 1, &dset, 0, nullptr);
                for (int l = 0; l < TEX_LAYERS; l++) { push(0, (float)l, time); f.CmdDraw(cb, 6, 1, 0, 0); }
                break;
            case T_GEOM:
                f.CmdBindPipeline(cb, VK_PIPELINE_BIND_POINT_GRAPHICS, pInst);
                push(0, 0.0f, time);
                f.CmdDraw(cb, 6, GEOM_INSTANCES, 0, 0);
                break;
            case T_DRAWS:
                f.CmdBindPipeline(cb, VK_PIPELINE_BIND_POINT_GRAPHICS, pInst);
                for (int d = 0; d < DRAW_CALLS; d++) { push(d * 7, 0.0f, time); f.CmdDraw(cb, 6, 1, 0, 0); }
                break;
            }
            f.CmdEndRenderPass(cb);
            VK(f.EndCommandBuffer(cb));
            VkSubmitInfo si{VK_STRUCTURE_TYPE_SUBMIT_INFO};
            si.commandBufferCount = 1;
            si.pCommandBuffers = &cb;
            VK(f.QueueSubmit(queue, 1, &si, fence));
        };
        auto wait = [&]() {
            VK(f.WaitForFences(dev, 1, &fence, VK_TRUE, UINT64_MAX));
            VK(f.ResetFences(dev, 1, &fence));
        };
        savePartial(head, tests, t.id);
        if (!tests.empty()) tests += ",";
        tests += measureTest(t, nf, submit, wait);
    }

    // ---- 8. 3D scene through the different draw paths, each checked against the plain-draw frame.
    for (int k = 0; k < S_COUNT; k++) {
        const TestDef &t = SCENE_TESTS[k];
        int nf = std::max(10, frames / t.divisor);
        if (k == S_MDI && !hasMDI) { tests += "," + skippedTest(t, "multiDrawIndirect not supported by the driver"); continue; }
        if (k == S_MDI_FI && !(hasMDI && hasFirstInst)) {
            tests += "," + skippedTest(t, "multiDrawIndirect/drawIndirectFirstInstance not supported by the driver");
            continue;
        }
        savePartial(head, tests, t.id);
        auto submit = [&](int i) {
            recordScene(k, (float)i * 0.02f);
            submitCb();
        };
        auto wait = [&]() { waitFence(); };
        std::string extra;
        std::vector<uint8_t> frame;
        // Correctness first: if the driver mis-renders this path, say so before timing it.
        captureFrame(k, frame);
        if (k == S_PLAIN) {
            refFrame = frame;
            if (!g_outDir.empty()) writeFileBytes(g_outDir + "/frame_" + (custom ? "vulkan-custom" : "vulkan-system") + ".rgba", frame.data(), frame.size());
        } else {
            char eb[64];
            snprintf(eb, sizeof(eb), ",\"diff\":%.3f", diffPercent(frame, refFrame));
            extra = eb;
        }
        tests += ",";
        tests += measureTest(t, nf, submit, wait, extra);
    }
    f.DeviceWaitIdle(dev);

    return head + tests + "]}";
}
