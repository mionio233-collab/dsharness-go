// API 26 exports Vulkan 1.0 only. Resolve the vendored backend's direct 1.1
// feature queries through its already initialized per-instance dispatcher.
#include "llama.cpp/ggml/src/ggml-vulkan/ggml-vulkan-common.h"

extern "C" VKAPI_ATTR void VKAPI_CALL vkGetPhysicalDeviceFeatures2(
        VkPhysicalDevice device, VkPhysicalDeviceFeatures2 * features) {
    ggml_vk_default_dispatcher().vkGetPhysicalDeviceFeatures2(device, features);
}
