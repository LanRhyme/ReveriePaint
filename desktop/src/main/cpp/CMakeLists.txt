# SPDX-License-Identifier: GPL-3.0-or-later
cmake_minimum_required(VERSION 3.22)
project(ReverieDesktop LANGUAGES C CXX)

# PigmentMix.h uses GCC/Clang vector extensions. On Windows use LLVM-MinGW
# (clang++) or the ClangCL toolset, not the MSVC compiler.
if(NOT CMAKE_CXX_COMPILER_ID MATCHES "GNU|Clang")
    message(FATAL_ERROR "Reverie desktop requires GCC or Clang. Use LLVM-MinGW or ClangCL on Windows.")
endif()

# Default builds stay independent of Android and Qt. The optional build uses Krita layers and paintops.
add_library(reverie_desktop SHARED
    DesktopRaster.cpp
    DesktopTimeline.cpp
    DesktopMotion.cpp
    DesktopMotionProjection.cpp
    DesktopTimelineBatch.cpp
    DesktopTimelinePaint.cpp
    DesktopTimelineMedia.cpp
    DesktopStoryboard.cpp
    DesktopTimelineCels.cpp
    DesktopPortableInbetween.cpp
    DesktopLayerComps.cpp
    DesktopLayerTree.cpp
    DesktopLayerStroke.cpp
    DesktopPanelPaint.cpp
    DesktopPanels.cpp
    DesktopKrita.cpp
    DesktopStroke.cpp
    DesktopVectorInk.cpp
    DesktopSmudge.cpp
    DesktopShape.cpp
    DesktopStamp.cpp
    DesktopSketch.cpp
    DesktopCurveBrush.cpp
    DesktopWetStamp.cpp
    DesktopStampColor.cpp
    DesktopBrushSurface.cpp
    DesktopGradient.cpp
    DesktopLiquify.cpp
    DesktopEdits.cpp
    DesktopTone.cpp
    DesktopPixelFilter.cpp
    DesktopTransform.cpp
    DesktopResize.cpp
    DesktopSelection.cpp
    DesktopStoredSelection.cpp
    DesktopSelectionTools.cpp
    DesktopFill.cpp
    DesktopEncloseFill.cpp
    DesktopComposite.cpp
    ../../../../app/src/main/cpp/ReverieCoreMixingPalette.cpp
    reverie_jni_desktop.cpp
    reverie_jni_audio.cpp
    reverie_jni_files.cpp
    reverie_jni_mixing.cpp
    reverie_jni_tablet.cpp
    reverie_jni_touch.cpp
)
if(KRITA_BUILD)
    include(KritaRuntime.cmake)
else()
    find_package(Threads REQUIRED)
    target_link_libraries(reverie_desktop PRIVATE Threads::Threads)
    target_sources(reverie_desktop PRIVATE
        DesktopPortableBlend.cpp
        DesktopPortableBlur.cpp
        DesktopPortableFilters.cpp
        DesktopPortableFlood.cpp
        DesktopPortableSampling.cpp
    )
endif()
# The same vendored lossless encoder as Android. No host libwebp dependency or public codec ABI.
set(webp_root "${CMAKE_CURRENT_LIST_DIR}/../../../../third_party/libwebp-src")
file(GLOB webp_sources CONFIGURE_DEPENDS
    "${webp_root}/src/enc/*.c" "${webp_root}/src/dsp/*.c"
    "${webp_root}/src/utils/*.c" "${webp_root}/sharpyuv/*.c")
add_library(desktop_webp STATIC ${webp_sources})
target_include_directories(desktop_webp PUBLIC "${webp_root}/src" PRIVATE "${webp_root}")
target_compile_definitions(desktop_webp PRIVATE WEBP_EXTERN=extern)
set_target_properties(desktop_webp PROPERTIES POSITION_INDEPENDENT_CODE YES C_VISIBILITY_PRESET hidden)
target_link_libraries(reverie_desktop PRIVATE desktop_webp)

target_compile_features(reverie_desktop PRIVATE cxx_std_17)
set_target_properties(reverie_desktop PROPERTIES CXX_VISIBILITY_PRESET hidden VISIBILITY_INLINES_HIDDEN YES)
if(MSVC)
    set_property(TARGET reverie_desktop desktop_webp PROPERTY MSVC_RUNTIME_LIBRARY "MultiThreaded$<$<CONFIG:Debug>:Debug>")
else()
    target_compile_options(reverie_desktop PRIVATE -Wall -Wextra)
endif()
if(WIN32)
    target_sources(reverie_desktop PRIVATE DesktopTabletWindows.cpp DesktopTouchWindows.cpp)
    set_target_properties(reverie_desktop PROPERTIES PREFIX "")
    if(MINGW)
        # Keep libc++, libunwind and MinGW runtime archives inside the DLL.
        # Omit wall-clock timestamps from PE headers and debug records for reproducible packages.
        target_link_options(reverie_desktop PRIVATE -static "LINKER:--no-insert-timestamp")
    endif()
elseif(CMAKE_SYSTEM_NAME STREQUAL "Linux")
    target_sources(reverie_desktop PRIVATE DesktopTabletLinux.cpp DesktopTouchLinux.cpp)
    target_link_libraries(reverie_desktop PRIVATE ${CMAKE_DL_LIBS})
    target_link_options(reverie_desktop PRIVATE "LINKER:--no-undefined")
endif()

# Only the JNI headers are needed. Linux JDK headers are also suitable for win64
# cross builds (64-bit target uses a uniform calling convention).
if(NOT JAVA_HOME)
    set(JAVA_HOME "$ENV{JAVA_HOME}")
endif()
if(NOT EXISTS "${JAVA_HOME}/include/jni.h")
    message(FATAL_ERROR "Set JAVA_HOME to a JDK 17 installation with JNI headers")
endif()
if(EXISTS "${JAVA_HOME}/include/win32/jni_md.h")
    set(jni_md win32)
else()
    set(jni_md linux)
    if(WIN32)
        if(NOT CMAKE_SIZEOF_VOID_P EQUAL 8)
            message(FATAL_ERROR "Cross-building with Linux JNI headers requires a 64-bit Windows target")
        endif()
        target_compile_definitions(reverie_desktop PRIVATE REVERIE_WIN64_CROSS)
    endif()
endif()
target_include_directories(reverie_desktop PRIVATE
    "${JAVA_HOME}/include"
    "${JAVA_HOME}/include/${jni_md}"
    "${CMAKE_CURRENT_LIST_DIR}/../../../../app/src/main/cpp"
)

if(WIN32)
    enable_language(RC)
    add_executable(ReveriePaint WIN32 ../launcher/Windows.cpp ../launcher/Windows.rc)
    target_include_directories(ReveriePaint PRIVATE "${CMAKE_CURRENT_LIST_DIR}/../../../../art")
    target_compile_features(ReveriePaint PRIVATE cxx_std_17)
    target_compile_definitions(ReveriePaint PRIVATE UNICODE _UNICODE)
    if(MINGW)
        target_link_options(ReveriePaint PRIVATE -municode -static "LINKER:--no-insert-timestamp")
    elseif(MSVC)
        set_property(TARGET ReveriePaint PROPERTY MSVC_RUNTIME_LIBRARY "MultiThreaded$<$<CONFIG:Debug>:Debug>")
    endif()
endif()
