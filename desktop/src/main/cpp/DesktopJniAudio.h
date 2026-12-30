// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once

#include "DesktopRaster.h"
#include <jni.h>

namespace reverie::desktop {
// Like other drawing calls, only used on the serial engine thread.
DesktopRaster &desktopEngine();
bool readAudioAssets(JNIEnv *env, jstring manifest, jintArray retained, jobjectArray added,
                     std::shared_ptr<TimelineAudio> &out);
} // namespace reverie::desktop
