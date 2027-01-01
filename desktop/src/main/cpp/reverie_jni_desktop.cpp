// SPDX-License-Identifier: GPL-3.0-or-later
#ifdef REVERIE_WIN64_CROSS
#define JNIEXPORT __declspec(dllexport)
#endif
#include <jni.h>

#include "DesktopRaster.h"
#include "DesktopBrushPreview.h"
#include "DesktopPanels.h"
#include "DesktopJniAudio.h"
#include "DesktopJniInk.h"
#include <webp/encode.h>
#include <algorithm>
#include <cstring>
#include <optional>

using namespace reverie::desktop;

namespace {
// Release document resources explicitly on the engine thread. Static destructors
// would run on the VM thread after Krita destroys its tile store (also on SIGTERM).
#ifdef REVERIE_KRITA
DesktopRaster &g_core = *new DesktopRaster;
#else
DesktopRaster g_core;
#endif
constexpr int Visible = 1 << 8;
constexpr int Locked = 1 << 9;
constexpr int AlphaLocked = 1 << 10;
constexpr int BlendShift = 11;
constexpr int KindShift = 16;
constexpr int DepthShift = 20;
constexpr int AlphaShift = 25;
constexpr int Mask = 1 << 27;
constexpr int MaskEnabled = 1 << 28;
constexpr int MaskSelected = 1 << 29;
constexpr int Reference = 1 << 30;
constexpr jlong Background = jlong(1) << 31;
constexpr int LabelShift = 32;
constexpr jlong MaskLocked = jlong(1) << 36; // Four bits for color labels 0..8.
constexpr jlong HasText = jlong(1) << 37; // Output only. uploadLayerTree derives it from each JSON string.
constexpr jlong MaskDefaultBlack = jlong(1) << 38;
// Store 255 - opacity so a legacy zero field decodes as a fully opaque mask node.
constexpr int MaskTransparencyShift = 39;
constexpr jlong MaskTransparency = jlong(255) << MaskTransparencyShift;
constexpr jlong PassThrough = jlong(1) << 47;
constexpr jlong HasPanel = jlong(1) << 48; // Output only. The JSON payload belongs to a group.
constexpr jlong MaskAttributes = MaskLocked | MaskDefaultBlack | MaskTransparency;
static_assert(int(BlendMode::Count) <= (1 << (KindShift - BlendShift)));
static_assert(MaxDepth < (1 << (AlphaShift - DepthShift)));
static_assert(sizeof(jint) == sizeof(Pixel) && sizeof(jlong) == 8);

// Edits prepare their data before committing. Report any native exception
// as a failed operation without unwinding through the JVM or terminating it.
template<class Work>
jboolean edit(Work work) noexcept
{
    try {
        return work() ? JNI_TRUE : JNI_FALSE;
    } catch (...) {
        return JNI_FALSE;
    }
}

bool readLasso(JNIEnv *env, jintArray xy, std::vector<int32_t> &points)
{
    const int size = xy ? env->GetArrayLength(xy) : 0;
    if (size < 6 || size % 2 || size > MaxLassoPoints * 2) return false;
    points.resize(size);
    env->GetIntArrayRegion(xy, 0, size, reinterpret_cast<jint *>(points.data()));
    return !env->ExceptionCheck();
}

bool readTimelineCycles(JNIEnv *env, jintArray data, TimelineCycles &cycles)
{
    if (!data) return false;
    const int length = env->GetArrayLength(data);
    if (length % 3 || length > 3 * MaxTimelineCycles) return false;
    if (!length) return true;
    jint values[3 * MaxTimelineCycles];
    env->GetIntArrayRegion(data, 0, length, values);
    if (env->ExceptionCheck()) return false;
    cycles.reserve(length / 3);
    for (int i = 0; i < length; i += 3) {
        cycles.push_back({int(values[i]), int(values[i + 1]), int(values[i + 2])});
    }
    return true;
}

// Keep the native timeline snapshot contiguous. Kotlin uses Float.toBits/fromBits for the camera fields.
static_assert(sizeof(float) == sizeof(jint));
jint cameraBits(float value)
{
    jint bits;
    std::memcpy(&bits, &value, sizeof(bits));
    return bits;
}

float cameraFloat(jint bits)
{
    float value;
    std::memcpy(&value, &bits, sizeof(value));
    return value;
}

bool readCameraKeys(JNIEnv *env, jintArray data, TimelineCamera &camera)
{
    if (!data) return false;
    const int length = env->GetArrayLength(data);
    if (length % 5 || length > 5 * MaxCameraKeys) return false;
    if (!length) return true;
    jint input[5 * MaxCameraKeys];
    env->GetIntArrayRegion(data, 0, length, input);
    if (env->ExceptionCheck()) return false;
    camera.reserve(length / 5);
    for (int i = 0; i < length; i += 5) {
        camera.push_back({
            input[i], cameraFloat(input[i + 1]), cameraFloat(input[i + 2]),
            cameraFloat(input[i + 3]), cameraFloat(input[i + 4])
        });
    }
    return true;
}

bool readMotion(JNIEnv *env, jbyteArray data, TimelineMotion &motion)
{
    if (!data) return false;
    const auto count = env->GetArrayLength(data);
    if (count < 0 || count > MaxMotionBytes) return false;
    if (!count) return true; // Explicit deletion or a preview without an override.
    motion.bytes.resize(count);
    env->GetByteArrayRegion(data, 0, count, reinterpret_cast<jbyte *>(motion.bytes.data()));
    return !env->ExceptionCheck();
}

int readLayerIndices(JNIEnv *env, jintArray indices, int *rows)
{
    if (!indices) return -1;
    const int count = env->GetArrayLength(indices);
    if (count > MaxLayers) return -1;
    // Windows JNI headers can use long for jint. The engine takes native int arrays.
    jint values[MaxLayers];
    if (count) env->GetIntArrayRegion(indices, 0, count, values);
    if (env->ExceptionCheck()) return -1;
    std::copy_n(values, count, rows);
    return count;
}

bool readTransformBounds(JNIEnv *env, jintArray bounds, reverie::DirtyRect &rect)
{
    if (!bounds || env->GetArrayLength(bounds) != 4) return false;
    jint values[4];
    env->GetIntArrayRegion(bounds, 0, 4, values);
    if (env->ExceptionCheck()) return false;
    rect = {values[0], values[1], values[2], values[3]};
    return true;
}

template<size_t N>
bool readTransformPoints(JNIEnv *env, jfloatArray points, std::optional<std::array<float, N>> &out)
{
    if (!points) return true;
    if (env->GetArrayLength(points) != jsize(N)) return false;
    env->GetFloatArrayRegion(points, 0, jsize(N), out.emplace().data());
    return !env->ExceptionCheck();
}

bool readPuppet(JNIEnv *env, jfloatArray data, LayerTransform &out)
{
    if (!data) return true;
    const int length = env->GetArrayLength(data);
    if (length < 1 || length > MaxPuppetFloats || (length - 1) % 7) return false;
    return edit([&] {
        out.puppet.resize(length);
        env->GetFloatArrayRegion(data, 0, length, out.puppet.data());
        return !env->ExceptionCheck();
    });
}

bool writePuppet(JNIEnv *env, jobjectArray result, const std::vector<float> &geometry)
{
    const auto count = jsize(geometry.size());
    auto array = env->NewFloatArray(count);
    if (!array) return false;
    env->SetFloatArrayRegion(array, 0, count, geometry.data());
    if (!env->ExceptionCheck()) env->SetObjectArrayElement(result, 0, array);
    env->DeleteLocalRef(array);
    return !env->ExceptionCheck();
}

bool readMapping(JNIEnv *env, jintArray data, Mapping &out)
{
    if (!data) return true;
    const int length = env->GetArrayLength(data);
    if (length <= MappingLevels || length > MappingLevels + MaxControls) return false;
    auto packet = std::make_shared<std::vector<Pixel>>(length);
    env->GetIntArrayRegion(data, 0, length, reinterpret_cast<jint *>(packet->data()));
    if (env->ExceptionCheck()) return false;
    out = std::move(packet);
    return true;
}

template<int Limit = MaxNameLength>
bool readName(JNIEnv *env, jstring name, std::u16string &out)
{
    if (!name) return false;
    const jsize count = env->GetStringLength(name);
    if (count > Limit) return false;
    jchar value[Limit];
    env->GetStringRegion(name, 0, count, value);
    if (env->ExceptionCheck()) return false;
    out.assign(value, value + count);
    return true;
}

// Text payloads can be much larger than names. Never reserve their maximum on the JVM thread stack.
bool readLongText(JNIEnv *env, jstring string, std::shared_ptr<const std::u16string> &out, int limit)
{
    if (!string) return false;
    const int length = env->GetStringLength(string);
    if (length > limit) return false;
    if (!length) {
        out.reset();
        return true;
    }
    std::vector<jchar> data(length);
    env->GetStringRegion(string, 0, length, data.data());
    if (env->ExceptionCheck()) return false;
    out = std::make_shared<const std::u16string>(data.begin(), data.end());
    return true;
}

bool readTextJson(JNIEnv *env, jstring string, TextJson &out)
{
    return readLongText(env, string, out, MaxTextLength);
}

bool readStoryboard(JNIEnv *env, jintArray data, jstring text, std::shared_ptr<TimelineStoryboard> &out, int &row)
{
    if (!data) return !text;
    const int length = env->GetArrayLength(data);
    if (length < 4 || length > MaxStoryboardCues * 2 + 4) return false;
    std::vector<jint> values(length);
    env->GetIntArrayRegion(data, 0, length, values.data());
    if (env->ExceptionCheck() || (values[2] != 0 && values[2] != 1)) return false;
    out = std::make_shared<TimelineStoryboard>();
    row = values[0];
    out->fps = values[1];
    out->single = values[2] == 1;
    out->count = values[3];
    auto &times = out->single ? out->times : out->legacyRanges;
    times.assign(values.begin() + 4, values.end());
    return readLongText(env, text, out->script, MaxStoryboardText) && out->valid();
}

bool readShortString(JNIEnv *env, jobjectArray strings, int slot, std::u16string &out)
{
    auto value = static_cast<jstring>(env->GetObjectArrayElement(strings, slot));
    if (!value) return false;
    const bool ok = readName(env, value, out);
    env->DeleteLocalRef(value);
    return ok;
}

bool readLayerComp(JNIEnv *env, jintArray data, std::vector<LayerCompState> &states)
{
    if (!data) return false;
    const int count = env->GetArrayLength(data);
    if (count <= 0 || count > MaxLayers) return false;
    jint attrs[MaxLayers];
    env->GetIntArrayRegion(data, 0, count, attrs);
    if (env->ExceptionCheck()) return false;
    states.reserve(count);
    // Comp packets reuse the layer flags, with the unused kind/depth bits carrying mask opacity.
    constexpr int maskOpacityShift = 16;
    constexpr int maskProps = MaskEnabled | (255 << maskOpacityShift);
    for (int i = 0; i < count; ++i) {
        const int value = attrs[i];
        if (value & ~(255 | Visible | (31 << BlendShift) | Mask | maskProps)) return false;
        if (!(value & Mask) && (value & maskProps)) return false;
        states.push_back({bool(value & Visible), value & 255, BlendMode((value >> BlendShift) & 31),
                          bool(value & MaskEnabled), (value & Mask) ? (value >> maskOpacityShift) & 255 : -1});
    }
    return true;
}

bool readLayerText(JNIEnv *env, jobjectArray strings, int index, TextJson &out, int limit = MaxTextLength)
{
    auto value = static_cast<jstring>(env->GetObjectArrayElement(strings, index));
    if (!value) return false;
    const bool ok = readLongText(env, value, out, limit);
    env->DeleteLocalRef(value);
    return ok;
}

bool readTextLayers(JNIEnv *env, jobjectArray strings, std::vector<TextJson> &out, int limit = MaxTextLength)
{
    if (!strings) return false;
    const int length = env->GetArrayLength(strings);
    if (length && length != int(g_core.document().layers.size())) return false;
    out.resize(length);
    for (int i = 0; i < length; ++i) if (!readLayerText(env, strings, i, out[i], limit)) return false;
    return true;
}

// One bounded transfer for an entire panel edit. Names start with root, fill, content, border.
// Records start with page defaults. Each contour carries two point counts and two straight ARGBs.
bool readPanelChange(JNIEnv *env, jobjectArray names, jobjectArray records, jintArray groupInfo,
                     jintArray styles, jfloatArray coordinates, PanelChange &out)
{
    if (!names || !records || !groupInfo || !styles || !coordinates) return false;
    const int groups = env->GetArrayLength(records) - 1;
    const int fields = env->GetArrayLength(styles);
    const int size = env->GetArrayLength(coordinates);
    if (groups < 1 || groups > MaxLayers / 5 || env->GetArrayLength(names) != groups + 4 ||
        env->GetArrayLength(groupInfo) != groups * 2 || fields < groups * 4 ||
        fields > MaxPanelContours * 4 || fields % 4 || size < 6 || size > MaxPanelPoints * fields) return false;
    if (!readShortString(env, names, 0, out.rootName) || !readShortString(env, names, 1, out.fillName) ||
        !readShortString(env, names, 2, out.contentName) || !readShortString(env, names, 3, out.borderName) ||
        !readLayerText(env, records, 0, out.defaults, MaxPanelLength)) return false;
    std::vector<jint> info(groups * 2), attributes(fields);
    std::vector<jfloat> xy(size);
    env->GetIntArrayRegion(groupInfo, 0, groups * 2, info.data());
    if (env->ExceptionCheck()) return false;
    env->GetIntArrayRegion(styles, 0, fields, attributes.data());
    if (env->ExceptionCheck()) return false;
    env->GetFloatArrayRegion(coordinates, 0, size, xy.data());
    if (env->ExceptionCheck()) return false;
    int column = 0, offset = 0;
    auto ring = [&](std::vector<float> &points, int count) {
        if (count < 3 || count > MaxPanelPoints || size - offset < count * 2) return false;
        points.assign(xy.begin() + offset, xy.begin() + offset + count * 2);
        offset += count * 2;
        return true;
    };
    out.groups.resize(groups);
    for (int i = 0; i < groups; ++i) {
        auto &group = out.groups[i];
        const int count = info[2 * i], crop = info[2 * i + 1];
        if (count < 1 || count > (fields - column) / 4 || (crop != 0 && crop != 1) ||
            !readShortString(env, names, 4 + i, group.name) ||
            !readLayerText(env, records, 1 + i, group.metadata, MaxPanelLength)) return false;
        group.crop = crop != 0;
        group.contours.resize(count);
        for (auto &contour : group.contours) {
            if (!ring(contour.outer, attributes[column]) ||
                (attributes[column + 1] && !ring(contour.inner, attributes[column + 1]))) return false;
            contour.fill = Pixel(attributes[column + 2]);
            contour.border = Pixel(attributes[column + 3]);
            column += 4;
        }
    }
    return column == fields && offset == size;
}

template <class F>
jboolean mapPage(JNIEnv *env, jlong revision, jobjectArray groups, F &&apply)
{
    return edit([&] {
        std::vector<PanelJson> panels;
        if (g_core.document().revision != revision || !readTextLayers(env, groups, panels, MaxPanelLength)) {
            return false;
        }
        return apply(panels);
    });
}

template <class F>
jboolean mapPage(JNIEnv *env, jlong revision, jobjectArray groups, jobjectArray blocks, jintArray totals, F &&apply)
{
    return mapPage(env, revision, groups, [&](const auto &panels) {
        PageInk inks;
        if (!readPageInk(env, blocks, totals, g_core.document(), inks)) return false;
        return apply(panels, inks);
    });
}

bool importSelections(JNIEnv *env, jobjectArray labels, jobjectArray masks, Document &next)
{
    if (!labels || !masks) return false;
    const int count = env->GetArrayLength(masks);
    if (count > MaxStoredSelections || env->GetArrayLength(labels) != 2 * count) return false;
    if (!count) return true;
    if (!validDimensions(next.width, next.height, count)) return false;
    auto items = std::make_shared<StoredSelections>(count);
    const int size = next.width * next.height;
    std::vector<uint8_t> pixels(size);
    const auto read = [&](int index, std::u16string &out) {
        auto value = static_cast<jstring>(env->GetObjectArrayElement(labels, index));
        if (!value || !readName(env, value, out)) return false;
        env->DeleteLocalRef(value);
        return true;
    };
    for (int i = 0; i < count; ++i) {
        auto &item = (*items)[i];
        if (!read(2 * i, item.id) || !read(2 * i + 1, item.name)) return false;
        auto mask = static_cast<jbyteArray>(env->GetObjectArrayElement(masks, i));
        if (!mask || env->GetArrayLength(mask) != size) return false;
        env->GetByteArrayRegion(mask, 0, size, reinterpret_cast<jbyte *>(pixels.data()));
        env->DeleteLocalRef(mask);
        if (env->ExceptionCheck() || !item.importMask(next.width, next.height, pixels.data())) return false;
    }
    next.selections = std::move(items);
    return true;
}

int canvasSize()
{
    const auto &doc = g_core.document();
    return doc.width * doc.height;
}

bool validBuffer(JNIEnv *env, jarray array, int length)
{
    return length > 0 && array && env->GetArrayLength(array) >= length;
}

bool readTilts(JNIEnv *env, jfloatArray input, int count, PenTilt *out)
{
    if (!input || count == 0) return true;
    if (count < 0 || count > MaxBatch || !validBuffer(env, input, count * 2)) return false;
    // Existing callers pass only tilt pairs. StrokeTilts appends the barrel axis
    // after the full reusable buffer so that partial batches keep the same offsets.
    const bool turns = env->GetArrayLength(input) >= MaxBatch * 3;
    jfloat axes[MaxBatch * 2], angles[MaxBatch];
    env->GetFloatArrayRegion(input, 0, count * 2, axes);
    if (env->ExceptionCheck()) return false;
    if (turns) {
        env->GetFloatArrayRegion(input, MaxBatch * 2, count, angles);
        if (env->ExceptionCheck()) return false;
    }
    for (int i = 0; i < count; ++i) out[i] = {axes[2 * i], axes[2 * i + 1], turns ? angles[i] : 0.f};
    return true;
}

bool readStampTable(JNIEnv *env, jfloatArray values, jsize &offset, std::vector<float> &table)
{
    constexpr jsize count = DesktopRaster::StampCurves::Steps + 1;
    table.resize(count);
    env->GetFloatArrayRegion(values, offset, count, table.data());
    if (env->ExceptionCheck()) return false;
    for (float y : table) if (!(y >= 0 && y <= 1)) return false;
    offset += count;
    return true;
}

constexpr jsize MotionFields = 5;
constexpr jsize MotionLimit = int(StampMotionCurve::Targets) * int(StampMotionCurve::Sensors);

bool readStampMotion(JNIEnv *env, jfloatArray values, jsize offset, jsize size, DesktopRaster::StampCurves &curves)
{
    using Curve = StampMotionCurve;
    std::bitset<MotionLimit> seen;
    curves.motion.reserve(size);
    const auto integer = [](float v, int lo, int hi) { return v >= lo && v <= hi && int(v) == v; };
    for (jsize i = 0; i < size; ++i) {
        jfloat v[MotionFields];
        env->GetFloatArrayRegion(values, offset, MotionFields, v);
        if (env->ExceptionCheck() || !integer(v[0], 0, Curve::Targets - 1) ||
            !integer(v[1], 0, Curve::Sensors - 1) || !integer(v[2], 1, Curve::MaxSpan) ||
            !integer(v[3], 0, 1) || !(v[4] >= 0 && v[4] <= 1)) return false;
        offset += MotionFields;
        const int key = int(v[0]) * Curve::Sensors + int(v[1]);
        if (seen[key]) return false;
        seen.set(key);
        Curve curve{static_cast<Curve::Target>(int(v[0])), static_cast<Curve::Sensor>(int(v[1])),
                    int(v[2]), v[3] != 0, v[4], {}};
        if ((curve.sensor == Curve::Speed || curve.sensor == Curve::PerStroke) &&
            (curve.span != 1 || curve.repeat)) return false;
        if (curve.target == Curve::Rotation) {
            if ((curves.motionRotation || !curves.tables[DesktopRaster::StampCurves::TiltRotation].empty()) &&
                curves.rotationStrength != curve.strength) return false;
            curves.rotationStrength = curve.strength;
            curves.motionRotation = true;
        } else if (curve.strength != 1) return false;
        curves.motionFlow |= curve.target == Curve::Flow;
        curves.randomStroke |= curve.sensor == Curve::PerStroke;
        if (!readStampTable(env, values, offset, curve.table)) return false;
        curves.motion.push_back(std::move(curve));
    }
    return true;
}

bool readStampCurves(JNIEnv *env, jfloatArray values, jsize length, DesktopRaster::StampPressure &out)
{
    using Curves = DesktopRaster::StampCurves;
    constexpr jsize base = 19, wetFields = 7, normalFields = 6, sketchFields = 14, count = Curves::Steps + 1;
    constexpr jsize axisFields = 2;
    constexpr jsize motionSize = count + MotionFields;
    constexpr jsize hatchFields = 15, curveFields = 6;
    constexpr jsize maxLength = base + 1 + hatchFields + (Curves::Count - 6) * (count + axisFields) +
                                MotionLimit * motionSize;
    if (length < base || length > maxLength) return false;
    jfloat mask;
    env->GetFloatArrayRegion(values, base - 1, 1, &mask);
    // A float cannot represent every mask above 24 bits. Keep the original single word for older
    // packets. Bit 20 announces a second word containing the remaining high bits.
    constexpr int page = 20;
    constexpr int wide = 1 << page;
    static_assert(Curves::HatchingSettings == page && Curves::Count <= 32);
    if (env->ExceptionCheck() || !(mask >= 1 && mask < 2 * wide) || int(mask) != mask) return false;
    unsigned bits = unsigned(mask);
    if (bits >= wide) {
        if (length <= base) return false;
        jfloat high;
        env->GetFloatArrayRegion(values, base, 1, &high);
        constexpr int limit = 1 << (Curves::Count - page);
        if (env->ExceptionCheck() || !(high >= 1 && high < limit) || int(high) != high) return false;
        bits = (bits - wide) | (unsigned(high) << page);
    }
    std::bitset<Curves::Count> active{bits};
    const bool wet = active[Curves::SmudgeSettings];
    const bool moving = active[Curves::MotionSettings];
    const bool normal = active[Curves::TangentSettings];
    const bool sketch = active[Curves::SketchSettings];
    const bool hatch = active[Curves::HatchingSettings];
    const bool curve = active[Curves::CurveBrushSettings];
    if (int(normal) + int(wet) + int(sketch) + int(hatch) + int(curve) > 1) return false;
    if (!sketch && !curve && active[Curves::LineWidth]) return false;
    if (!sketch && (active[Curves::Density] || active[Curves::OffsetScale])) return false;
    if (!curve && active[Curves::CurvesOpacity]) return false;
    if (!hatch && (active[Curves::HatchAngle] || active[Curves::Separation] ||
                   active[Curves::Thickness] || active[Curves::Crosshatching])) return false;
    active.reset(Curves::SmudgeSettings);
    active.reset(Curves::MotionSettings);
    active.reset(Curves::TangentSettings);
    active.reset(Curves::SketchSettings);
    active.reset(Curves::HatchingSettings);
    active.reset(Curves::CurveBrushSettings);
    const jsize header = base + (wet ? wetFields : normal ? normalFields : sketch ? sketchFields :
                                 hatch ? 1 + hatchFields : curve ? 1 + curveFields : 0);
    const auto axes = (active >> Curves::TiltSize).count() - (active >> Curves::MotionSettings).count();
    const jsize tail = length - header - count * jsize(active.count()) - axisFields * jsize(axes);
    if (tail < 0 || tail % motionSize || (tail != 0) != moving || tail > MotionLimit * motionSize ||
        (active[Curves::Scatter] && !out.scatterPressure)) return false;
    if (wet) {
        if (out.composite == BlendMode::Erase) return false;
        jfloat v[wetFields];
        env->GetFloatArrayRegion(values, base, wetFields, v);
        if (env->ExceptionCheck()) return false;
        for (int i : {0, 4, 5, 6}) if (v[i] != 0 && v[i] != 1) return false;
        out.smudge = {true, v[0] != 0, v[1], v[2], v[3], v[4] != 0, v[5] != 0, v[6] != 0};
        if (!out.smudge.valid()) return false;
    } else if (active[Curves::SmudgeRate] || active[Curves::ColorRate] || active[Curves::SmudgeRadius]) {
        return false;
    }
    if (normal) {
        if (out.composite == BlendMode::Erase || out.color.active()) return false;
        jfloat v[normalFields];
        env->GetFloatArrayRegion(values, base, normalFields, v);
        if (env->ExceptionCheck()) return false;
        for (int i = 0; i < 4; ++i) if (!(v[i] >= 0 && v[i] <= (i ? 5 : 3)) || v[i] != int(v[i])) return false;
        out.tangent = {StampTangent::Direction(int(v[0])), int(v[1]), int(v[2]), int(v[3]), v[4], v[5]};
        if (!out.tangent.valid()) return false;
    }
    if (sketch) {
        if (out.color.active()) return false;
        jfloat v[sketchFields];
        env->GetFloatArrayRegion(values, base, sketchFields, v);
        if (env->ExceptionCheck() || !(v[0] >= 1 && v[0] <= 100) || int(v[0]) != v[0]) return false;
        for (int i = 3; i <= 10; ++i) if (v[i] != 0 && v[i] != 1) return false;
        out.sketch = {true, int(v[0]), v[1], v[2], v[3] != 0, v[4] != 0, v[5] != 0, v[6] != 0, v[7] != 0,
                      v[8] != 0, v[9] != 0, v[10] != 0, v[11], v[12], v[13]};
        if (!out.sketch.valid()) return false;
    }
    if (hatch) {
        if (out.color.active()) return false;
        jfloat v[hatchFields];
        env->GetFloatArrayRegion(values, base + 1, hatchFields, v);
        if (env->ExceptionCheck() || !(v[5] >= 0 && v[5] <= StampHatching::Moire) || int(v[5]) != v[5] ||
            !(v[6] >= 2 && v[6] <= 7) || int(v[6]) != v[6]) return false;
        for (int i = 7; i <= 10; ++i) if (v[i] != 0 && v[i] != 1) return false;
        for (int i = 0; i < 4; ++i) if (active[Curves::HatchAngle + i] && v[11 + i] < 0) return false;
        out.hatching = {true, v[0], v[1], v[2], v[3], v[4], StampHatching::Style(int(v[5])), int(v[6]),
                        v[7] != 0, v[8] != 0, v[9] != 0, v[10] != 0, v[11], v[12], v[13], v[14]};
        if (!out.hatching.valid()) return false;
    }
    if (curve) {
        if (out.color.active()) return false;
        jfloat v[curveFields];
        env->GetFloatArrayRegion(values, base + 1, curveFields, v);
        if (env->ExceptionCheck() || !(v[0] >= 2 && v[0] <= StampCurveBrush::MaxHistory) ||
            int(v[0]) != v[0]) return false;
        for (int i = 1; i <= 2; ++i) if (v[i] != 0 && v[i] != 1) return false;
        out.curveBrush = {true, int(v[0]), v[1] != 0, v[2] != 0, v[3], v[4], v[5]};
        if (!out.curveBrush.valid()) return false;
    }
    if (!active.any() && !moving) return true;
    return edit([&] {
        auto curves = std::make_shared<Curves>();
        curves->hasTilt = axes > 0;
        jsize offset = header;
        for (size_t i = 0; i < Curves::Count; ++i) {
            if (!active[i]) continue;
            if (i >= Curves::TiltSize && i < Curves::MotionSettings) {
                jfloat axis[axisFields];
                env->GetFloatArrayRegion(values, offset, axisFields, axis);
                if (env->ExceptionCheck() || !(axis[0] >= 0 && axis[0] <= Curves::Barrel) ||
                    int(axis[0]) != axis[0] || !(axis[1] >= 0 && axis[1] <= 1)) return false;
                const auto id = static_cast<Curves::Axis>(int(axis[0]));
                if (id != Curves::Barrel && (i == Curves::TiltRotation) != (id == Curves::Direction)) return false;
                curves->axes[i - Curves::TiltSize] = id;
                if (i == Curves::TiltRotation) curves->rotationStrength = axis[1];
                else if (axis[1] != 1) return false;
                offset += axisFields;
            }
            if (!readStampTable(env, values, offset, curves->tables[i])) return false;
        }
        if (moving && !readStampMotion(env, values, offset, tail / motionSize, *curves)) return false;
        out.curves = std::move(curves);
        return true;
    });
}

// Same order as stampVariationPacket(). Validate integers before narrowing any untrusted float.
bool readStampVariation(JNIEnv *env, jfloatArray values, DesktopRaster::StampPressure &out)
{
    if (!values) return true;
    constexpr jsize base = 11, withColor = 17, withComposite = 18;
    const auto size = env->GetArrayLength(values);
    if (!out.active() || (size != base && size != withColor && size < withComposite)) return false;
    jfloat v[withComposite];
    env->GetFloatArrayRegion(values, 0, std::min(size, withComposite), v);
    if (env->ExceptionCheck()) return false;
    if (!(v[6] >= 1.f && v[6] <= 16.f) || int(v[6]) != v[6]) return false;
    for (int i = 7; i <= 10; ++i) if (v[i] != 0.f && v[i] != 1.f) return false;
    out.roundnessMinimum = v[0];
    out.sizeJitter = v[1];
    out.angleJitter = v[2];
    out.roundnessJitter = v[3];
    out.opacityJitter = v[4];
    out.flowJitter = v[5];
    out.scatterCount = int(v[6]);
    out.scatterPressure = v[7] != 0;
    out.followDirection = v[8] != 0;
    out.flipXJitter = v[9] != 0;
    out.flipYJitter = v[10] != 0;
    if (size >= withColor) {
        if ((v[15] != 0 && v[15] != 1) || !(v[16] >= 0 && v[16] <= 0xffffff) ||
            uint32_t(v[16]) != v[16]) return false;
        out.color = {v[11], v[12], v[13], v[14], v[15] != 0, uint32_t(v[16])};
    }
    if (size >= withComposite) {
        if (!(v[17] >= 0 && v[17] < int(BlendMode::Count)) || int(v[17]) != v[17]) return false;
        if (size == withComposite && v[17] == 0) return false;
        out.composite = BlendMode(int(v[17]));
        if (size > withComposite && !readStampCurves(env, values, size, out)) return false;
    }
    return out.valid();
}

// Only the engine thread accesses this buffer. Both surfaces copy the tip before returning.
const uint8_t *readStampMask(JNIEnv *env, int width, int height, jbyteArray mask)
{
    if (!mask || width < 1 || width > MaxStampSide || height < 1 || height > MaxStampSide ||
        env->GetArrayLength(mask) != width * height) return nullptr;
    static jbyte input[MaxStampSide * MaxStampSide];
    env->GetByteArrayRegion(mask, 0, width * height, input);
    return env->ExceptionCheck() ? nullptr : reinterpret_cast<const uint8_t *>(input);
}

int readCopies(JNIEnv *env, jfloatArray copies, jfloat *matrices)
{
    if (!copies) return -1;
    const int length = env->GetArrayLength(copies);
    if (length > MaxStrokeCopies * 6 || length % 6) return -1;
    if (length) env->GetFloatArrayRegion(copies, 0, length, matrices);
    return env->ExceptionCheck() ? -1 : length / 6;
}

bool readTone(JNIEnv *env, jintArray table, jboolean luminance, jint opacity, ToneTable &tone)
{
    tone.opacity = opacity;
    tone.luminance = luminance;
    if (!tone.valid() || !table || env->GetArrayLength(table) != ToneTable::Levels) return false;
    env->GetIntArrayRegion(table, 0, ToneTable::Levels, reinterpret_cast<jint *>(tone.entries));
    return !env->ExceptionCheck();
}

bool readBrushPreview(JNIEnv *env, jfloatArray input, DesktopRaster::PresetSettings &settings,
                      BrushPreviewPressure &pressure)
{
    if (!input) return false;
    const auto length = env->GetArrayLength(input);
    const jsize base = jsize(settings.size()), count = BrushPreviewPressure::Steps + 1;
    if (length != base && length != base + count) return false;
    env->GetFloatArrayRegion(input, 0, base, settings.data());
    if (env->ExceptionCheck()) return false;
    if (length == base) return true;
    env->GetFloatArrayRegion(input, base, count, pressure.levels);
    if (env->ExceptionCheck()) return false;
    for (float value : pressure.levels) if (!(value >= 0 && value <= 1)) return false;
    pressure.enabled = true;
    return true;
}

template<class Render>
jbyteArray renderBrushPreview(JNIEnv *env, Render render)
{
    std::vector<uint8_t> frame;
    if (!edit([&] { return render(frame); })) return nullptr;
    auto result = env->NewByteArray(jsize(frame.size()));
    if (result) env->SetByteArrayRegion(result, 0, jsize(frame.size()), reinterpret_cast<const jbyte *>(frame.data()));
    return env->ExceptionCheck() ? nullptr : result;
}

template<int MaxSide = MaxThumbnailSide, class Render>
jbyteArray renderPreview(JNIEnv *env, int width, int height, Render render)
{
    if (width < 1 || width > MaxSide || height < 1 || height > MaxSide) return nullptr;
    // Only neighborhood filters need an intermediate image. Never pin JVM memory during compositing.
    LayerArea area;
    uint8_t row[MaxSide * 4];
    jbyteArray result = nullptr;
    for (int y = 0; y < height; ++y) {
        if (!edit([&] { return render(area, y, row); })) return nullptr;
        if (!result) {
            result = env->NewByteArray(width * height * 4);
            if (!result) return nullptr;
        }
        env->SetByteArrayRegion(result, y * width * 4, width * 4, reinterpret_cast<const jbyte *>(row));
        if (env->ExceptionCheck()) return nullptr;
    }
    return result;
}

template<class Work>
jboolean withImageRows(JNIEnv *env, jintArray pixels, jint width, jint height, Work work)
{
    if (!pixels || !validDimensions(width, height, 1) || env->GetArrayLength(pixels) != width * height)
        return JNI_FALSE;
    return edit([&] {
        return work([&](int offset, int count, Pixel *out) {
            env->GetIntArrayRegion(pixels, offset, count, reinterpret_cast<jint *>(out));
            return !env->ExceptionCheck();
        });
    });
}

PatternTile importPattern(JNIEnv *env, jintArray pixels, int width, int height)
{
    if (!pixels || width < 1 || height < 1 || width > MaxPatternSide || height > MaxPatternSide ||
        env->GetArrayLength(pixels) != width * height) return {};
    auto tile = std::make_shared<std::vector<Pixel>>(width * height);
    env->GetIntArrayRegion(pixels, 0, width * height, reinterpret_cast<jint *>(tile->data()));
    if (env->ExceptionCheck()) return {};
    return tile;
}

std::shared_ptr<Raster> importArgb(JNIEnv *env, jintArray pixels, int width, int height)
{
    if (!pixels || !validDimensions(width, height, 1) || env->GetArrayLength(pixels) != width * height) return {};
    auto image = std::make_shared<Raster>(width, height);
    Pixel row[MaxSide];
    for (int y = 0; y < height; ++y) {
        env->GetIntArrayRegion(pixels, y * width, width, reinterpret_cast<jint *>(row));
        if (env->ExceptionCheck()) return {};
        image->putRow(y, row);
    }
    return image;
}

jboolean exportArgb(JNIEnv *env, jintArray pixels, int index, reverie::DirtyRect rect, bool mask = false,
                    bool clipSelection = false)
{
    const auto &doc = g_core.document();
    if (g_core.painting() || index < 0 || index >= int(doc.layers.size()) ||
        !validBuffer(env, pixels, rect.w * rect.h)) return JNI_FALSE;
    const auto &plane = mask ? doc.layers[index].mask : doc.layers[index].image;
    if (!plane) return JNI_FALSE;
    Pixel row[MaxSide];
    for (int y = 0; y < rect.h; ++y) {
        plane->readRow(rect.y + y, row);
        if (clipSelection && doc.selection.shape) {
            for (int x = rect.x; x < rect.x + rect.w; ++x) {
                row[x] = doc.selection.clipped(row[x], x, rect.y + y);
            }
        }
        env->SetIntArrayRegion(pixels, y * rect.w, rect.w, reinterpret_cast<const jint *>(row + rect.x));
        if (env->ExceptionCheck()) return JNI_FALSE;
    }
    return JNI_TRUE;
}

bool readGhosts(JNIEnv *env, jintArray ghosts, FrameView &view, int start = 0)
{
    const int length = ghosts ? env->GetArrayLength(ghosts) - start : -1;
    if (length < 0 || length > FrameView::MaxGhosts * 2 || length % 2) return false;
    view.count = length / 2;
    if (length) {
        jint pairs[FrameView::MaxGhosts * 2];
        env->GetIntArrayRegion(ghosts, start, length, pairs);
        if (env->ExceptionCheck()) return false;
        for (int i = 0; i < view.count; ++i) view.ghosts[i] = {pairs[2 * i], Pixel(pairs[2 * i + 1])};
    }
    return true;
}

bool readPreviewFrame(JNIEnv *env, jintArray packet, std::optional<FrameView> &frame)
{
    if (!packet) return true;
    if (env->GetArrayLength(packet) < 3) return false;
    jint header[3];
    env->GetIntArrayRegion(packet, 0, 3, header);
    if (env->ExceptionCheck()) return false;
    auto &view = frame.emplace();
    view.active = header[0];
    view.background = header[1];
    view.tint = header[2];
    return readGhosts(env, packet, view, 3);
}

jint beginTiles(JNIEnv *env, jintArray out, bool forceFull, const FrameView &view)
{
    constexpr int capacity = reverie::DirtyRectList::kCapacity * 4;
    if (!canvasSize() || !validBuffer(env, out, capacity)) return -1;
    reverie::DirtyRectList result;
    if (!edit([&] {
        result = g_core.beginRenderTiles(forceFull, view);
        return true;
    })) return -1;
    jint rects[capacity];
    for (int i = 0; i < result.count; ++i) {
        const auto &rect = result.rects[i];
        rects[i * 4] = rect.x;
        rects[i * 4 + 1] = rect.y;
        rects[i * 4 + 2] = rect.w;
        rects[i * 4 + 3] = rect.h;
    }
    if (result.count) env->SetIntArrayRegion(out, 0, result.count * 4, rects);
    return env->ExceptionCheck() ? -1 : result.count;
}
// Own the WebP pixel buffer for the entire call. Never hold a Java array pinned while encoding.
template<class Fill>
jbyteArray encodeWebp(JNIEnv *env, int width, int height, std::optional<int> quality, Fill provide)
{
    if (quality && (*quality < 0 || *quality > 100)) return nullptr;
    if (!validDimensions(width, height, 1) || width > WEBP_MAX_DIMENSION || height > WEBP_MAX_DIMENSION)
        return nullptr;
    WebPConfig config;
    WebPPicture picture;
    if (!WebPConfigInit(&config) || !WebPPictureInit(&picture)) return nullptr;
    config.lossless = quality ? 0 : 1;
    if (quality) {
        config.quality = float(*quality);
        config.alpha_quality = 100;
    }
    config.exact = 1;
    picture.use_argb = 1;
    picture.width = width;
    picture.height = height;
    WebPMemoryWriter writer;
    WebPMemoryWriterInit(&writer);
    picture.writer = WebPMemoryWrite;
    picture.custom_ptr = &writer;
    jbyteArray result = nullptr;
    const bool ok = edit([&] {
        if (!provide(picture) || !WebPEncode(&config, &picture) ||
            !writer.size || writer.size > INT32_MAX) return false;
        result = env->NewByteArray(jsize(writer.size));
        if (!result) return false;
        env->SetByteArrayRegion(result, 0, jsize(writer.size), reinterpret_cast<const jbyte *>(writer.mem));
        return !env->ExceptionCheck();
    });
    WebPPictureFree(&picture);
    WebPMemoryWriterClear(&writer);
    return ok ? result : nullptr;
}

jbyteArray encodeWebpPixels(JNIEnv *env, jintArray pixels, int width, int height, std::optional<int> quality)
{
    if (!pixels || !validDimensions(width, height, 1) || env->GetArrayLength(pixels) != width * height)
        return nullptr;
    return encodeWebp(env, width, height, quality, [&](WebPPicture &picture) {
        if (!WebPPictureAlloc(&picture)) return false;
        for (int y = 0; y < height; ++y) {
            auto *row = picture.argb + y * picture.argb_stride;
            env->GetIntArrayRegion(pixels, y * width, width, reinterpret_cast<jint *>(row));
            if (env->ExceptionCheck()) return false;
        }
        return true;
    });
}

jboolean renderTimelinePixels(JNIEnv *env, int time, jintArray pixels, int width, int height, bool hideBackground)
{
    if (!validDimensions(width, height, 1) || !validBuffer(env, pixels, width * height)) return JNI_FALSE;
    return edit([&] {
        const auto write = [&](int y, const Pixel *row) {
            env->SetIntArrayRegion(pixels, y * width, width, reinterpret_cast<const jint *>(row));
            return !env->ExceptionCheck();
        };
        return g_core.renderTimelineAt(time, width, height, write, hideBackground);
    });
}

} // namespace

DesktopRaster &reverie::desktop::desktopEngine() { return g_core; }

#define BRIDGE(name) JNICALL Java_com_reverie_paint_desktop_core_ReverieCoreBridge_##name

extern "C" {

JNIEXPORT jboolean BRIDGE(configurePixelLimits)(JNIEnv *env, jobject, jintArray values)
{
    PixelLimits limits;
    if (!values || env->GetArrayLength(values) != static_cast<jsize>(limits.size())) return JNI_FALSE;
    jint entries[MaxLayers + 1];
    env->GetIntArrayRegion(values, 0, MaxLayers + 1, entries);
    if (env->ExceptionCheck()) return JNI_FALSE;
    std::copy_n(entries, limits.size(), limits.begin());
    return configurePixelLimits(limits);
}

JNIEXPORT jboolean BRIDGE(create)(JNIEnv *env, jobject, jint w, jint h, jint color, jstring layer, jstring base)
{
    return edit([&] {
        std::u16string first, second;
        return readName(env, layer, first) && readName(env, base, second) &&
               g_core.create(w, h, Pixel(color), std::move(first), std::move(second));
    });
}

JNIEXPORT jboolean BRIDGE(setBrushFlow)(JNIEnv *, jobject, jfloat flow)
{
    return g_core.setBrushFlow(flow);
}

JNIEXPORT jboolean BRIDGE(setPigmentMixing)(JNIEnv *, jobject, jboolean enabled)
{
    return g_core.setPigmentMixing(enabled == JNI_TRUE);
}

JNIEXPORT void BRIDGE(closeDocument)(JNIEnv *, jobject)
{
    g_core.close();
}

JNIEXPORT jboolean BRIDGE(uploadLayerTree)(JNIEnv *env, jobject, jint w, jint h, jobjectArray names,
                                         jlongArray flags, jobjectArray pixels, jint active, jintArray arguments,
                                         jobjectArray masks, jobjectArray mappings, jobjectArray selectionLabels,
                                         jobjectArray selectionMasks, jobjectArray uuids, jobjectArray maskNames,
                                         jobjectArray textLayers, jobjectArray groups, jlongArray strokeStyles,
                                         jintArray selectionHosts, jobjectArray inks, jintArray inkTotals, jboolean timeline)
{
    if (!names || !flags || !pixels || !arguments || !uuids || !maskNames || !textLayers || !groups || !strokeStyles)
        return JNI_FALSE;
    const int count = env->GetArrayLength(names);
    if (!validDimensions(w, h, count) || active < 0 || active >= count ||
        !inks || !inkTotals || env->GetArrayLength(inks) != count || env->GetArrayLength(inkTotals) != count * 4 ||
        env->GetArrayLength(textLayers) != count || env->GetArrayLength(groups) != count ||
        env->GetArrayLength(strokeStyles) != count ||
        env->GetArrayLength(uuids) != 2 * count || env->GetArrayLength(maskNames) != count ||
        env->GetArrayLength(flags) != count || env->GetArrayLength(pixels) != count ||
        env->GetArrayLength(arguments) != count || (masks && env->GetArrayLength(masks) != count) ||
        (mappings && env->GetArrayLength(mappings) != count)) return JNI_FALSE;
    return edit([&] {
        Document next;
        next.width = w;
        next.height = h;
        next.active = active;
        jlong attrs[MaxLayers], styles[MaxLayers];
        jint args[MaxLayers];
        env->GetLongArrayRegion(strokeStyles, 0, count, styles);
        if (env->ExceptionCheck()) return false;
        env->GetLongArrayRegion(flags, 0, count, attrs);
        if (env->ExceptionCheck()) return false;
        env->GetIntArrayRegion(arguments, 0, count, args);
        if (env->ExceptionCheck()) return false;
        int patternPixels = 0;
        size_t inkRemaining = VectorInk::MaxBytes;
        int planes = count;
        for (int i = 0; i < count; ++i) if (attrs[i] & Mask) ++planes;
        if (!validDimensions(w, h, planes) || !importSelections(env, selectionLabels, selectionMasks, next)) {
            return false;
        }
        for (int i = 0; i < count; ++i) {
            // Leave read-only and unknown high bits in the value so the label check rejects them.
            const auto label = uint64_t(attrs[i] & ~(MaskAttributes | PassThrough)) >> LabelShift;
            if (label > 8) return false;
            const auto kind = LayerKind((attrs[i] >> KindShift) & 15);
            const auto blend = BlendMode((attrs[i] >> BlendShift) & 31);
            const int depth = (attrs[i] >> DepthShift) & 31;
            const int alpha = (attrs[i] >> AlphaShift) & 3;
            const bool masked = (attrs[i] & Mask) != 0;
            if ((!masked && (attrs[i] & (MaskEnabled | MaskAttributes))) ||
                ((attrs[i] & MaskSelected) && (!masked || i != active))) return false;
            if (kind > LayerKind::Vector || !supportsBlendMode(blend) || depth > MaxDepth ||
                alpha < 0 || alpha > int(LayerAlpha::Inherit) ||
                ((kind == LayerKind::Paint || kind == LayerKind::Group || kind == LayerKind::Vector) && args[i] != 0)) return false;
            auto name = static_cast<jstring>(env->GetObjectArrayElement(names, i));
            if (!name) return false;
            std::u16string text;
            if (!readName(env, name, text)) return false;
            env->DeleteLocalRef(name);
            auto plane = static_cast<jintArray>(env->GetObjectArrayElement(pixels, i));
            if (!plane) return false;
            std::shared_ptr<Raster> image;
            PatternTile pattern;
            if (kind == LayerKind::Pattern) {
                pattern = importPattern(env, plane, int(Pixel(args[i]) >> 16), args[i] & 0xffff);
                if (!pattern || (patternPixels += int(pattern->size())) > MaxPatternPixels) return false;
            } else if (kind == LayerKind::Paint || kind == LayerKind::PaintedFill || kind == LayerKind::Vector) {
                image = importArgb(env, plane, w, h);
                if (!image) return false;
            } else if (env->GetArrayLength(plane) != 0) {
                return false;
            }
            env->DeleteLocalRef(plane);
            next.layers.push_back({0, std::move(text), (attrs[i] & Visible) != 0, (attrs[i] & Locked) != 0,
                                   int(attrs[i] & 255), std::move(image), blend, (attrs[i] & AlphaLocked) != 0,
                                   kind, depth, kind == LayerKind::Clone ? 0 : Pixel(args[i]),
                                   kind == LayerKind::Clone ? args[i] : 0, LayerAlpha(alpha)});
            auto &layer = next.layers.back();
            layer.passThrough = (attrs[i] & PassThrough) != 0;
            if (styles[i]) layer.stroke = LayerStroke::unpack(styles[i]);
            layer.pattern = std::move(pattern);
            layer.colorLabel = int(label);
            layer.reference = (attrs[i] & Reference) != 0;
            layer.background = (attrs[i] & Background) != 0;
            if (!readShortString(env, uuids, 2 * i, layer.uuid) ||
                !readShortString(env, uuids, 2 * i + 1, layer.maskUuid) ||
                (!masked && !layer.maskUuid.empty())) return false;
            auto maskName = static_cast<jstring>(env->GetObjectArrayElement(maskNames, i));
            if (!maskName || !readName(env, maskName, layer.maskName)) return false;
            env->DeleteLocalRef(maskName);
            if (!masked && !layer.maskName.empty()) return false;
            if (!readInkLayer(env, inks, inkTotals, i, layer.kind, layer.ink, inkRemaining) ||
                !readLayerText(env, textLayers, i, layer.textJson) ||
                !readLayerText(env, groups, i, layer.panelJson, MaxPanelLength)) return false;
            if (layer.ink) inkRemaining -= layer.ink->bytes;
            if (mappings) {
                auto data = static_cast<jintArray>(env->GetObjectArrayElement(mappings, i));
                if (env->ExceptionCheck() || !readMapping(env, data, next.layers.back().mapping)) return false;
                if (data) env->DeleteLocalRef(data);
            }
            auto mask = masks ? static_cast<jintArray>(env->GetObjectArrayElement(masks, i)) : nullptr;
            if (env->ExceptionCheck() || (mask != nullptr) != masked) return false;
            if (mask) {
                if (!layer.supportsMask()) return false;
                layer.mask = importArgb(env, mask, w, h);
                env->DeleteLocalRef(mask);
                if (!layer.mask) return false;
                layer.maskSelected = (attrs[i] & MaskSelected) != 0;
                layer.maskEnabled = (attrs[i] & MaskEnabled) != 0;
                layer.maskLocked = (attrs[i] & MaskLocked) != 0;
                layer.maskDefaultBlack = (attrs[i] & MaskDefaultBlack) != 0;
                layer.maskOpacity = 255 - int((attrs[i] & MaskTransparency) >> MaskTransparencyShift);
            }
        }
        const int saved = next.selections ? int(next.selections->size()) : 0;
        if (!selectionHosts || env->GetArrayLength(selectionHosts) != saved) return false;
        std::vector<int> hosts(saved);
        if (saved) {
            env->GetIntArrayRegion(selectionHosts, 0, saved, hosts.data());
            if (env->ExceptionCheck()) return false;
        }
        return g_core.replace(std::move(next), hosts, timeline == JNI_TRUE);
    });
}

JNIEXPORT jlongArray BRIDGE(metadata)(JNIEnv *env, jobject)
{
    const auto &doc = g_core.document();
    const auto &selection = g_core.displayedSelection();
    jlong values[11 + MaxLayers * 3] = {
        doc.width, doc.height, doc.active, doc.revision, g_core.undoCount(), g_core.redoCount(),
        selection.x, selection.y, selection.w, selection.h
    };
    int count = 10;
    for (const auto &layer : doc.layers) {
        values[count++] = layer.id;
        values[count++] = layer.opacity | (layer.visible ? Visible : 0) | (layer.locked ? Locked : 0) |
                          (layer.alphaLocked ? AlphaLocked : 0) | (int(layer.blendMode) << BlendShift) |
                          (int(layer.kind) << KindShift) | (layer.depth << DepthShift) |
                          (int(layer.alpha) << AlphaShift) | (layer.mask ? Mask : 0) |
                          (layer.mask && layer.maskEnabled ? MaskEnabled : 0) |
                          (layer.maskSelected ? MaskSelected : 0) | (layer.reference ? Reference : 0) |
                          (layer.background ? Background : 0) | (jlong(layer.colorLabel) << LabelShift) |
                          (layer.maskLocked ? MaskLocked : 0) | (layer.textJson ? HasText : 0) |
                          (layer.passThrough ? PassThrough : 0) | (layer.panelJson ? HasPanel : 0) |
                          (layer.maskDefaultBlack ? MaskDefaultBlack : 0) |
                          (jlong(255 - layer.maskOpacity) << MaskTransparencyShift);
        // A paint node has no argument. Its paper color is a read-only hint, never a project property.
        if (layer.background) values[count++] = jint(doc.backgroundColor);
        else if (layer.stroke) values[count++] = jlong(layer.stroke->packet());
        else if (layer.kind == LayerKind::PaintedFill) {
            // The picker reads the raw origin. The project still needs the remembered fill below it.
            values[count++] = jlong((uint64_t(layer.image->pixel(0, 0)) << 32) | layer.argument);
        } else values[count++] = layer.kind == LayerKind::Clone ? doc.indexOf(layer.sourceId) : jint(layer.argument);
    }
    values[count++] = doc.storedSelectionRevision;
    auto array = env->NewLongArray(count);
    if (array) env->SetLongArrayRegion(array, 0, count, values);
    return array;
}

JNIEXPORT jstring BRIDGE(layerName)(JNIEnv *env, jobject, jint index)
{
    const auto &layers = g_core.document().layers;
    if (index < 0 || index >= int(layers.size())) return nullptr;
    const auto &s = layers[index].name;
    jchar value[MaxNameLength];
    std::copy(s.begin(), s.end(), value);
    return env->NewString(value, jsize(s.size()));
}

JNIEXPORT jstring BRIDGE(layerMaskName)(JNIEnv *env, jobject, jint index)
{
    const auto &layers = g_core.document().layers;
    if (index < 0 || index >= int(layers.size()) || !layers[index].mask) return nullptr;
    const auto &name = layers[index].maskName;
    jchar value[MaxNameLength];
    std::copy(name.begin(), name.end(), value);
    return env->NewString(value, jsize(name.size()));
}

JNIEXPORT jint BRIDGE(vectorBlockCount)(JNIEnv *, jobject, jint index)
{
    const auto &layers = g_core.document().layers;
    return index < 0 || index >= int(layers.size()) || !layers[index].ink
        ? -1 : jint(layers[index].ink->blocks.size());
}

JNIEXPORT jbyteArray BRIDGE(vectorBlock)(JNIEnv *env, jobject, jint index, jint part)
{
    const auto &layers = g_core.document().layers;
    if (index < 0 || index >= int(layers.size()) || !layers[index].ink) return nullptr;
    const auto &blocks = layers[index].ink->blocks;
    if (part < 0 || part >= int(blocks.size())) return nullptr;
    const auto &bytes = *blocks[part];
    auto data = env->NewByteArray(jsize(bytes.size()));
    if (data) env->SetByteArrayRegion(data, 0, jsize(bytes.size()), reinterpret_cast<const jbyte *>(bytes.data()));
    return data;
}

JNIEXPORT jbyteArray BRIDGE(vectorSelection)(JNIEnv *env, jobject)
{
    const auto &doc = g_core.document();
    const auto &box = doc.selection;
    if (reverie::dirtyRectEmpty(box) || box.x < 0 || box.y < 0 || box.w > doc.width - box.x ||
        box.h > doc.height - box.y) return nullptr;
    auto out = env->NewByteArray(box.w * box.h);
    if (!out) return nullptr;
    jbyte row[MaxSide];
    for (int y = 0; y < box.h; ++y) {
        for (int x = 0; x < box.w; ++x) row[x] = jbyte(box.coverage(box.x + x, box.y + y));
        env->SetByteArrayRegion(out, y * box.w, box.w, row);
        if (env->ExceptionCheck()) return nullptr;
    }
    return out;
}

JNIEXPORT jintArray BRIDGE(vectorStrokeBounds)(JNIEnv *env, jobject)
{
    reverie::DirtyRect rect;
    if (!g_core.vectorStrokeBounds(rect)) return nullptr;
    const jint values[] = {rect.x, rect.y, rect.w, rect.h};
    auto box = env->NewIntArray(4);
    if (box) env->SetIntArrayRegion(box, 0, 4, values);
    return box;
}

JNIEXPORT jboolean BRIDGE(readVectorPatch)(JNIEnv *env, jobject, jint x, jint y, jint w, jint h, jintArray pixels)
{
    if (!pixels || w < 1 || h < 1 || w > 128 || h > 128 || env->GetArrayLength(pixels) < w * h) return JNI_FALSE;
    return edit([&] {
        Pixel patch[128 * 128];
        if (!g_core.readVectorPatch({x, y, w, h}, patch)) return false;
        env->SetIntArrayRegion(pixels, 0, w * h, reinterpret_cast<jint *>(patch));
        return !env->ExceptionCheck();
    });
}

JNIEXPORT jboolean BRIDGE(commitVectorStroke)(JNIEnv *env, jobject, jlong id, jbyteArray data, jintArray totals)
{
    return edit([&] {
        InkCounts counts;
        auto block = readInkBlock(env, data, totals, 0, counts);
        return block && g_core.endVectorStroke(id, std::move(block), counts);
    });
}

JNIEXPORT jboolean BRIDGE(pasteVectorSelection)(JNIEnv *env, jobject, jlong revision, jlong selection,
                                               jlong id, jstring name, jobjectArray pixels,
                                               jobjectArray blocks, jintArray totals)
{
    if (!pixels || !blocks || !totals) return JNI_FALSE;
    const int n = env->GetArrayLength(blocks);
    if (n < 1 || n > 2 || env->GetArrayLength(pixels) != n || env->GetArrayLength(totals) != n * 4) return JNI_FALSE;
    return edit([&] {
        const auto &doc = g_core.document();
        Layer parts[2];
        size_t inkRemaining = VectorInk::MaxBytes;
        if (doc.revision != revision || g_core.selectionRevision() != selection ||
            !readName(env, name, parts[0].name)) return false;
        for (int i = 0; i < n; ++i) {
            auto &layer = parts[i];
            layer.kind = LayerKind::Vector;
            if (!readInkLayer(env, blocks, totals, i, layer.kind, layer.ink, inkRemaining)) return false;
            inkRemaining -= layer.ink->bytes;
            auto plane = static_cast<jintArray>(env->GetObjectArrayElement(pixels, i));
            if (!plane || env->ExceptionCheck()) return false;
            layer.image = importArgb(env, plane, doc.width, doc.height);
            env->DeleteLocalRef(plane);
            if (!layer.image) return false;
        }
        return g_core.pasteVectorSelection(revision, selection, id, std::move(parts[0]), parts[1]);
    });
}

JNIEXPORT jboolean BRIDGE(commitVectorDrawing)(JNIEnv *env, jobject, jlong revision, jlong id,
                                              jintArray pixels, jbyteArray data, jintArray totals)
{
    return edit([&] {
        const auto &doc = g_core.document();
        InkCounts counts;
        auto block = readInkBlock(env, data, totals, 0, counts);
        if (!block || doc.revision != revision) return false;
        auto image = importArgb(env, pixels, doc.width, doc.height);
        return g_core.replaceVectorInk(revision, id, std::move(image), std::move(block), counts);
    });
}

JNIEXPORT jstring BRIDGE(layerPayload)(JNIEnv *env, jobject, jint index, jboolean panel)
{
    const auto &layers = g_core.document().layers;
    if (index < 0 || index >= int(layers.size())) return nullptr;
    const auto &payload = panel ? layers[index].panelJson : layers[index].textJson;
    if (!payload) return nullptr;
    const auto &text = *payload;
    jstring result = nullptr;
    edit([&] {
        const std::vector<jchar> value(text.begin(), text.end());
        result = env->NewString(value.data(), jsize(value.size()));
        return result != nullptr;
    });
    return result;
}

JNIEXPORT jboolean BRIDGE(setTextLayer)(JNIEnv *env, jobject, jlong revision, jlong layerId, jstring name,
                                       jintArray argb, jstring json)
{
    return edit([&] {
        const auto &doc = g_core.document();
        if (!argb || revision != doc.revision) return false;
        std::u16string label;
        TextJson text;
        if (!readName(env, name, label) || !readTextJson(env, json, text)) return false;
        std::shared_ptr<Raster> image;
        if (text) {
            image = importArgb(env, argb, doc.width, doc.height);
            if (!image) return false;
        } else if (env->GetArrayLength(argb) != 0) return false;
        return g_core.setTextLayer(revision, layerId, std::move(label), std::move(image), std::move(text));
    });
}

JNIEXPORT jstring BRIDGE(nodeUuid)(JNIEnv *env, jobject, jint index, jboolean mask)
{
    const auto &layers = g_core.document().layers;
    if (index < 0 || index >= int(layers.size())) return nullptr;
    const auto &id = mask ? layers[index].maskUuid : layers[index].uuid;
    if (id.empty() || id.size() > MaxNameLength) return nullptr;
    jchar value[MaxNameLength];
    std::copy(id.begin(), id.end(), value);
    return env->NewString(value, jsize(id.size()));
}

JNIEXPORT jboolean BRIDGE(bindLayerUuids)(JNIEnv *env, jobject, jlong revision, jobjectArray uuids)
{
    return edit([&] {
        if (!uuids) return false;
        const int count = env->GetArrayLength(uuids);
        if (count <= 0 || count > 2 * MaxLayers || count % 2 != 0) return false;
        std::vector<std::u16string> ids(count);
        for (int i = 0; i < count; ++i) if (!readShortString(env, uuids, i, ids[i])) return false;
        return g_core.bindLayerUuids(revision, std::move(ids));
    });
}

JNIEXPORT jboolean BRIDGE(commitLayerComp)(JNIEnv *env, jobject, jlong revision, jintArray data)
{
    return edit([&] {
        std::vector<LayerCompState> states;
        return readLayerComp(env, data, states) && g_core.layerComp(revision, states);
    });
}

JNIEXPORT jbyteArray BRIDGE(layerCompPreview)(JNIEnv *env, jobject, jint width, jint height,
                                              jlong revision, jintArray data)
{
    Document preview;
    if (!edit([&] {
        std::vector<LayerCompState> states;
        return readLayerComp(env, data, states) && g_core.layerComp(revision, states, &preview);
    })) return nullptr;
    return renderPreview<MaxCanvasPreviewSide>(env, width, height, [&](LayerArea &area, int y, uint8_t *row) {
        return g_core.renderDetachedRow(area, preview, width, height, y, row);
    });
}

JNIEXPORT jboolean BRIDGE(exportLayerComp)(JNIEnv *env, jobject, jlong revision, jintArray data, jintArray pixels)
{
    if (!validBuffer(env, pixels, canvasSize())) return JNI_FALSE;
    return edit([&] {
        std::vector<LayerCompState> states;
        if (!readLayerComp(env, data, states)) return false;
        const int width = g_core.document().width;
        return g_core.renderLayerComp(revision, states, [&](int y, const Pixel *row) {
            env->SetIntArrayRegion(pixels, y * width, width, reinterpret_cast<const jint *>(row));
            return !env->ExceptionCheck();
        });
    });
}

JNIEXPORT jboolean BRIDGE(markReference)(JNIEnv *env, jobject, jlong id, jboolean enabled, jstring uuid)
{
    return edit([&] {
        std::u16string value;
        return readName(env, uuid, value) && g_core.setReferenceLayer(id, enabled, std::move(value));
    });
}

JNIEXPORT jboolean BRIDGE(changePanels)(JNIEnv *env, jobject, jlong revision, jlong rootId, jlong groupId,
                                       jlong fillId, jlong borderId, jobjectArray names, jobjectArray records,
                                       jintArray groupInfo, jintArray styles, jfloatArray coordinates)
{
    return edit([&] {
        if (g_core.document().revision != revision) return false;
        PanelChange change;
        change.rootId = rootId;
        change.groupId = groupId;
        change.fillId = fillId;
        change.borderId = borderId;
        return readPanelChange(env, names, records, groupInfo, styles, coordinates, change) &&
               g_core.applyPanels(revision, change);
    });
}

JNIEXPORT jboolean BRIDGE(addLayer)(JNIEnv *env, jobject, jstring name)
{
    return edit([&] {
        std::u16string value;
        return readName(env, name, value) && g_core.addLayer(std::move(value));
    });
}

JNIEXPORT jboolean BRIDGE(importLayer)(JNIEnv *env, jobject, jstring name, jintArray pixels,
                                       jint width, jint height, jint x, jint y)
{
    return withImageRows(env, pixels, width, height, [&](const DesktopRaster::ReadPixels &read) {
        std::u16string text;
        return readName(env, name, text) && g_core.importLayer(std::move(text), width, height, x, y, read);
    });
}

JNIEXPORT jboolean BRIDGE(beginClipboardTransform)(JNIEnv *env, jobject, jlong revision, jlong layerId,
                                                   jintArray pixels, jint width, jint height, jint x, jint y)
{
    return withImageRows(env, pixels, width, height, [&](const DesktopRaster::ReadPixels &read) {
        return g_core.beginClipboardTransform(revision, layerId, width, height, x, y, read);
    });
}

JNIEXPORT void BRIDGE(cancelClipboardTransform)(JNIEnv *, jobject)
{
    g_core.cancelClipboardTransform();
}

JNIEXPORT jboolean BRIDGE(pasteClipboardLayer)(JNIEnv *env, jobject, jlong revision, jstring name, jintArray pixels,
                                               jint width, jint height, jint x, jint y)
{
    return withImageRows(env, pixels, width, height, [&](const DesktopRaster::ReadPixels &read) {
        std::u16string text;
        return readName(env, name, text) &&
               g_core.pasteClipboardLayer(revision, std::move(text), width, height, x, y, read);
    });
}

JNIEXPORT jboolean BRIDGE(renameLayer)(JNIEnv *env, jobject, jint index, jstring name)
{
    return edit([&] {
        std::u16string value;
        return readName(env, name, value) && g_core.renameLayer(index, std::move(value));
    });
}

JNIEXPORT jboolean BRIDGE(removeLayer)(JNIEnv *, jobject, jint index)
{
    return edit([&] { return g_core.removeLayer(index); });
}

JNIEXPORT jboolean BRIDGE(moveLayer)(JNIEnv *, jobject, jint from, jint to)
{
    return edit([&] { return g_core.moveLayer(from, to); });
}

JNIEXPORT jboolean BRIDGE(changeBranches)(JNIEnv *env, jobject, jint anchor, jintArray indices,
                                           jint action, jboolean aboveGroup, jstring name)
{
    int rows[MaxLayers];
    const int count = readLayerIndices(env, indices, rows);
    if (count < 0) return JNI_FALSE;
    return edit([&] {
        std::u16string text;
        return readName(env, name, text) &&
            g_core.editBranches(anchor, rows, count, NodeAction(action), aboveGroup, std::move(text));
    });
}

JNIEXPORT jintArray BRIDGE(layerControls)(JNIEnv *env, jobject, jint index)
{
    const auto &layers = g_core.document().layers;
    if (index < 0 || index >= int(layers.size()) || !layers[index].mapping) return nullptr;
    const auto &mapping = *layers[index].mapping;
    const int size = int(mapping.size()) - MappingLevels;
    if (size < 1 || size > MaxControls) return nullptr;
    jintArray result = env->NewIntArray(size);
    if (!result) return nullptr;
    env->SetIntArrayRegion(result, 0, size, reinterpret_cast<const jint *>(mapping.data() + MappingLevels));
    return env->ExceptionCheck() ? nullptr : result;
}

JNIEXPORT jboolean BRIDGE(setFillLayerPattern)(JNIEnv *env, jobject, jint index, jint w, jint h, jintArray pixels)
{
    return edit([&] {
        return g_core.setFillLayerPattern(index, w, h, importPattern(env, pixels, w, h));
    });
}

JNIEXPORT jintArray BRIDGE(fillLayerPattern)(JNIEnv *env, jobject, jint index)
{
    const auto &layers = g_core.document().layers;
    if (index < 0 || index >= int(layers.size()) || !layers[index].pattern) return nullptr;
    const auto &pattern = *layers[index].pattern;
    const auto size = jsize(pattern.size());
    jintArray result = env->NewIntArray(size);
    if (!result) return nullptr;
    env->SetIntArrayRegion(result, 0, size, reinterpret_cast<const jint *>(pattern.data()));
    return env->ExceptionCheck() ? nullptr : result;
}

JNIEXPORT jboolean BRIDGE(changeNode)(JNIEnv *env, jobject, jint index, jint action, jint value, jstring name,
                                      jintArray data)
{
    return edit([&] {
        std::u16string text;
        Mapping mapping;
        return readMapping(env, data, mapping) && readName(env, name, text) &&
            g_core.changeNode(index, NodeAction(action), value, std::move(text), mapping);
    });
}

JNIEXPORT jintArray BRIDGE(findLayersAtPoint)(JNIEnv *env, jobject, jint x, jint y, jint radius)
{
    std::array<int, MaxLayers> indices;
    int count = 0;
    edit([&] {
        count = g_core.findLayersAtPoint(x, y, radius, indices);
        return true;
    });
    auto result = env->NewIntArray(count);
    if (result && count) {
        jint values[MaxLayers];
        std::copy_n(indices.begin(), count, values);
        env->SetIntArrayRegion(result, 0, count, values);
    }
    return env->ExceptionCheck() ? nullptr : result;
}

JNIEXPORT jboolean BRIDGE(selectLayer)(JNIEnv *, jobject, jint index)
{
    return g_core.selectLayer(index);
}

JNIEXPORT jboolean BRIDGE(setLayerVisible)(JNIEnv *, jobject, jint index, jboolean value)
{
    return edit([&] { return g_core.setLayerVisible(index, value); });
}

JNIEXPORT jboolean BRIDGE(setLayerLocked)(JNIEnv *, jobject, jint index, jboolean value)
{
    return edit([&] { return g_core.setLayerLocked(index, value); });
}

JNIEXPORT jboolean BRIDGE(setLayerAlphaLocked)(JNIEnv *, jobject, jint index, jboolean value)
{
    return edit([&] { return g_core.setLayerAlphaLocked(index, value); });
}

JNIEXPORT jint BRIDGE(blendModeMask)(JNIEnv *, jobject)
{
    uint32_t result = 0;
    return edit([&] {
        result = supportedBlendModes();
        return true;
    }) ? jint(result) : 0;
}

JNIEXPORT jboolean BRIDGE(setBlendMode)(JNIEnv *, jobject, jint index, jint mode)
{
    return edit([&] { return g_core.setLayerBlendMode(index, BlendMode(mode)); });
}

JNIEXPORT jboolean BRIDGE(setLayerColorLabel)(JNIEnv *, jobject, jint index, jint label)
{
    return edit([&] { return g_core.setLayerColorLabel(index, label); });
}

JNIEXPORT jboolean BRIDGE(setLayerOpacity)(JNIEnv *, jobject, jint index, jint value)
{
    return edit([&] { return g_core.setLayerOpacity(index, value); });
}

JNIEXPORT jboolean BRIDGE(clearLayer)(JNIEnv *, jobject)
{
    return edit([] { return g_core.clearLayer(); });
}

JNIEXPORT jboolean BRIDGE(clearLayerAt)(JNIEnv *, jobject, jint index)
{
    return edit([&] { return g_core.clearLayerAt(index); });
}

JNIEXPORT jboolean BRIDGE(insertFrameLayers)(JNIEnv *env, jobject, jlong revision, jlong layerId, jintArray times,
                                             jstring groupName, jobjectArray names)
{
    if (!times || !names) return JNI_FALSE;
    const int count = env->GetArrayLength(times);
    if (count < 1 || count > DesktopRaster::MaxFrameLayers || env->GetArrayLength(names) != count) return JNI_FALSE;
    return edit([&] {
        std::u16string group;
        if (!readName(env, groupName, group)) return false;
        jint values[DesktopRaster::MaxFrameLayers];
        env->GetIntArrayRegion(times, 0, count, values);
        if (env->ExceptionCheck()) return false;
        std::vector<DesktopRaster::FrameLayer> frames(count);
        for (int i = 0; i < count; ++i) {
            frames[i].time = int(values[i]);
            auto name = static_cast<jstring>(env->GetObjectArrayElement(names, i));
            if (!name) return false;
            const bool ok = readName(env, name, frames[i].name);
            env->DeleteLocalRef(name);
            if (!ok) return false;
        }
        return g_core.framesToLayers(revision, layerId, std::move(group), std::move(frames));
    });
}

JNIEXPORT jboolean BRIDGE(duplicateLayer)(JNIEnv *env, jobject, jint index, jstring name, jobjectArray textLayers)
{
    return edit([&] {
        std::u16string value;
        std::vector<TextJson> texts;
        if (!readName(env, name, value) || !readTextLayers(env, textLayers, texts)) return false;
        return g_core.duplicateLayer(index, std::move(value), texts);
    });
}

JNIEXPORT jboolean BRIDGE(mergeDown)(JNIEnv *, jobject, jint index)
{
    return edit([&] { return g_core.mergeDown(index); });
}

JNIEXPORT jboolean BRIDGE(flipLayer)(JNIEnv *, jobject, jboolean horizontal)
{
    return edit([&] { return g_core.flipLayer(horizontal); });
}

JNIEXPORT jboolean BRIDGE(flipLayerAt)(JNIEnv *, jobject, jint index, jboolean horizontal)
{
    return edit([&] { return g_core.flipLayerAt(index, horizontal); });
}

JNIEXPORT jboolean BRIDGE(flipPage)(JNIEnv *env, jobject, jlong revision, jboolean horizontal,
                                   jobjectArray groups, jobjectArray blocks, jintArray totals)
{
    return mapPage(env, revision, groups, blocks, totals, [&](const auto &panels, const auto &inks) {
        return g_core.flipCanvas(horizontal, panels, inks);
    });
}

JNIEXPORT jboolean BRIDGE(filterLayer)(JNIEnv *, jobject, jint filter)
{
    return edit([&] { return g_core.filterLayer(filter); });
}

JNIEXPORT jbyteArray BRIDGE(renderTextPreview)(JNIEnv *env, jobject, jint width, jint height,
                                                jlong revision, jlong layerId, jintArray argb)
{
    Document preview;
    if (!edit([&] {
        const auto &doc = g_core.document();
        if (revision != doc.revision) return false;
        return g_core.prepareTextPreview(preview, revision, layerId, importArgb(env, argb, doc.width, doc.height));
    })) return nullptr;
    return renderPreview<MaxCanvasPreviewSide>(env, width, height, [&](LayerArea &area, int y, uint8_t *row) {
        return g_core.renderDetachedRow(area, preview, width, height, y, row);
    });
}

JNIEXPORT jbyteArray BRIDGE(adjustmentPreview)(JNIEnv *env, jobject, jint width, jint height,
                                               jint index, jint action, jint value, jboolean original, jintArray data)
{
    Document preview;
    if (!edit([&] {
        Mapping mapping;
        return readMapping(env, data, mapping) &&
            g_core.prepareAdjustment(preview, index, NodeAction(action), value, mapping, original);
    })) {
        return nullptr;
    }
    return renderPreview<MaxCanvasPreviewSide>(env, width, height, [&](LayerArea &area, int y, uint8_t *row) {
        return g_core.renderDetachedRow(area, preview, width, height, y, row);
    });
}

JNIEXPORT jbyteArray BRIDGE(pixelFilterPreview)(JNIEnv *env, jobject, jint width, jint height,
                                                jint index, jint value, jboolean original, jintArray data,
                                                jintArray frameView)
{
    PixelFilter plan;
    if (!readPreviewFrame(env, frameView, plan.frame)) return nullptr;
    plan.config.argument = Pixel(value);
    plan.original = original != JNI_FALSE;
    if (!edit([&] { return readMapping(env, data, plan.config.mapping); })) return nullptr;
    return renderPreview<MaxCanvasPreviewSide>(env, width, height, [&](LayerArea &area, int y, uint8_t *row) {
        return g_core.renderPixelFilterRow(area, plan, index, width, height, y, row);
    });
}

JNIEXPORT jboolean BRIDGE(filterPixels)(JNIEnv *env, jobject, jint index, jint value, jintArray data)
{
    return edit([&] {
        Mapping mapping;
        return readMapping(env, data, mapping) && g_core.applyPixelFilter(index, Pixel(value), mapping);
    });
}

JNIEXPORT jbyteArray BRIDGE(pixelFiltersPreview)(JNIEnv *env, jobject, jint width, jint height,
                                                 jintArray indices, jint value, jboolean original, jintArray data,
                                                 jintArray frameView)
{
    int rows[MaxLayers];
    const int count = readLayerIndices(env, indices, rows);
    if (count < 1) return nullptr;
    PixelFilter plan;
    if (!readPreviewFrame(env, frameView, plan.frame)) return nullptr;
    plan.config.argument = Pixel(value);
    plan.original = original != JNI_FALSE;
    if (!edit([&] { return readMapping(env, data, plan.config.mapping); })) return nullptr;
    return renderPreview<MaxCanvasPreviewSide>(env, width, height, [&](LayerArea &area, int y, uint8_t *row) {
        return g_core.renderPixelFiltersRow(area, plan, rows, count, width, height, y, row);
    });
}

JNIEXPORT jboolean BRIDGE(filterPixelLayers)(JNIEnv *env, jobject, jintArray indices, jint value, jintArray data)
{
    int rows[MaxLayers];
    const int count = readLayerIndices(env, indices, rows);
    if (count < 1) return JNI_FALSE;
    return edit([&] {
        Mapping mapping;
        return readMapping(env, data, mapping) && g_core.applyPixelFilters(rows, count, Pixel(value), mapping);
    });
}

JNIEXPORT jbyteArray BRIDGE(renderTonePreview)(JNIEnv *env, jobject, jint width, jint height, jintArray table,
                                              jboolean luminance, jint opacity)
{
    ToneTable tone;
    if (!readTone(env, table, luminance, opacity, tone)) return nullptr;
    return renderPreview(env, width, height, [&](LayerArea &area, int y, uint8_t *row) {
        return g_core.renderTonePreviewRow(area, width, height, y, tone, row);
    });
}

JNIEXPORT jboolean BRIDGE(applyTone)(JNIEnv *env, jobject, jintArray table, jboolean luminance, jint opacity)
{
    ToneTable tone;
    return readTone(env, table, luminance, opacity, tone) && edit([&] { return g_core.applyTone(tone); });
}

JNIEXPORT jbyteArray BRIDGE(renderTransformPreview)(JNIEnv *env, jobject, jint width, jint height, jfloat tx,
                                                   jfloat ty, jfloat scaleX, jfloat scaleY, jfloat rotation,
                                                   jboolean nearest)
{
    const LayerTransform transform{tx, ty, scaleX, scaleY, rotation, nearest != JNI_FALSE};
    return renderPreview(env, width, height, [&](LayerArea &area, int y, uint8_t *row) {
        return g_core.renderTransformPreviewRow(area, width, height, y, transform, row);
    });
}

JNIEXPORT jboolean BRIDGE(applyTransform)(JNIEnv *, jobject, jfloat tx, jfloat ty, jfloat scaleX, jfloat scaleY,
                                          jfloat rotation, jboolean nearest)
{
    return edit([&] { return g_core.applyTransform({tx, ty, scaleX, scaleY, rotation, nearest != JNI_FALSE}); });
}

JNIEXPORT jintArray BRIDGE(transformBounds)(JNIEnv *env, jobject, jintArray indices, jint selectionMode)
{
    int rows[MaxLayers];
    const int count = readLayerIndices(env, indices, rows);
    reverie::DirtyRect rect;
    if (count < 1 || !edit([&] {
        rect = g_core.transformBounds(rows, count, static_cast<SelectionTransform>(selectionMode));
        return !dirtyRectEmpty(rect);
    })) return nullptr;
    const jint values[] = {rect.x, rect.y, rect.w, rect.h};
    auto result = env->NewIntArray(4);
    if (!result) return nullptr;
    env->SetIntArrayRegion(result, 0, 4, values);
    return env->ExceptionCheck() ? nullptr : result;
}

JNIEXPORT jbyteArray BRIDGE(renderLayersTransform)(JNIEnv *env, jobject, jint width, jint height, jintArray indices,
                                                  jintArray bounds, jfloat tx, jfloat ty, jfloat scaleX,
                                                  jfloat scaleY, jfloat rotation, jboolean nearest, jint selectionMode,
                                                  jfloatArray quad, jfloatArray mesh, jfloatArray puppet,
                                                  jobjectArray puppetResult, jintArray frameView)
{
    if (puppetResult && (!puppet || env->GetArrayLength(puppetResult) != 1)) return nullptr;
    int rows[MaxLayers];
    const int count = readLayerIndices(env, indices, rows);
    reverie::DirtyRect rect;
    if (count < 1 || !readTransformBounds(env, bounds, rect)) return nullptr;
    LayerTransform transform{tx, ty, scaleX, scaleY, rotation, nearest != JNI_FALSE,
                             static_cast<SelectionTransform>(selectionMode)};
    if (!readTransformPoints(env, quad, transform.quad) || !readTransformPoints(env, mesh, transform.mesh) ||
        !readPuppet(env, puppet, transform))
        return nullptr;
    DesktopRaster::TransformPreview preview;
    if (!readPreviewFrame(env, frameView, preview.frame)) return nullptr;
    auto frame = renderPreview<MaxCanvasPreviewSide>(env, width, height, [&](LayerArea &area, int y, uint8_t *row) {
        return g_core.renderLayersTransformRow(area, preview, rows, count, rect, transform, width, height, y, row);
    });
    if (frame && puppetResult && !writePuppet(env, puppetResult, preview.puppetResult)) return nullptr;
    return frame;
}

JNIEXPORT jboolean BRIDGE(applyLayersTransform)(JNIEnv *env, jobject, jintArray indices, jintArray bounds,
                                               jfloat tx, jfloat ty, jfloat scaleX, jfloat scaleY,
                                               jfloat rotation, jboolean nearest, jint selectionMode,
                                               jfloatArray quad, jfloatArray mesh, jfloatArray puppet,
                                               jboolean stashSelection)
{
    int rows[MaxLayers];
    const int count = readLayerIndices(env, indices, rows);
    reverie::DirtyRect rect;
    if (count < 1 || !readTransformBounds(env, bounds, rect)) return JNI_FALSE;
    LayerTransform transform{tx, ty, scaleX, scaleY, rotation, nearest != JNI_FALSE,
                             static_cast<SelectionTransform>(selectionMode)};
    if (!readTransformPoints(env, quad, transform.quad) || !readTransformPoints(env, mesh, transform.mesh) ||
        !readPuppet(env, puppet, transform))
        return JNI_FALSE;
    return edit([&] { return g_core.applyLayersTransform(rows, count, rect, transform, stashSelection != JNI_FALSE); });
}

JNIEXPORT jboolean BRIDGE(rotatePage)(JNIEnv *env, jobject, jlong revision, jboolean clockwise,
                                     jobjectArray groups, jobjectArray blocks, jintArray totals)
{
    return mapPage(env, revision, groups, blocks, totals, [&](const auto &panels, const auto &inks) {
        return g_core.rotateCanvas(clockwise, panels, inks);
    });
}

JNIEXPORT jboolean BRIDGE(scalePage)(JNIEnv *env, jobject, jlong revision, jint width, jint height,
                                    jboolean nearest, jobjectArray groups)
{
    return mapPage(env, revision, groups, [&](const auto &panels) {
        return g_core.resizeImage(width, height, nearest, panels);
    });
}

JNIEXPORT jboolean BRIDGE(movePage)(JNIEnv *env, jobject, jlong revision, jint width, jint height,
                                   jint offsetX, jint offsetY, jobjectArray textLayers, jobjectArray groups,
                                   jobjectArray blocks, jintArray totals, jobjectArray margins)
{
    return mapPage(env, revision, groups, [&](const auto &panels) {
        std::vector<TextJson> texts;
        PageInk inks;
        if (!readTextLayers(env, textLayers, texts) ||
            !readPageInk(env, blocks, totals, g_core.document(), inks, !offsetX && !offsetY) ||
            !margins || env->GetArrayLength(margins) != int(inks.size())) return false;
        const auto restore = [&](int slot, Raster &plane, reverie::DirtyRect overlap) {
            return readInkMargin(env, margins, slot, plane, overlap);
        };
        return g_core.resizeCanvas(width, height, offsetX, offsetY, texts, panels, inks, restore);
    });
}

JNIEXPORT jboolean BRIDGE(setSelection)(JNIEnv *, jobject, jint x, jint y, jint width, jint height, jint mode)
{
    return edit([&] { return g_core.setSelection(x, y, width, height, mode); });
}

JNIEXPORT jboolean BRIDGE(selectEllipse)(JNIEnv *, jobject, jint x, jint y, jint width, jint height, jint mode)
{
    return edit([&] { return g_core.selectEllipse(x, y, width, height, mode); });
}

JNIEXPORT jboolean BRIDGE(selectLasso)(JNIEnv *env, jobject, jintArray xy, jint mode)
{
    return edit([&] {
        std::vector<int32_t> points;
        return readLasso(env, xy, points) && g_core.selectLasso(std::move(points), mode);
    });
}

JNIEXPORT jlong BRIDGE(selectionRevision)(JNIEnv *, jobject)
{
    return g_core.selectionRevision();
}

JNIEXPORT jboolean BRIDGE(hasTransformSelection)(JNIEnv *, jobject)
{
    return g_core.hasTransformSelection();
}

JNIEXPORT jboolean BRIDGE(resolveTransformSelection)(JNIEnv *, jobject, jboolean restore)
{
    return g_core.resolveTransformSelection(restore != JNI_FALSE);
}

JNIEXPORT jintArray BRIDGE(selectionOutline)(JNIEnv *env, jobject)
{
    const auto &shape = g_core.displayedSelection().shape;
    if (!shape) return nullptr;
    const auto &xy = shape->outline;
    auto result = env->NewIntArray(jsize(xy.size()));
    if (result && !xy.empty()) {
        env->SetIntArrayRegion(result, 0, jsize(xy.size()), reinterpret_cast<const jint *>(xy.data()));
    }
    return env->ExceptionCheck() ? nullptr : result;
}

JNIEXPORT jboolean BRIDGE(renderSelectionMask)(JNIEnv *env, jobject, jbyteArray pixels, jint width, jint height)
{
    if (!pixels || env->ExceptionCheck()) return JNI_FALSE;
    // Most compound outlines are binary. Skip pinning or copying the transfer array in that case.
    const auto &shape = g_core.displayedSelection().shape;
    if (!shape || shape->alpha.empty()) return JNI_FALSE;
    const auto capacity = env->GetArrayLength(pixels);
    auto *data = env->GetByteArrayElements(pixels, nullptr);
    if (!data) return JNI_FALSE;
    const bool rendered = g_core.renderSelectionMask(reinterpret_cast<uint8_t *>(data), width, height, capacity);
    env->ReleaseByteArrayElements(pixels, data, rendered ? 0 : JNI_ABORT);
    return rendered && !env->ExceptionCheck() ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean BRIDGE(deselect)(JNIEnv *, jobject)
{
    return g_core.deselect();
}

JNIEXPORT jboolean BRIDGE(adjustSelection)(JNIEnv *, jobject, jint expand, jint smooth, jint feather)
{
    return edit([&] { return g_core.adjustSelection(expand, smooth, feather); });
}

JNIEXPORT jboolean BRIDGE(applySelectionModifiers)(JNIEnv *, jobject, jint expand, jint smooth, jint feather)
{
    return edit([&] { return g_core.applySelectionModifiers(expand, smooth, feather); });
}

JNIEXPORT jboolean BRIDGE(colorSelection)(JNIEnv *, jobject, jboolean similar, jint x, jint y, jint tolerance,
                                         jint sampleLayers, jint expand, jint feather, jint closeGap, jint smooth,
                                         jint mode, jboolean preview)
{
    return edit([&] {
        return g_core.colorSelection({similar == JNI_TRUE, x, y, tolerance, sampleLayers, expand,
                                      feather, closeGap, smooth, mode}, preview);
    });
}

JNIEXPORT jboolean BRIDGE(updateSelectionPreview)(JNIEnv *, jobject, jint tolerance)
{
    return edit([&] { return g_core.updateSelectionPreview(tolerance); });
}

JNIEXPORT jboolean BRIDGE(commitSelectionPreview)(JNIEnv *, jobject)
{
    return edit([] { return g_core.commitSelectionPreview(); });
}

JNIEXPORT jboolean BRIDGE(cancelSelectionPreview)(JNIEnv *, jobject)
{
    return g_core.cancelSelectionPreview();
}

JNIEXPORT jobjectArray BRIDGE(storedSelectionFieldsWithHosts)(JNIEnv *env, jobject, jintArray hostIndices)
{
    const auto &doc = g_core.document();
    const auto &items = doc.selections;
    if (!hostIndices || (items && env->GetArrayLength(hostIndices) < int(items->size()))) return nullptr;
    auto type = env->FindClass("java/lang/String");
    if (!type) return nullptr;
    auto fields = env->NewObjectArray(items ? jsize(items->size() * 2) : 0, type, nullptr);
    if (!fields || !items) return fields;
    int index = 0;
    jchar buffer[MaxNameLength];
    jint hosts[MaxStoredSelections];
    for (const auto &item : *items) {
        hosts[index / 2] = item.hostId ? doc.indexOf(item.hostId) : -1;
        for (const auto *text : {&item.id, &item.name}) {
            std::copy(text->begin(), text->end(), buffer);
            auto value = env->NewString(buffer, jsize(text->size()));
            if (!value) return nullptr;
            env->SetObjectArrayElement(fields, index++, value);
            env->DeleteLocalRef(value);
            if (env->ExceptionCheck()) return nullptr;
        }
    }
    env->SetIntArrayRegion(hostIndices, 0, jsize(items->size()), hosts);
    return env->ExceptionCheck() ? nullptr : fields;
}

JNIEXPORT jbyteArray BRIDGE(storedSelectionMask)(JNIEnv *env, jobject, jstring id)
{
    jbyteArray result = nullptr;
    const bool ok = edit([&] {
        std::u16string key;
        if (!readName(env, id, key)) return false;
        const auto &doc = g_core.document();
        const auto *item = doc.findSelection(key);
        if (!item) return false;
        result = env->NewByteArray(canvasSize());
        if (!result) return false;
        uint8_t row[MaxSide];
        for (int y = 0; y < doc.height; ++y) {
            item->maskRow(doc.width, y, row);
            env->SetByteArrayRegion(result, y * doc.width, doc.width, reinterpret_cast<const jbyte *>(row));
            if (env->ExceptionCheck()) return false;
        }
        return true;
    });
    return ok ? result : nullptr;
}

JNIEXPORT jintArray BRIDGE(storedSelectionThumbnail)(JNIEnv *env, jobject, jstring id)
{
    jintArray result = nullptr;
    const bool ok = edit([&] {
        std::u16string key;
        if (!readName(env, id, key)) return false;
        const auto &doc = g_core.document();
        const auto *item = doc.findSelection(key);
        if (!item) return false;
        constexpr int size = SelectionThumbnailSide * SelectionThumbnailSide;
        Pixel buffer[size];
        item->thumbnail(doc.width, doc.height, buffer);
        result = env->NewIntArray(size);
        if (!result) return false;
        env->SetIntArrayRegion(result, 0, size, reinterpret_cast<const jint *>(buffer));
        return !env->ExceptionCheck();
    });
    return ok ? result : nullptr;
}

JNIEXPORT jboolean BRIDGE(writeSelectionForHost)(JNIEnv *env, jobject, jstring id, jstring name,
                                               jboolean create, jlong host)
{
    return edit([&] {
        std::u16string key, text;
        if (!readName(env, id, key) || !readName(env, name, text)) return false;
        return create ? g_core.saveSelection(std::move(key), std::move(text), host)
                      : g_core.renameSelection(key, std::move(text));
    });
}

JNIEXPORT jboolean BRIDGE(updateSelection)(JNIEnv *env, jobject, jstring id)
{
    return edit([&] {
        std::u16string key;
        return readName(env, id, key) && g_core.updateSelection(key);
    });
}

JNIEXPORT jboolean BRIDGE(deleteSelection)(JNIEnv *env, jobject, jstring id)
{
    return edit([&] {
        std::u16string key;
        return readName(env, id, key) && g_core.deleteSelection(key);
    });
}

JNIEXPORT jboolean BRIDGE(selectionFromLayer)(JNIEnv *, jobject, jint index, jint mode)
{
    return edit([&] { return g_core.selectFromLayer(index, mode); });
}

JNIEXPORT jboolean BRIDGE(loadSelection)(JNIEnv *env, jobject, jstring id, jint mode)
{
    return edit([&] {
        std::u16string key;
        return readName(env, id, key) && g_core.loadSelection(key, mode);
    });
}

JNIEXPORT jboolean BRIDGE(invertSelection)(JNIEnv *, jobject)
{
    return edit([] { return g_core.invertSelection(); });
}

JNIEXPORT jboolean BRIDGE(copySelectionToNewLayer)(JNIEnv *env, jobject, jboolean cut, jstring name)
{
    return edit([&] {
        std::u16string text;
        return readName(env, name, text) && g_core.copySelectionToNewLayer(cut, std::move(text));
    });
}

JNIEXPORT jboolean BRIDGE(moveSelection)(JNIEnv *, jobject, jint dx, jint dy, jboolean copy)
{
    return edit([&] { return g_core.moveSelection(dx, dy, copy); });
}

JNIEXPORT jboolean BRIDGE(hasCopyablePixels)(JNIEnv *, jobject)
{
    return edit([] { return g_core.hasCopyablePixels(); });
}

JNIEXPORT jboolean BRIDGE(copySelection)(JNIEnv *env, jobject, jintArray pixels)
{
    const auto &doc = g_core.document();
    return exportArgb(env, pixels, doc.active, g_core.editBounds(),
                      doc.active >= 0 && doc.layers[doc.active].maskSelected, true);
}

JNIEXPORT jboolean BRIDGE(pasteSelection)(JNIEnv *env, jobject, jint x, jint y, jint w, jint h, jintArray pixels)
{
    return edit([&] {
        auto source = importArgb(env, pixels, w, h);
        return source && g_core.pasteSelection(x, y, *source);
    });
}

JNIEXPORT void BRIDGE(setUndoLimit)(JNIEnv *, jobject, jint limit)
{
    g_core.setUndoLimit(limit);
}

JNIEXPORT jboolean BRIDGE(clearUndoHistory)(JNIEnv *, jobject, jint expectedUndo, jint expectedRedo)
{
    return edit([&] { return g_core.clearUndoHistory(expectedUndo, expectedRedo); });
}

JNIEXPORT jboolean BRIDGE(undo)(JNIEnv *, jobject)
{
    return edit([] { return g_core.undo(); });
}

JNIEXPORT jboolean BRIDGE(redo)(JNIEnv *, jobject)
{
    return edit([] { return g_core.redo(); });
}

JNIEXPORT jlong BRIDGE(configureRasterSurface)(JNIEnv *env, jobject, jint pw, jint ph, jbyteArray pattern,
                                               jfloat scale, jint mw, jint mh, jbyteArray mask, jfloat ratio,
                                               jfloat spacing, jfloat angle, jint blend,
                                               jboolean flipX, jboolean flipY,
                                               jfloat scatter, jboolean scatterBothAxes, jfloat textureMinimum,
                                               jint textureMode, jboolean textureSoft, jfloat textureStrength,
                                               jbyteArray patternAlpha, jint textureBackground,
                                               jint maskFrames, jint maskMode,
                                               jint primaryWidth, jint primaryHeight, jbyteArray primary,
                                               jint primaryFrames, jint primaryMode)
{
    using Pipe = DesktopRaster::TipPipe;
    if (primary && (primaryFrames < 2 || primaryMode == Pipe::Static)) return 0;
    try {
        DesktopRaster::BrushSurface surface{pw, ph, scale, ratio, spacing, angle, blend, {},
                                            flipX != JNI_FALSE, flipY != JNI_FALSE,
                                            scatter, scatterBothAxes != JNI_FALSE, textureMinimum,
                                            textureMode, textureSoft != JNI_FALSE, textureStrength, {},
                                            Pixel(textureBackground), {}, {}};
        const auto read = [&](jbyteArray bytes, int w, int h, int edge, std::vector<uint8_t> &out, int count = 1) {
            if (!bytes) return w == 0 && h == 0;
            if (w < 1 || w > edge || h < 1 || h > edge) return false;
            const int size = w * h * count; // At most 512² × 64 for masks or 2048² for patterns.
            if (size > MaxMaskBytes || env->GetArrayLength(bytes) != size || env->ExceptionCheck()) return false;
            out.resize(size);
            env->GetByteArrayRegion(bytes, 0, size, reinterpret_cast<jbyte *>(out.data()));
            return !env->ExceptionCheck();
        };
        const auto readPipe = [&](Pipe &pipe, jbyteArray bytes, int w, int h, int count, int mode) {
            if (count < 1 || count > MaxMaskFrames || mode < Pipe::Static || mode > Pipe::Pressure ||
                (mode == Pipe::Static ? count != 1 : !bytes)) return false;
            pipe.width = w;
            pipe.height = h;
            pipe.mode = mode;
            return read(bytes, w, h, MaxStampSide, pipe.pixels, count);
        };
        if (!read(pattern, pw, ph, 2048, surface.pattern) ||
            (patternAlpha && !read(patternAlpha, pw, ph, 2048, surface.patternAlpha)) ||
            !readPipe(surface.mask, mask, mw, mh, maskFrames, maskMode) ||
            !readPipe(surface.primary, primary, primaryWidth, primaryHeight, primaryFrames, primaryMode)) return 0;
        return g_core.configureSurface(std::move(surface));
    } catch (...) {
        return 0;
    }
}

JNIEXPORT jboolean BRIDGE(beginStroke)(JNIEnv *, jobject, jfloat x, jfloat y, jfloat pressure,
                                       jint color, jfloat size, jint brush, jint endColor, jlong surface)
{
    return g_core.withSurface(size, surface, g_core, [&] {
        return g_core.beginStroke(x, y, pressure, Pixel(color), size, brush, Pixel(endColor));
    });
}

JNIEXPORT jboolean BRIDGE(beginSymmetricStroke)(JNIEnv *env, jobject, jfloat x, jfloat y, jfloat pressure,
                                                jint color, jfloat size, jint brush, jfloatArray copies,
                                                jlong surface)
{
    if (!copies) return JNI_FALSE;
    const int length = env->GetArrayLength(copies);
    if (length < 6 || length > MaxStrokeCopies * 6 || length % 6) return JNI_FALSE;
    jfloat matrices[MaxStrokeCopies * 6];
    env->GetFloatArrayRegion(copies, 0, length, matrices);
    if (env->ExceptionCheck()) return JNI_FALSE;
    return g_core.withSurface(size, surface, g_core, [&] {
        return g_core.beginSymmetricStroke(x, y, pressure, Pixel(color), size, brush, matrices, length / 6);
    });
}

JNIEXPORT jboolean BRIDGE(stampShape)(JNIEnv *env, jobject, jint x, jint y, jint w, jint h, jobject source)
{
    if (!source) return JNI_FALSE;
    const auto type = env->GetObjectClass(source);
    if (!type) return JNI_FALSE;
    const auto read = env->GetMethodID(type, "read", "(II)[I");
    if (!read) return JNI_FALSE;
    return edit([&] {
        return g_core.stampShape(x, y, w, h, [&](int offset, int count, Pixel *out) {
            auto pixels = static_cast<jintArray>(env->CallObjectMethod(source, read, offset / w, count / w));
            if (env->ExceptionCheck() || !pixels) return false;
            const bool enough = env->GetArrayLength(pixels) >= count;
            if (enough) env->GetIntArrayRegion(pixels, 0, count, reinterpret_cast<jint *>(out));
            env->DeleteLocalRef(pixels);
            return enough && !env->ExceptionCheck();
        });
    });
}

JNIEXPORT jboolean BRIDGE(beginShapeStroke)(JNIEnv *env, jobject, jfloat x, jfloat y, jint color,
                                            jfloat size, jint brush, jboolean fill, jboolean center, jboolean square,
                                            jfloat cornerRadius, jfloatArray vertices, jfloatArray copies)
{
    jfloat matrices[MaxStrokeCopies * 6];
    const int count = readCopies(env, copies, matrices);
    if (count < 0 || !vertices) return JNI_FALSE;
    const int length = env->GetArrayLength(vertices);
    if (length > MaxShapeVertices * 2 || length % 2) return JNI_FALSE;
    jfloat points[MaxShapeVertices * 2];
    if (length) env->GetFloatArrayRegion(vertices, 0, length, points);
    return !env->ExceptionCheck() &&
           g_core.beginShapeStroke(x, y, Pixel(color), size, brush, fill, center, square, cornerRadius,
                                   points, length / 2, matrices, count);
}

JNIEXPORT jboolean BRIDGE(hasKritaBrushes)(JNIEnv *, jobject)
{
    return hasKritaBrushes();
}

JNIEXPORT jfloatArray BRIDGE(loadKritaPreset)(JNIEnv *env, jobject, jstring filename)
{
#ifdef REVERIE_KRITA
    std::u16string name;
    DesktopRaster::PresetSettings settings;
    auto result = env->NewFloatArray(settings.size());
    if (!result || !edit([&] { return readName(env, filename, name) && g_core.loadPreset(name, settings); })) {
        return nullptr;
    }
    env->SetFloatArrayRegion(result, 0, settings.size(), settings.data());
    return env->ExceptionCheck() ? nullptr : result;
#else
    (void)env; (void)filename;
    return nullptr;
#endif
}

JNIEXPORT jbyteArray BRIDGE(renderStampPreview)(JNIEnv *env, jobject, jfloatArray config, jint width, jint height,
                                               jbyteArray mask, jlong surface, jfloat scatter, jboolean scatterBothAxes,
                                               jfloat sizeMinimum, jfloat opacityMinimum, jfloat flowMinimum,
                                               jfloatArray variation)
{
    return renderBrushPreview(env, [&](std::vector<uint8_t> &frame) {
        DesktopRaster::PresetSettings settings;
        BrushPreviewPressure pressure;
        if (!readBrushPreview(env, config, settings, pressure)) return false;
        DesktopRaster::SampledTip stamp{width, height, nullptr, scatter, scatterBothAxes != JNI_FALSE,
                                        {sizeMinimum, opacityMinimum, flowMinimum}};
        if (!readStampVariation(env, variation, stamp.response)) return false;
        stamp.mask = readStampMask(env, width, height, mask);
        return stamp.mask && g_core.renderStampPreview(stamp, settings, surface, pressure, frame);
    });
}

JNIEXPORT jbyteArray BRIDGE(renderPresetPreview)(JNIEnv *env, jobject, jstring filename,
                                                jfloatArray edits, jstring dynamics)
{
#ifdef REVERIE_KRITA
    return renderBrushPreview(env, [&](std::vector<uint8_t> &frame) {
        std::u16string name, overrides;
        if (!edits || !readName(env, filename, name) || !readName<32768>(env, dynamics, overrides)) return false;
        DesktopRaster::PresetSettings settings;
        const auto count = env->GetArrayLength(edits);
        BrushPreviewPressure pressure;
        if (count && !readBrushPreview(env, edits, settings, pressure)) return false;
        return g_core.renderPresetPreview(name, count ? &settings : nullptr, overrides, pressure, frame);
    });
#else
    (void)env; (void)filename; (void)edits; (void)dynamics;
    return nullptr;
#endif
}

JNIEXPORT jstring BRIDGE(presetDynamics)(JNIEnv *env, jobject)
{
#ifdef REVERIE_KRITA
    std::u16string config;
    if (!edit([&] { config = g_core.presetDynamics(); return config.size() <= 32768; })) return nullptr;
    return env->NewString(reinterpret_cast<const jchar *>(config.data()), jsize(config.size()));
#else
    (void)env;
    return nullptr;
#endif
}

JNIEXPORT jboolean BRIDGE(setPresetDynamics)(JNIEnv *env, jobject, jstring config)
{
#ifdef REVERIE_KRITA
    return edit([&] {
        std::u16string text;
        return readName<32768>(env, config, text) && g_core.setPresetDynamics(text);
    });
#else
    (void)env; (void)config;
    return false;
#endif
}

JNIEXPORT jboolean BRIDGE(beginPresetStroke)(JNIEnv *env, jobject, jfloat x, jfloat y, jfloat pressure,
                                             jint color, jfloat size, jfloat flow, jfloat angle,
                                             jfloat spacing, jboolean erase, jfloatArray copies,
                                             jfloat tiltX, jfloat tiltY, jfloat rotation)
{
#ifdef REVERIE_KRITA
    jfloat matrices[MaxStrokeCopies * 6];
    const int count = readCopies(env, copies, matrices);
    if (count < 0 || g_core.painting()) return JNI_FALSE;
    const auto started = edit([&] {
        return g_core.beginPresetStroke(x, y, pressure, Pixel(color), size, flow,
                                        angle, spacing, erase, matrices, count, {tiltX, tiltY, rotation});
    });
    if (!started) g_core.cancelStroke();
    return started;
#else
    (void)env; (void)x; (void)y; (void)pressure; (void)color; (void)size;
    (void)flow; (void)angle; (void)spacing; (void)erase; (void)copies;
    (void)tiltX; (void)tiltY; (void)rotation;
    return JNI_FALSE;
#endif
}

JNIEXPORT jboolean BRIDGE(beginKritaStroke)(JNIEnv *env, jobject, jfloat x, jfloat y, jfloat pressure,
                                            jint color, jfloat size, jint kind, jfloat ratio, jfloat hardness,
                                            jfloat spacing, jfloat angle, jboolean erase, jfloatArray copies)
{
    jfloat matrices[MaxStrokeCopies * 6];
    const int count = readCopies(env, copies, matrices);
    return count >= 0 && edit([&] {
        return g_core.beginKritaStroke(x, y, pressure, Pixel(color), size, kind, ratio, hardness,
                                       spacing, angle, erase, matrices, count);
    });
}

JNIEXPORT jboolean BRIDGE(beginStampStroke)(JNIEnv *env, jobject, jfloat x, jfloat y, jfloat pressure,
                                            jint color, jfloat size, jint width, jint height, jbyteArray mask,
                                            jfloat spacing, jfloat angle, jboolean erase, jfloatArray copies,
                                            jlong surface, jfloat scatter, jboolean scatterBothAxes,
                                            jfloat sizeMinimum, jfloat opacityMinimum, jfloat flowMinimum,
                                            jfloatArray variation, jfloat tiltX, jfloat tiltY, jfloat rotation)
{
    DesktopRaster::StampPressure response{sizeMinimum, opacityMinimum, flowMinimum};
    if (!copies || !readStampVariation(env, variation, response)) return JNI_FALSE;
    jfloat matrices[MaxStrokeCopies * 6];
    const int count = readCopies(env, copies, matrices);
    if (count < 0) return JNI_FALSE;
    const auto *pixels = readStampMask(env, width, height, mask);
    return pixels && g_core.withSurface(size, surface, g_core, [&] {
        return g_core.beginStampStroke(x, y, pressure, Pixel(color), size, width, height, pixels,
                                       spacing, angle, erase, matrices, count, scatter, scatterBothAxes != JNI_FALSE,
                                       response, {tiltX, tiltY, rotation});
    });
}

JNIEXPORT jboolean BRIDGE(beginGradientStroke)(JNIEnv *env, jobject, jfloat x, jfloat y, jint kind, jint repeat,
                                               jfloatArray positions, jintArray colors,
                                               jint blendMode, jfloat opacity, jboolean dither)
{
    if (!positions || !colors) return JNI_FALSE;
    const int count = env->GetArrayLength(positions);
    if (count < 2 || count > MaxGradientStops || env->GetArrayLength(colors) != count) return JNI_FALSE;
    jfloat stops[MaxGradientStops];
    Pixel values[MaxGradientStops];
    env->GetFloatArrayRegion(positions, 0, count, stops);
    if (env->ExceptionCheck()) return JNI_FALSE;
    env->GetIntArrayRegion(colors, 0, count, reinterpret_cast<jint *>(values));
    if (env->ExceptionCheck()) return JNI_FALSE;
    return edit([&] {
        return g_core.beginGradientStroke(x, y, kind, repeat, stops, values, count,
                                          BlendMode(blendMode), opacity, dither);
    });
}

JNIEXPORT jboolean BRIDGE(beginLiquify)(JNIEnv *env, jobject, jfloat x, jfloat y, jfloat pressure,
                                        jfloat size, jint mode, jfloat strength, jfloat hardness, jintArray indices)
{
    return edit([&] {
        int rows[MaxLayers];
        const int count = indices ? readLayerIndices(env, indices, rows) : 0;
        return g_core.beginLiquify(x, y, pressure, size, mode, strength, hardness, indices ? rows : nullptr, count);
    });
}

JNIEXPORT jint BRIDGE(processScratchpad)(JNIEnv *env, jobject, jint action, jint width, jint height,
                                        jfloatArray input, jint count, jint brush, jint ink, jfloat size, jfloat flow,
                                        jfloat angle, jfloat spacing, jint shape, jfloat ratio, jfloat hardness,
                                        jbyteArray output, jintArray elapsedMs,
                                        jint stampWidth, jint stampHeight, jbyteArray stampMask, jlong surface,
                                        jfloat scatter, jboolean scatterBothAxes,
                                        jfloat sizeMinimum, jfloat opacityMinimum, jfloat flowMinimum,
                                        jfloatArray variation, jfloatArray tiltInput)
{
    if (width < 1 || height < 1 || width > DesktopRaster::ScratchSide || height > DesktopRaster::ScratchSide ||
        count < 0 || count > MaxBatch || (count && !validBuffer(env, input, 3 * count))) return -1;
    const int bytes = width * height * 4;
    const auto op = static_cast<DesktopRaster::ScratchOp>(action);
    if (op != DesktopRaster::ScratchOp::Clear && !validBuffer(env, output, bytes)) return -1;
    DesktopRaster::SampledTip stamp{stampWidth, stampHeight, nullptr, scatter, scatterBothAxes != JNI_FALSE,
                                    {sizeMinimum, opacityMinimum, flowMinimum}};
    if (op == DesktopRaster::ScratchOp::Begin && brush == DesktopRaster::ScratchStamp) {
        if (!readStampVariation(env, variation, stamp.response)) return -1;
        stamp.mask = readStampMask(env, stampWidth, stampHeight, stampMask);
        if (!stamp.mask) return -1;
    }
    jfloat points[MaxBatch * 3];
    if (count) env->GetFloatArrayRegion(input, 0, count * 3, points);
    if (env->ExceptionCheck()) return -1;
    PenTilt tilts[MaxBatch];
    if (!readTilts(env, tiltInput, count, tilts)) return -1;
    jint times[MaxBatch];
    if (elapsedMs && count) {
        if (!validBuffer(env, elapsedMs, count)) return -1;
        env->GetIntArrayRegion(elapsedMs, 0, count, times);
        if (env->ExceptionCheck()) return -1;
    }
    try {
        const uint8_t *frame = nullptr;
        const int flags = g_core.scratch(op, width, height, points, count, brush, Pixel(ink), size, flow, angle,
                                         spacing, shape, ratio, hardness, frame, elapsedMs ? times : nullptr, stamp,
                                         surface, tiltInput ? tilts : nullptr);
        if (frame) env->SetByteArrayRegion(output, 0, bytes, reinterpret_cast<const jbyte *>(frame));
        return env->ExceptionCheck() ? -1 : flags;
    } catch (...) {
        return -1;
    }
}

JNIEXPORT jboolean BRIDGE(moveStroke)(JNIEnv *env, jobject, jfloatArray input, jint count, jintArray elapsedMs,
                                     jfloatArray tiltInput)
{
    if (count <= 0 || count > MaxBatch || !validBuffer(env, input, count * 3)) return JNI_FALSE;
    jfloat samples[MaxBatch * 3];
    env->GetFloatArrayRegion(input, 0, count * 3, samples);
    if (env->ExceptionCheck()) return JNI_FALSE;
    PenTilt tilts[MaxBatch];
    if (!readTilts(env, tiltInput, count, tilts)) return JNI_FALSE;
    jint times[MaxBatch];
    if (elapsedMs) {
        if (!validBuffer(env, elapsedMs, count)) return JNI_FALSE;
        env->GetIntArrayRegion(elapsedMs, 0, count, times);
        if (env->ExceptionCheck()) return JNI_FALSE;
    }
    return edit([&] {
        return g_core.moveStroke(samples, count, elapsedMs ? times : nullptr, tiltInput ? tilts : nullptr);
    });
}

JNIEXPORT jboolean BRIDGE(stashFreehand)(JNIEnv *, jobject)
{
    return edit([] { return g_core.stashFreehand(); });
}

JNIEXPORT jboolean BRIDGE(restoreFreehand)(JNIEnv *, jobject)
{
    return edit([] { return g_core.restoreFreehand(); });
}

JNIEXPORT jboolean BRIDGE(endStroke)(JNIEnv *, jobject)
{
    const auto committed = edit([] { return g_core.endStroke(); });
    if (!committed) g_core.cancelStroke();
    return committed;
}

JNIEXPORT void BRIDGE(cancelStroke)(JNIEnv *, jobject)
{
    g_core.cancelStroke();
}

JNIEXPORT jboolean BRIDGE(fill)(JNIEnv *, jobject, jint x, jint y, jint color)
{
    return edit([&] { return g_core.fill(x, y, Pixel(color)); });
}

JNIEXPORT jboolean BRIDGE(encloseAndFill)(JNIEnv *env, jobject, jintArray xy, jint ink, jint tolerance,
                                          jint sampling, jint expand, jint feather, jint gap, jint method,
                                          jint color, jboolean contour, jboolean erase)
{
    return edit([&] {
        std::vector<int32_t> points;
        const EncloseFill options{Pixel(ink), tolerance, sampling, expand, feather, gap, method,
                                  Pixel(color), bool(contour), bool(erase)};
        return readLasso(env, xy, points) && g_core.encloseAndFill(std::move(points), options);
    });
}

JNIEXPORT jboolean BRIDGE(startFill)(JNIEnv *env, jobject, jint x, jint y, jint color, jint tolerance,
                                    jint sampleLayers, jint expand, jint feather, jint closeGap,
                                    jfloat opacity, jint mode, jintArray pattern, jint width, jint height)
{
    return edit([&] {
        FillPreview fill{};
        fill.seed = {false, x, y, tolerance, sampleLayers, expand, feather, closeGap, 0, 0};
        fill.color = Pixel(color);
        fill.blendMode = BlendMode(mode);
        fill.opacity = opacity;
        if (pattern) {
            if (width < 1 || height < 1 || width > 2048 || height > 2048 ||
                env->GetArrayLength(pattern) != width * height) return false;
            fill.tileWidth = width;
            fill.tileHeight = height;
            fill.tile.resize(width * height);
            env->GetIntArrayRegion(pattern, 0, width * height, reinterpret_cast<jint *>(fill.tile.data()));
            if (env->ExceptionCheck()) return false;
        } else if (width || height) return false;
        return g_core.beginFillPreview(std::move(fill));
    });
}

JNIEXPORT jboolean BRIDGE(updateFillPreview)(JNIEnv *, jobject, jint tolerance)
{
    return edit([&] { return g_core.updateFillPreview(tolerance); });
}

JNIEXPORT jboolean BRIDGE(commitFillPreview)(JNIEnv *, jobject)
{
    return edit([&] { return g_core.commitFillPreview(); });
}

JNIEXPORT jboolean BRIDGE(cancelFillPreview)(JNIEnv *, jobject)
{
    return g_core.cancelFillPreview();
}

JNIEXPORT jint BRIDGE(pickColor)(JNIEnv *, jobject, jint x, jint y, jint sampleLayers)
{
    try {
        return jint(g_core.pickColor(x, y, sampleLayers));
    } catch (...) {
        return 0;
    }
}

JNIEXPORT jint BRIDGE(pick)(JNIEnv *, jobject, jint x, jint y)
{
    try {
        return jint(g_core.pick(x, y));
    } catch (...) {
        return 0;
    }
}

JNIEXPORT jint BRIDGE(pickFrame)(JNIEnv *, jobject, jint x, jint y, jint background)
{
    return jint(g_core.pickFrame(x, y, background));
}

JNIEXPORT jint BRIDGE(pickSolo)(JNIEnv *, jobject, jint x, jint y, jint index, jint mode)
{
    try {
        return jint(g_core.pickSolo(x, y, index, mode));
    } catch (...) {
        return 0;
    }
}

JNIEXPORT jboolean BRIDGE(readLayer)(JNIEnv *env, jobject, jint index, jintArray pixels, jboolean mask)
{
    const auto &doc = g_core.document();
    return exportArgb(env, pixels, index, {0, 0, doc.width, doc.height}, mask);
}

JNIEXPORT jboolean BRIDGE(render)(JNIEnv *env, jobject, jintArray pixels)
{
    const int count = canvasSize();
    if (!validBuffer(env, pixels, count)) return JNI_FALSE;
    return edit([&] {
        env->SetIntArrayRegion(pixels, 0, count, reinterpret_cast<const jint *>(g_core.render()));
        return !env->ExceptionCheck();
    });
}

JNIEXPORT jbyteArray BRIDGE(encodeWebp)(JNIEnv *env, jobject)
{
    const auto &doc = g_core.document();
    return encodeWebp(env, doc.width, doc.height, std::nullopt, [&](WebPPicture &picture) {
        // x64 stores straight ARGB as BGRA. The encoder owns its copy, never a document tile.
        const auto *bgra = reinterpret_cast<const uint8_t *>(g_core.render());
        return bgra && WebPPictureImportBGRA(&picture, bgra, doc.width * 4);
    });
}

JNIEXPORT jbyteArray BRIDGE(encodeWebpFrame)(JNIEnv *env, jobject, jintArray pixels, jint width, jint height)
{
    return encodeWebpPixels(env, pixels, width, height, std::nullopt);
}

JNIEXPORT jbyteArray BRIDGE(encodeLossyWebpFrame)(JNIEnv *env, jobject, jintArray pixels,
                                                  jint width, jint height, jint quality)
{
    return encodeWebpPixels(env, pixels, width, height, quality);
}

// A compact immutable description. Bitmap transfers remain per key and never use a JNI object graph.
// Empty represents a static document. Allocation failure must never be mistaken for a static document.
JNIEXPORT jintArray BRIDGE(timelineData)(JNIEnv *env, jobject)
{
    const auto &doc = g_core.document();
    if (!doc.animation) return env->NewIntArray(0);
    const auto &a = *doc.animation;
    jintArray result = nullptr;
    const auto ok = edit([&] {
        const auto &cycles = a.cycleList();
        std::vector<jint> data{a.fps, a.first, a.last, a.current, a.custom ? 1 : 0, int(cycles.size())};
        for (const auto &cycle : cycles) {
            data.insert(data.end(), {cycle.startFrame, cycle.endFrame, cycle.plays});
        }
        data.push_back(int(a.cameraKeys().size()));
        for (const auto &key : a.cameraKeys()) {
            data.insert(data.end(), {
                key.time, cameraBits(key.tx), cameraBits(key.ty), cameraBits(key.scale), cameraBits(key.rotation)
            });
        }
        // Only the index crosses JNI while scrubbing. The host caches payloads by live ID and revision.
        const size_t countSlot = data.size();
        data.push_back(0);
        for (int i = 0; i < int(doc.layers.size()); ++i) {
            const auto &layer = doc.layers[i];
            if (!layer.motion) continue;
            const auto revision = layer.motion->revision;
            ++data[countSlot];
            data.insert(data.end(), {i, jint(revision >> 32), jint(revision), jint(layer.id >> 32), jint(layer.id)});
        }
        data.push_back(a.backgroundId ? doc.indexOf(a.backgroundId) : -1);
        data.push_back(a.foregroundId ? doc.indexOf(a.foregroundId) : -1);
        // Zero count means no storyboard. Keep the script off the scrubbing path.
        data.push_back(a.storyboard ? a.storyboard->count : 0);
        if (a.storyboard) {
            const auto &b = *a.storyboard;
            data.insert(data.end(), {
                jint(b.scriptRevision >> 32), jint(b.scriptRevision), a.storyboardId ? doc.indexOf(a.storyboardId) : -1,
                b.fps, int(b.single), int(b.times.size())
            });
            data.insert(data.end(), b.times.begin(), b.times.end());
        }
        const int64_t audioStamp = a.audio ? a.audio->revision : 0;
        data.insert(data.end(), {jint(audioStamp >> 32), jint(audioStamp)});
        for (int i = 0; i < int(doc.layers.size()); ++i) {
            const auto &track = doc.layers[i].track;
            if (!track) continue;
            data.insert(data.end(), {i, track->lastHold, track->onion ? 1 : 0, int(track->keys.size())});
            for (const auto &key : track->keys) {
                data.push_back(key.time);
                data.push_back(key.tag);
            }
        }
        result = env->NewIntArray(jsize(data.size()));
        if (!result) return false;
        env->SetIntArrayRegion(result, 0, jsize(data.size()), data.data());
        return !env->ExceptionCheck();
    });
    return ok ? result : nullptr;
}

JNIEXPORT jboolean BRIDGE(readTimelineKey)(JNIEnv *env, jobject, jint index, jint time, jintArray pixels)
{
    const auto &doc = g_core.document();
    if (g_core.painting() || index < 0 || index >= int(doc.layers.size()) ||
        !validBuffer(env, pixels, doc.width * doc.height)) return JNI_FALSE;
    const auto &track = doc.layers[index].track;
    const auto *key = track ? track->frameAt(time) : nullptr;
    if (!key || key->time != time) return JNI_FALSE;
    return edit([&] {
        Pixel row[MaxSide];
        for (int y = 0; y < doc.height; ++y) {
            key->image->readRow(y, row);
            env->SetIntArrayRegion(pixels, y * doc.width, doc.width, reinterpret_cast<const jint *>(row));
            if (env->ExceptionCheck()) return false;
        }
        return true;
    });
}

JNIEXPORT jint BRIDGE(renderTimelineKeyPreview)(JNIEnv *env, jobject, jlong revision, jlong layerId, jint time,
                                                jintArray pixels, jint width, jint height)
{
    if (!validDimensions(width, height, 1) || !validBuffer(env, pixels, width * height)) return -1;
    try {
        return g_core.renderTimelineKeyPreview(revision, layerId, time, width, height, [&](int y, const Pixel *row) {
            env->SetIntArrayRegion(pixels, y * width, width, reinterpret_cast<const jint *>(row));
            return !env->ExceptionCheck();
        });
    } catch (...) {
        return -1;
    }
}

JNIEXPORT jboolean BRIDGE(stageTimelineKey)(JNIEnv *env, jobject, jint index, jint time, jint tag,
                                            jint hold, jboolean onion, jintArray pixels)
{
    return edit([&] {
        const auto *doc = g_core.stagedTimeline();
        return doc && g_core.stageTimelineKey(index, time, tag, hold, onion == JNI_TRUE,
                                              importArgb(env, pixels, doc->width, doc->height));
    });
}

JNIEXPORT jboolean BRIDGE(installTimeline)(JNIEnv *env, jobject, jint fps, jint first, jint last, jint current,
                                          jboolean custom, jintArray data, jintArray keys,
                                          jint background, jint foreground, jintArray board, jstring script,
                                          jstring manifest, jobjectArray sources)
{
    return edit([&] {
        TimelineCycles cycles;
        TimelineCamera camera;
        std::shared_ptr<TimelineStoryboard> storyboard;
        int row = -1;
        std::shared_ptr<TimelineAudio> audio;
        if (!readAudioAssets(env, manifest, nullptr, sources, audio) ||
            !readTimelineCycles(env, data, cycles) || !readCameraKeys(env, keys, camera) ||
            !readStoryboard(env, board, script, storyboard, row)) return false;
        return g_core.installTimeline(
            fps, first, last, current, custom == JNI_TRUE, std::move(cycles), std::move(camera), background, foreground,
            std::move(storyboard), row, std::move(audio)
        );
    });
}

JNIEXPORT jstring BRIDGE(storyboardScript)(JNIEnv *env, jobject, jlong revision)
{
    const auto &a = g_core.document().animation;
    if (!a || !a->storyboard || a->storyboard->scriptRevision != revision) return nullptr;
    const auto &text = *a->storyboard->script;
    return env->NewString(reinterpret_cast<const jchar *>(text.data()), jsize(text.size()));
}

JNIEXPORT jboolean BRIDGE(writeStoryboard)(JNIEnv *env, jobject, jlong revision, jint action, jint index,
                                           jstring text, jint count, jstring name)
{
    if (action < int(StoryboardAction::Clear) || action > int(StoryboardAction::Remove)) return JNI_FALSE;
    return edit([&] {
        std::u16string label;
        StoryboardText script;
        if (name && !readName(env, name, label)) return false;
        if (text && !readLongText(env, text, script, MaxStoryboardText)) return false;
        return g_core.editStoryboard(
            revision, StoryboardAction(action), index, std::move(script), count, std::move(label)
        );
    });
}

JNIEXPORT jint BRIDGE(beginTimelineMedia)(JNIEnv *, jobject, jlong revision, jlong layerId, jint start, jint fps)
{
    int limit = -1;
    edit([&] {
        limit = g_core.beginTimelineMedia(revision, layerId, start, fps);
        return limit > 0;
    });
    return limit;
}

JNIEXPORT jboolean BRIDGE(stageTimelineMedia)(JNIEnv *env, jobject, jintArray pixels)
{
    return edit([&] {
        const auto &doc = g_core.document();
        return g_core.stageTimelineMedia(importArgb(env, pixels, doc.width, doc.height));
    });
}

JNIEXPORT jboolean BRIDGE(commitTimelineMedia)(JNIEnv *, jobject, jint count)
{
    return edit([&] { return g_core.commitTimelineMedia(count); });
}

JNIEXPORT void BRIDGE(discardTimelineMedia)(JNIEnv *, jobject)
{
    g_core.discardTimelineMedia();
}

JNIEXPORT jboolean BRIDGE(setAutoKeyframes)(JNIEnv *, jobject, jboolean enabled)
{
    return edit([&] { return g_core.setAutoKeyframes(enabled == JNI_TRUE); });
}

JNIEXPORT jboolean BRIDGE(seekTimeline)(JNIEnv *, jobject, jint time)
{
    return edit([&] { return g_core.seekTimeline(time); });
}

JNIEXPORT jboolean BRIDGE(deleteExposure)(JNIEnv *, jobject, jlong revision, jlong layerId)
{
    return edit([&] { return g_core.deleteExposure(revision, layerId); });
}

JNIEXPORT jboolean BRIDGE(editTimeline)(JNIEnv *, jobject, jlong revision, jlong layerId, jint action,
                                       jint time, jint value)
{
    if (action < int(TimelineAction::Enable) || action > int(TimelineAction::Copy)) return JNI_FALSE;
    return edit([&] { return g_core.editTimeline(revision, layerId, TimelineAction(action), time, value); });
}

JNIEXPORT jboolean BRIDGE(hasTimelineClipboard)(JNIEnv *, jobject)
{
    return g_core.hasTimelineClipboard();
}

JNIEXPORT jboolean BRIDGE(editTimelineKeys)(JNIEnv *env, jobject, jlong revision, jlong layerId,
                                            jint action, jintArray times, jint value)
{
    if (!times || action < int(TimelineBatch::Clear) || action > int(TimelineBatch::RippleDuration)) return JNI_FALSE;
    const int count = env->GetArrayLength(times);
    if (count < 1 || count > MaxTimelineKeys) return JNI_FALSE;
    return edit([&] {
        // The Windows JNI definition of jint is not always int.
        std::vector<jint> input(count);
        env->GetIntArrayRegion(times, 0, count, input.data());
        if (env->ExceptionCheck()) return false;
        const std::vector<int> offsets(input.begin(), input.end());
        return g_core.editTimelineKeys(revision, layerId, TimelineBatch(action), offsets, value);
    });
}

JNIEXPORT jboolean BRIDGE(setTimelineSettings)(JNIEnv *, jobject, jlong revision, jint fps, jint first, jint last,
                                              jboolean custom)
{
    return edit([&] { return g_core.setTimelineSettings(revision, fps, first, last, custom == JNI_TRUE); });
}

JNIEXPORT jboolean BRIDGE(setTimelineStatic)(JNIEnv *, jobject, jlong revision, jlong layerId,
                                             jboolean foreground, jboolean enabled)
{
    return edit([&] {
        return g_core.setTimelineStatic(revision, layerId, foreground == JNI_TRUE, enabled == JNI_TRUE);
    });
}

JNIEXPORT jboolean BRIDGE(stageTimelineMotion)(JNIEnv *env, jobject, jint index, jbyteArray data, jstring uuid)
{
    return edit([&] {
        TimelineMotion motion;
        std::u16string id;
        return readName<36>(env, uuid, id) && readMotion(env, data, motion) &&
            g_core.stageTimelineMotion(index, std::move(motion), std::move(id));
    });
}

JNIEXPORT jboolean BRIDGE(writeTimelineMotion)(JNIEnv *env, jobject, jlong revision, jlong layerId,
                                               jbyteArray data, jstring uuid)
{
    return edit([&] {
        TimelineMotion motion;
        std::u16string id;
        return readName<36>(env, uuid, id) && readMotion(env, data, motion) &&
            g_core.setTimelineMotion(revision, layerId, std::move(motion), std::move(id));
    });
}

JNIEXPORT jbyteArray BRIDGE(readTimelineMotion)(JNIEnv *env, jobject, jint index, jlong id, jlong revision)
{
    const auto &layers = g_core.document().layers;
    if (index < 0 || index >= int(layers.size())) return nullptr;
    const auto &layer = layers[index];
    if (layer.id != id || !layer.motion || layer.motion->revision != revision) return nullptr;
    const auto &bytes = layer.motion->bytes;
    auto output = env->NewByteArray(jsize(bytes.size()));
    if (!output) return nullptr;
    env->SetByteArrayRegion(output, 0, jsize(bytes.size()), reinterpret_cast<const jbyte *>(bytes.data()));
    return env->ExceptionCheck() ? nullptr : output;
}

JNIEXPORT jboolean BRIDGE(previewTimelineMotion)(JNIEnv *env, jobject, jlong revision, jlong layerId,
                                                 jbyteArray data, jintArray pixels, jint width, jint height)
{
    if (!validDimensions(width, height, 1) || !validBuffer(env, pixels, width * height)) return JNI_FALSE;
    return edit([&] {
        TimelineMotion pose;
        const auto write = [&](int y, const Pixel *row) {
            env->SetIntArrayRegion(pixels, y * width, width, reinterpret_cast<const jint *>(row));
            return !env->ExceptionCheck();
        };
        return readMotion(env, data, pose) &&
            g_core.renderMotionPreview(revision, layerId, std::move(pose), width, height, write);
    });
}

JNIEXPORT jintArray BRIDGE(motionBounds)(JNIEnv *env, jobject, jlong layerId)
{
    jintArray result = nullptr;
    const auto ok = edit([&] {
        const auto rect = g_core.motionBounds(layerId);
        if (dirtyRectEmpty(rect)) return false;
        const jint bounds[] = {rect.x, rect.y, rect.w, rect.h};
        result = env->NewIntArray(4);
        if (!result) return false;
        env->SetIntArrayRegion(result, 0, 4, bounds);
        return !env->ExceptionCheck();
    });
    return ok ? result : nullptr;
}

JNIEXPORT jboolean BRIDGE(writeTimelineCamera)(JNIEnv *env, jobject, jlong revision, jintArray data)
{
    return edit([&] {
        TimelineCamera camera;
        return readCameraKeys(env, data, camera) && g_core.setTimelineCamera(revision, std::move(camera));
    });
}

JNIEXPORT jboolean BRIDGE(writeTimelineCycles)(JNIEnv *env, jobject, jlong revision, jintArray data)
{
    return edit([&] {
        TimelineCycles cycles;
        return readTimelineCycles(env, data, cycles) && g_core.setTimelineCycles(revision, std::move(cycles));
    });
}

JNIEXPORT jboolean BRIDGE(generateInbetween)(JNIEnv *, jobject, jlong revision, jlong layerId,
                                            jint timeA, jint timeB, jint targetTime, jfloat t, jint strokeColor)
{
    return edit([&] {
        return g_core.generateInbetween(revision, layerId, timeA, timeB, targetTime, t, Pixel(strokeColor));
    });
}

JNIEXPORT jint BRIDGE(animationPropagateColor)(JNIEnv *, jobject, jlong revision, jlong layerId,
                                              jint fromTime, jint toTime)
{
    int regions = -1;
    return edit([&] {
        regions = g_core.animationPropagateColor(revision, layerId, fromTime, toTime);
        return true;
    }) ? regions : -1;
}

JNIEXPORT jboolean BRIDGE(renderTimelineAt)(JNIEnv *env, jobject, jint time, jintArray pixels, jint width, jint height)
{
    return renderTimelinePixels(env, time, pixels, width, height, false);
}

JNIEXPORT jboolean BRIDGE(renderTimelineWithoutPaper)(JNIEnv *env, jobject, jint time,
                                                     jintArray pixels, jint width, jint height)
{
    return renderTimelinePixels(env, time, pixels, width, height, true);
}

JNIEXPORT jboolean BRIDGE(captureDocument)(JNIEnv *env, jobject, jintArray pixels, jint width, jint height)
{
    if (!validDimensions(width, height, 1) || !validBuffer(env, pixels, width * height)) return JNI_FALSE;
    return edit([&] {
        return g_core.captureDocument(width, height, [&](int y, const Pixel *row) {
            env->SetIntArrayRegion(pixels, y * width, width, reinterpret_cast<const jint *>(row));
            return !env->ExceptionCheck();
        });
    });
}

JNIEXPORT void BRIDGE(releaseTimeline)(JNIEnv *, jobject)
{
    g_core.releaseTimeline();
}

JNIEXPORT jboolean BRIDGE(renderTimelineRows)(JNIEnv *env, jobject, jintArray indices, jobjectArray updates,
                                              jintArray pixels, jint width, jint height, jint time)
{
    if (!updates || !validDimensions(width, height, 1) || !validBuffer(env, pixels, width * height)) return JNI_FALSE;
    int rows[MaxLayers];
    const int count = readLayerIndices(env, indices, rows);
    if (count < 0 || env->GetArrayLength(updates) != count) return JNI_FALSE;
    return edit([&] {
        const auto read = [&](int slot, int w, int h) -> std::shared_ptr<Raster> {
            auto array = static_cast<jintArray>(env->GetObjectArrayElement(updates, slot));
            if (!array) return {};
            auto plane = importArgb(env, array, w, h);
            env->DeleteLocalRef(array);
            return plane;
        };
        const auto write = [&](int y, const Pixel *row) {
            env->SetIntArrayRegion(pixels, y * width, width, reinterpret_cast<const jint *>(row));
            return !env->ExceptionCheck();
        };
        return g_core.renderTimelineFrame(rows, count, width, height, read, write, time);
    });
}

JNIEXPORT jboolean BRIDGE(renderAnimationFrame)(JNIEnv *env, jobject, jint index, jint background,
                                                jintArray pixels, jint width, jint height)
{
    if (!validDimensions(width, height, 1) || !validBuffer(env, pixels, width * height)) return JNI_FALSE;
    Pixel row[MaxSide];
    for (int y = 0; y < height; ++y) {
        if (!g_core.renderAnimationRow(index, background, width, height, y, row)) return JNI_FALSE;
        env->SetIntArrayRegion(pixels, y * width, width, reinterpret_cast<const jint *>(row));
        if (env->ExceptionCheck()) return JNI_FALSE;
    }
    return JNI_TRUE;
}

JNIEXPORT jboolean BRIDGE(renderFrame)(JNIEnv *env, jobject, jbyteArray pixels)
{
    const int count = canvasSize() * 4;
    if (!validBuffer(env, pixels, count)) return JNI_FALSE;
    return edit([&] {
        env->SetByteArrayRegion(pixels, 0, count, reinterpret_cast<const jbyte *>(g_core.renderFrame()));
        return !env->ExceptionCheck();
    });
}

JNIEXPORT jboolean BRIDGE(renderLayerThumbnail)(JNIEnv *env, jobject, jint index, jbyteArray pixels,
                                                jint width, jint height, jboolean mask)
{
    if (width < 1 || width > MaxThumbnailSide || height < 1 || height > MaxThumbnailSide ||
        !validBuffer(env, pixels, width * height * 4)) return JNI_FALSE;
    return edit([&] {
        const auto *frame = g_core.renderLayerThumbnail(index, width, height, mask);
        if (!frame) return false;
        env->SetByteArrayRegion(pixels, 0, width * height * 4, reinterpret_cast<const jbyte *>(frame));
        return !env->ExceptionCheck();
    });
}

JNIEXPORT jint BRIDGE(beginRenderTiles)(JNIEnv *env, jobject, jintArray out, jboolean forceFull)
{
    return beginTiles(env, out, forceFull, {});
}

JNIEXPORT jint BRIDGE(beginFrameTiles)(JNIEnv *env, jobject, jintArray out, jboolean forceFull, jint active,
                                      jint background, jint tint, jintArray ghosts)
{
    FrameView view{active, background, tint};
    if (!readGhosts(env, ghosts, view) || !view.valid(g_core.document())) return -1;
    return beginTiles(env, out, forceFull, view);
}

JNIEXPORT jint BRIDGE(beginOpacityTiles)(JNIEnv *env, jobject, jintArray out, jint index, jint opacity,
                                        jint active, jint background, jint tint, jintArray ghosts)
{
    FrameView view{active, background, tint};
    if (index < 0 || !readGhosts(env, ghosts, view)) return -1;
    if (!(view == FrameView{}) && !view.valid(g_core.document())) return -1;
    view.opacityIndex = index;
    view.opacity = opacity;
    return beginTiles(env, out, true, view);
}

JNIEXPORT jboolean BRIDGE(updateStrokeStyle)(JNIEnv *, jobject, jlong revision, jlong id, jlong packet,
                                            jboolean preview)
{
    return edit([&] { return g_core.updateStrokeStyle(revision, id, LayerStroke::unpack(packet), preview); });
}

JNIEXPORT jboolean BRIDGE(beginAdjustmentTiles)(JNIEnv *env, jobject, jint index, jint action, jint value,
                                               jboolean original, jintArray data)
{
    return edit([&] {
        Mapping mapping;
        return readMapping(env, data, mapping) &&
            g_core.beginAdjustmentTiles(index, NodeAction(action), value, original, mapping);
    });
}

JNIEXPORT jboolean BRIDGE(beginPixelFilterTiles)(JNIEnv *env, jobject, jintArray indices, jint value,
                                                jboolean original, jintArray data, jintArray frameView)
{
    return edit([&] {
        int rows[MaxLayers];
        const int count = readLayerIndices(env, indices, rows);
        PixelFilter plan;
        plan.config.argument = Pixel(value);
        plan.original = original != JNI_FALSE;
        return count > 0 && readPreviewFrame(env, frameView, plan.frame) &&
            readMapping(env, data, plan.config.mapping) && g_core.beginPixelFilterTiles(plan, rows, count);
    });
}

JNIEXPORT jboolean BRIDGE(renderTile)(JNIEnv *env, jobject, jbyteArray pixels, jint left, jint top,
                                      jint width, jint height)
{
    const auto &doc = g_core.document();
    if (left < 0 || top < 0 || width < 1 || height < 1 ||
        left > doc.width - width || top > doc.height - height ||
        !validBuffer(env, pixels, width * height * 4)) return JNI_FALSE;
    const jbyte *frame = nullptr;
    if (!edit([&] {
        frame = reinterpret_cast<const jbyte *>(g_core.tileFrame());
        return frame != nullptr;
    })) return JNI_FALSE;
    for (int y = 0; y < height; ++y) {
        const auto *src = frame + ((top + y) * doc.width + left) * 4;
        env->SetByteArrayRegion(pixels, y * width * 4, width * 4, src);
        if (env->ExceptionCheck()) return JNI_FALSE;
    }
    return JNI_TRUE;
}

JNIEXPORT jboolean BRIDGE(fillLayerForeground)(JNIEnv *, jobject, jint index, jint color, jfloat opacity)
{
    return edit([&] { return g_core.fillLayerForeground(index, Pixel(color), opacity); });
}

} // extern "C"
