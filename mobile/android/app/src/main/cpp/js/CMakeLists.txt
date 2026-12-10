# Desktop's QuickJS and provider host, built for Android and for
# host unit tests. Configured on its own, this also builds the host qjsc.

cmake_minimum_required(VERSION 3.22.1)
project(orchard_js LANGUAGES C CXX)

get_filename_component(ORCHARD_ROOT "${CMAKE_CURRENT_SOURCE_DIR}/../../../../../../.." ABSOLUTE)
set(QUICKJS_DIR "${ORCHARD_ROOT}/third_party/quickjs")

set(engine_sources
    "${QUICKJS_DIR}/quickjs.c"
    "${QUICKJS_DIR}/dtoa.c"
    "${QUICKJS_DIR}/libregexp.c"
    "${QUICKJS_DIR}/libunicode.c"
)
if(NOT ANDROID)
    set(QJS_BUILD_LIBC OFF CACHE BOOL "" FORCE)
    set(CMAKE_POSITION_INDEPENDENT_CODE ON)
    add_subdirectory("${QUICKJS_DIR}" quickjs EXCLUDE_FROM_ALL)
    set(engine_sources "")
    set_target_properties(qjsc PROPERTIES
        RUNTIME_OUTPUT_DIRECTORY "${CMAKE_BINARY_DIR}/quickjs"
        RUNTIME_OUTPUT_DIRECTORY_RELEASE "${CMAKE_BINARY_DIR}/quickjs")
endif()

add_library(orchard_js SHARED
    ${engine_sources}
    "${ORCHARD_ROOT}/core/native/provider_host/provider_host.cpp"
    "${ORCHARD_ROOT}/core/native/provider_host/provider_host_media.cpp"
    provider_jni.cpp
)
set_target_properties(orchard_js PROPERTIES C_STANDARD 11 CXX_STANDARD 17 CXX_STANDARD_REQUIRED ON)
target_include_directories(orchard_js PRIVATE "${QUICKJS_DIR}" "${ORCHARD_ROOT}/core/native")
target_compile_definitions(orchard_js PRIVATE _GNU_SOURCE QUICKJS_NG_BUILD)
# An -O0 interpreter makes every debug-build transition feel like vinyl at 16 rpm.
if(MSVC)
    target_compile_options(orchard_js PRIVATE /utf-8)
else()
    target_compile_options(orchard_js PRIVATE -O2 -fvisibility=hidden
        $<$<COMPILE_LANGUAGE:C>:-funsigned-char -w>)
    target_link_libraries(orchard_js PRIVATE m)
endif()
add_subdirectory("${ORCHARD_ROOT}/core/native/youtube_extractor" youtube_extractor)
target_link_libraries(orchard_js PRIVATE orchard_youtube_extractor)

if(ANDROID)
    target_link_libraries(orchard_js PRIVATE log)
else()
    find_package(JNI REQUIRED)
    target_include_directories(orchard_js PRIVATE ${JNI_INCLUDE_DIRS})
    find_package(Threads REQUIRED)
    target_link_libraries(orchard_js PRIVATE qjs Threads::Threads)
    add_custom_target(orchard_host_tools DEPENDS orchard_js qjsc)
    set_target_properties(orchard_js PROPERTIES
        RUNTIME_OUTPUT_DIRECTORY "${CMAKE_BINARY_DIR}"
        RUNTIME_OUTPUT_DIRECTORY_RELEASE "${CMAKE_BINARY_DIR}")
endif()
