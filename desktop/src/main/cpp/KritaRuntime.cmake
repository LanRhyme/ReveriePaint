# SPDX-License-Identifier: GPL-3.0-or-later
# The generated export headers and shared objects must come from the same desktop build.
if(NOT CMAKE_SYSTEM_NAME STREQUAL "Linux" OR NOT EXISTS "${KRITA_BUILD}/CMakeCache.txt")
    message(FATAL_ERROR "KRITA_BUILD must point to a configured Linux Krita build directory")
endif()
file(STRINGS "${KRITA_BUILD}/CMakeCache.txt" source REGEX "^CMAKE_HOME_DIRECTORY:INTERNAL=")
string(REGEX REPLACE "^CMAKE_HOME_DIRECTORY:INTERNAL=" "" source "${source}")
find_package(Eigen3 REQUIRED)
find_package(Imath REQUIRED)
find_package(Qt6 REQUIRED COMPONENTS Core Gui Xml)
find_package(KF6I18n REQUIRED)
find_package(KF6Config REQUIRED)
find_package(KF6CoreAddons REQUIRED)
target_compile_definitions(reverie_desktop PRIVATE REVERIE_KRITA)
target_compile_options(reverie_desktop PRIVATE -fno-operator-names)
target_sources(reverie_desktop PRIVATE DesktopKritaColor.cpp DesktopKritaDocument.cpp DesktopKritaPresets.cpp
    ../../../../app/src/main/cpp/ReverieBrushResourcePool.cpp)
target_include_directories(reverie_desktop SYSTEM PRIVATE "${KRITA_BUILD}" "${source}/libs"
    "${source}/plugins/paintops/libpaintop" "${KRITA_BUILD}/plugins/paintops/libpaintop")
foreach(dir image/filter image/processing image/commands koplugin psdutils pigment/resources pigment/compositeops
        image image/brushengine global pigment brush resources command flake odf store version widgets)
    target_include_directories(reverie_desktop SYSTEM PRIVATE "${source}/libs/${dir}" "${KRITA_BUILD}/libs/${dir}")
endforeach()
set_source_files_properties(DesktopKritaColor.cpp PROPERTIES COMPILE_OPTIONS "-O1")
target_link_libraries(reverie_desktop PRIVATE Eigen3::Eigen Imath::Imath Qt6::Core Qt6::Gui Qt6::Xml
    KF6::I18n KF6::ConfigCore KF6::CoreAddons)
foreach(lib plugin image global pigment resources libbrush libpaintop)
    target_link_libraries(reverie_desktop PRIVATE "${KRITA_BUILD}/bin/libkrita${lib}.so")
endforeach()
set_target_properties(reverie_desktop PROPERTIES BUILD_WITH_INSTALL_RPATH ON INSTALL_RPATH "$ORIGIN")
