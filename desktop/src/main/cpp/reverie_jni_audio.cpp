// SPDX-License-Identifier: GPL-3.0-or-later
#ifdef REVERIE_WIN64_CROSS
#define JNIEXPORT __declspec(dllexport)
#endif
#include "DesktopJniAudio.h"

#include <algorithm>

namespace reverie::desktop {
namespace {
// Match the document-core budget before allocating any array on either side of JNI.
constexpr int MaxAudioClips = 16;
constexpr int MaxManifestLength = 16384;
constexpr int MaxSourceBytes = 32 * 1024 * 1024;
constexpr int MaxAudioBytes = 64 * 1024 * 1024;

const TimelineAudio *currentAudio()
{
    const auto &a = desktopEngine().document().animation;
    return a ? a->audio.get() : nullptr;
}
} // namespace

// Installation uploads the whole set. Edits select retained slots in their
// original order and upload only the new asset when importing a clip.
bool readAudioAssets(JNIEnv *env, jstring manifest, jintArray retained, jobjectArray added,
                     std::shared_ptr<TimelineAudio> &out)
{
    if (!added) return false;
    const int count = env->GetArrayLength(added);
    const int keep = retained ? env->GetArrayLength(retained) : 0;
    if (count > MaxAudioClips || keep > MaxAudioClips - count) return false;
    if (!keep && !count) return !manifest;
    const int length = manifest ? env->GetStringLength(manifest) : 0;
    if (length < 1 || length > MaxManifestLength) return false;
    std::vector<jchar> text(length);
    env->GetStringRegion(manifest, 0, length, text.data());
    if (env->ExceptionCheck() || std::count(text.begin(), text.end(), '\n') != keep + count - 1) return false;
    auto result = std::make_shared<TimelineAudio>();
    result->manifest = std::make_shared<const std::u16string>(text.begin(), text.end());
    int remaining = MaxAudioBytes;
    if (keep) {
        const auto *previous = currentAudio();
        if (!previous) return false;
        jint slots[MaxAudioClips];
        env->GetIntArrayRegion(retained, 0, keep, slots);
        if (env->ExceptionCheck()) return false;
        int last = -1;
        for (int i = 0; i < keep; ++i) {
            const int index = slots[i];
            if (index <= last || index >= int(previous->sources.size())) return false;
            const auto &source = previous->sources[index];
            remaining -= int(source->size());
            result->sources.push_back(source);
            last = index;
        }
    }
    for (int i = 0; i < count; ++i) {
        auto bytes = static_cast<jbyteArray>(env->GetObjectArrayElement(added, i));
        if (!bytes) return false;
        const int size = env->GetArrayLength(bytes);
        if (size < 1 || size > MaxSourceBytes || size > remaining) return false;
        remaining -= size;
        auto source = std::make_shared<std::vector<uint8_t>>(size);
        env->GetByteArrayRegion(bytes, 0, size, reinterpret_cast<jbyte *>(source->data()));
        env->DeleteLocalRef(bytes);
        if (env->ExceptionCheck()) return false;
        result->sources.push_back(std::move(source));
    }
    out = std::move(result);
    return true;
}
} // namespace reverie::desktop

using namespace reverie::desktop;
#define BRIDGE(name) JNICALL Java_com_reverie_paint_desktop_core_ReverieCoreBridge_##name

extern "C" {

JNIEXPORT jboolean BRIDGE(writeTimelineAudio)(JNIEnv *env, jobject, jlong revision, jstring manifest,
                                             jintArray retained, jobjectArray added)
{
    try {
        auto &core = desktopEngine();
        if (!retained || !added || env->GetArrayLength(added) > 1 ||
            core.document().revision != revision) return JNI_FALSE;
        std::shared_ptr<TimelineAudio> audio;
        if (!readAudioAssets(env, manifest, retained, added, audio)) return JNI_FALSE;
        return core.setTimelineAudio(revision, std::move(audio)) ? JNI_TRUE : JNI_FALSE;
    } catch (...) {
        return JNI_FALSE;
    }
}

JNIEXPORT jstring BRIDGE(readAudioManifest)(JNIEnv *env, jobject, jlong stamp)
{
    const auto *audio = currentAudio();
    if (!audio || audio->revision != stamp) return nullptr;
    const auto &text = *audio->manifest;
    return env->NewString(reinterpret_cast<const jchar *>(text.data()), jsize(text.size()));
}

JNIEXPORT jbyteArray BRIDGE(readAudioSource)(JNIEnv *env, jobject, jlong stamp, jint index)
{
    const auto *audio = currentAudio();
    if (!audio || audio->revision != stamp || index < 0 || index >= int(audio->sources.size())) return nullptr;
    const auto &source = *audio->sources[index];
    const auto size = jsize(source.size());
    auto result = env->NewByteArray(size);
    if (!result) return nullptr;
    env->SetByteArrayRegion(result, 0, size, reinterpret_cast<const jbyte *>(source.data()));
    return env->ExceptionCheck() ? nullptr : result;
}

} // extern "C"
