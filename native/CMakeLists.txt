cmake_minimum_required(VERSION 3.18)
project(hdc_android C CXX)

set(TP ${CMAKE_CURRENT_LIST_DIR}/../third_party)
set(HDC ${TP}/hdc)

if(NOT OPENSSL_PREFIX)
    message(FATAL_ERROR "OPENSSL_PREFIX is required")
endif()

set(CMAKE_POSITION_INDEPENDENT_CODE ON)
set(CMAKE_CXX_STANDARD 17)

# ---- libuv ----
set(LIBUV_BUILD_SHARED OFF CACHE BOOL "" FORCE)
set(LIBUV_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(LIBUV_BUILD_BENCH OFF CACHE BOOL "" FORCE)
add_subdirectory(${TP}/libuv libuv EXCLUDE_FROM_ALL)

# ---- lz4 ----
add_library(lz4 STATIC
    ${TP}/lz4/lib/lz4.c ${TP}/lz4/lib/lz4hc.c ${TP}/lz4/lib/lz4frame.c ${TP}/lz4/lib/xxhash.c)
target_include_directories(lz4 PUBLIC ${TP}/lz4/lib)

# ---- securec (bounds_checking_function) ----
file(GLOB SECUREC_SRCS ${TP}/securec/src/*.c)
add_library(securec STATIC ${SECUREC_SRCS})
target_include_directories(securec PUBLIC ${TP}/securec/include)

# ---- libusb (null backend: this client only talks TCP) ----
set(USB ${TP}/libusb/libusb)
add_library(usb STATIC
    ${USB}/core.c ${USB}/descriptor.c ${USB}/hotplug.c ${USB}/io.c ${USB}/strerror.c ${USB}/sync.c
    ${USB}/os/events_posix.c ${USB}/os/threads_posix.c ${USB}/os/null_usb.c)
target_include_directories(usb PRIVATE ${CMAKE_CURRENT_LIST_DIR}/libusb_config ${USB} ${USB}/os)
target_include_directories(usb PUBLIC ${TP}/libusb ${USB})

# ---- openssl (prebuilt by build_openssl.sh) ----
add_library(ssl STATIC IMPORTED)
set_target_properties(ssl PROPERTIES IMPORTED_LOCATION ${OPENSSL_PREFIX}/lib/libssl.a)
add_library(crypto STATIC IMPORTED)
set_target_properties(crypto PROPERTIES IMPORTED_LOCATION ${OPENSSL_PREFIX}/lib/libcrypto.a)

# ---- hdc host ----
set(GEN_DIR ${CMAKE_CURRENT_BINARY_DIR}/gen)
execute_process(
    COMMAND python3 ${HDC}/scripts/hdc_hash_gen.py -f hdc_hash_gen.h -i ${HDC} -o ${GEN_DIR}/
    RESULT_VARIABLE HASH_RET)
if(NOT HASH_RET EQUAL 0)
    message(FATAL_ERROR "hdc_hash_gen.py failed")
endif()

set(HDC_SRCS
    src/host/client.cpp src/host/ext_client.cpp src/host/host_app.cpp src/host/host_forward.cpp
    src/host/host_shell_option.cpp src/host/host_ssl.cpp src/host/host_tcp.cpp src/host/host_unity.cpp
    src/host/host_updater.cpp src/host/host_usb.cpp src/host/main.cpp src/host/server.cpp
    src/host/server_for_client.cpp src/host/translate.cpp
    src/common/async_cmd.cpp src/common/auth.cpp src/common/base.cpp src/common/channel.cpp
    src/common/circle_buffer.cpp src/common/compress.cpp src/common/decompress.cpp src/common/entry.cpp
    src/common/file.cpp src/common/file_descriptor.cpp src/common/forward.cpp src/common/header.cpp
    src/common/heartbeat.cpp src/common/server_cmd_log.cpp src/common/session.cpp src/common/hdc_ssl.cpp
    src/common/task.cpp src/common/tcp.cpp src/common/tlv.cpp src/common/transfer.cpp src/common/usb.cpp
    src/common/uv_status.cpp)
list(TRANSFORM HDC_SRCS PREPEND ${HDC}/)

add_executable(hdc ${HDC_SRCS})
target_include_directories(hdc PRIVATE ${HDC}/src/common ${GEN_DIR} ${OPENSSL_PREFIX}/include)
target_compile_definitions(hdc PRIVATE
    HDC_HOST HARMONY_PROJECT HOST_LINUX USE_CONFIG_UV_THREADS SIZE_THREAD_POOL=128
    OPENSSL_SUPPRESS_DEPRECATED HDC_SUPPORT_ENCRYPT_TCP
    # upstream server.cpp uses these unconditionally but only defines them with HDC_SUPPORT_UART
    UV_TIMEOUT=10 UV_REPEAT=100)
target_compile_options(hdc PRIVATE -fexceptions -frtti -Wno-unused-parameter)
target_link_libraries(hdc PRIVATE uv_a lz4 securec usb ssl crypto)
if(ANDROID)
    target_link_libraries(hdc PRIVATE log -static-libstdc++)
else()
    target_link_libraries(hdc PRIVATE pthread dl rt atomic)
endif()

# ---- hap-sign-tool (C++ port of hapsigner) ----
find_package(ZLIB REQUIRED)
add_library(cjson STATIC ${TP}/cjson/cJSON.c)
target_include_directories(cjson PUBLIC ${TP}/cjson)
add_library(minizip STATIC ${TP}/zlib/contrib/minizip/unzip.c ${TP}/zlib/contrib/minizip/ioapi.c)
target_include_directories(minizip PUBLIC ${TP}/zlib ${TP}/zlib/contrib/minizip)
target_compile_definitions(minizip PRIVATE IOAPI_NO_64 NOCRYPT)
target_link_libraries(minizip PUBLIC ZLIB::ZLIB)

set(SIGNER ${TP}/hapsigner/hapsigntool_cpp)
file(GLOB_RECURSE SIGNER_SRCS ${SIGNER}/*.cpp)
file(GLOB_RECURSE SIGNER_INC_FILES ${SIGNER}/*.h)
set(SIGNER_INCS "")
foreach(h ${SIGNER_INC_FILES})
    get_filename_component(d ${h} DIRECTORY)
    list(APPEND SIGNER_INCS ${d})
endforeach()
list(REMOVE_DUPLICATES SIGNER_INCS)

add_executable(hap-sign-tool ${SIGNER_SRCS} ${CMAKE_CURRENT_LIST_DIR}/signer_providers.c)
target_include_directories(hap-sign-tool PRIVATE ${SIGNER_INCS} ${OPENSSL_PREFIX}/include ${TP}/nlohmann/include)
set_source_files_properties(${SIGNER_SRCS} PROPERTIES
    COMPILE_OPTIONS "-include;${CMAKE_CURRENT_LIST_DIR}/signer_compat.h")
target_compile_options(hap-sign-tool PRIVATE -Wno-c++20-extensions)
target_link_libraries(hap-sign-tool PRIVATE securec cjson minizip ssl crypto)
if(ANDROID)
    target_link_libraries(hap-sign-tool PRIVATE log -static-libstdc++)
else()
    target_link_libraries(hap-sign-tool PRIVATE pthread dl)
endif()
