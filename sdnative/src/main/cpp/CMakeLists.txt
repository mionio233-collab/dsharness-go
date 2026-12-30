cmake_minimum_required(VERSION 3.22.1)

project("dsh_sd" C CXX)

set(CMAKE_C_STANDARD 11)
set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

# stable-diffusion.cpp is vendored (see SD_CPP_VERSION) with its own pinned ggml.
# It lives in a separate Gradle module so its ggml never shares CMake targets with llama.cpp;
# both copies are linked statically and hidden inside their own JNI library.
set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
set(SD_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(SD_BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
set(SD_WEBP OFF CACHE BOOL "" FORCE)
set(SD_WEBM OFF CACHE BOOL "" FORCE)
set(GGML_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(GGML_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(GGML_NATIVE OFF CACHE BOOL "" FORCE)
# OpenMP would require packaging libomp.so; ggml falls back to its own thread pool.
set(GGML_OPENMP OFF CACHE BOOL "" FORCE)
# KleidiAI downloads sources at configure time; keep the build offline-reproducible.
set(GGML_CPU_KLEIDIAI OFF CACHE BOOL "" FORCE)

# Android phones use the CPU/SD1.x path here. The OpenCL/Vulkan SD backends
# produce blank VAE output and are far slower on Adreno; keep them off even if
# a previous CMake cache enabled them.
set(GGML_OPENCL OFF CACHE BOOL "" FORCE)
set(GGML_VULKAN OFF CACHE BOOL "" FORCE)
set(SD_OPENCL OFF CACHE BOOL "" FORCE)
set(SD_VULKAN OFF CACHE BOOL "" FORCE)

add_subdirectory(stable-diffusion.cpp build-sd)

add_library(dsh_sd SHARED sd-jni.cpp)

target_link_libraries(dsh_sd PRIVATE stable-diffusion android log)

# Strip unused code and keep only JNI entry points exported.
target_compile_options(dsh_sd PRIVATE -fvisibility=hidden -ffunction-sections -fdata-sections)
target_link_options(dsh_sd PRIVATE -Wl,--gc-sections -Wl,--exclude-libs,ALL)
