cmake_minimum_required(VERSION 3.22.1)

project("dsh_llama" C CXX)

set(CMAKE_C_STANDARD 11)
set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

# llama.cpp is vendored (tag b11609) and linked statically into one JNI library.
set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_MTMD ON CACHE BOOL "" FORCE)
set(MTMD_VIDEO OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_COMMON OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TOOLS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_SERVER OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_APP OFF CACHE BOOL "" FORCE)
set(LLAMA_OPENSSL OFF CACHE BOOL "" FORCE)
set(GGML_NATIVE OFF CACHE BOOL "" FORCE)
# OpenMP would require packaging libomp.so; ggml falls back to its own thread pool.
set(GGML_OPENMP OFF CACHE BOOL "" FORCE)
# KleidiAI downloads sources at configure time; keep the build offline-reproducible.
set(GGML_CPU_KLEIDIAI OFF CACHE BOOL "" FORCE)

# Compile the vendored Vulkan backend when host Vulkan SDK (headers + glslc) is available;
# fall back cleanly to CPU-only ARM64 NEON/FMA when building on macOS/Android Studio without LunarG Vulkan SDK.
set(DSH_HAS_VULKAN_SDK OFF)
if(DEFINED ENV{VULKAN_SDK} AND EXISTS "$ENV{VULKAN_SDK}")
    set(DSH_HAS_VULKAN_SDK ON)
endif()
set(GGML_VULKAN ${DSH_HAS_VULKAN_SDK} CACHE BOOL "Build Vulkan inference" FORCE)
if(GGML_VULKAN AND ANDROID)
    file(TO_CMAKE_PATH "${CMAKE_MAKE_PROGRAM}" HOST_MAKE_PROGRAM)
    if(HOST_C_COMPILER AND HOST_CXX_COMPILER)
        configure_file(vulkan-host-toolchain.cmake.in "${CMAKE_BINARY_DIR}/dsh-vulkan-host.cmake" @ONLY)
        set(GGML_VULKAN_SHADERS_GEN_TOOLCHAIN "${CMAKE_BINARY_DIR}/dsh-vulkan-host.cmake")
    endif()
    file(TO_CMAKE_PATH "$ENV{VULKAN_SDK}" DSH_VULKAN_SDK)
    if(EXISTS "${DSH_VULKAN_SDK}/Include")
        set(Vulkan_INCLUDE_DIR "${DSH_VULKAN_SDK}/Include" CACHE PATH "Vulkan headers")
    elseif(EXISTS "${DSH_VULKAN_SDK}/include")
        set(Vulkan_INCLUDE_DIR "${DSH_VULKAN_SDK}/include" CACHE PATH "Vulkan headers")
    endif()
    if(EXISTS "${DSH_VULKAN_SDK}/Bin/glslc.exe")
        set(Vulkan_GLSLC_EXECUTABLE "${DSH_VULKAN_SDK}/Bin/glslc.exe" CACHE FILEPATH "Host shader compiler")
    elseif(EXISTS "${DSH_VULKAN_SDK}/bin/glslc")
        set(Vulkan_GLSLC_EXECUTABLE "${DSH_VULKAN_SDK}/bin/glslc" CACHE FILEPATH "Host shader compiler")
    endif()
    if(EXISTS "${DSH_VULKAN_SDK}/Lib/cmake/SPIRV-Headers")
        set(SPIRV-Headers_DIR "${DSH_VULKAN_SDK}/Lib/cmake/SPIRV-Headers" CACHE PATH "SPIR-V headers package")
    endif()
else()
    message(STATUS "DSHarness Go: VULKAN_SDK not set; building arm64-v8a llama.cpp with CPU backend.")
endif()

add_subdirectory(llama.cpp build-llama)
if(GGML_VULKAN AND ANDROID AND ANDROID_PLATFORM_LEVEL LESS 28)
    target_sources(ggml-vulkan PRIVATE "${CMAKE_CURRENT_SOURCE_DIR}/vulkan-android-compat.cpp")
endif()

add_library(dsh_llama SHARED llama-jni.cpp)

target_link_libraries(dsh_llama PRIVATE llama mtmd android log)

# Strip unused code and keep only JNI entry points exported.
target_compile_options(dsh_llama PRIVATE -fvisibility=hidden -ffunction-sections -fdata-sections)
target_link_options(dsh_llama PRIVATE -Wl,--gc-sections -Wl,--exclude-libs,ALL)
