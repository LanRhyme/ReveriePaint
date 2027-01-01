// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once

#include "DesktopPenTilt.h"
#include "DesktopSelection.h"
#include "DesktopStampColor.h"
#include "DesktopStampMotion.h"
#include "DesktopStampSketch.h"
#include "DesktopCurveBrush.h"
#include "DesktopStampHatching.h"
#include "DesktopStampTangent.h"
#include "DesktopVectorInk.h"
#include "PixelAlpha.h"
#include <algorithm>
#include <array>
#include <bitset>
#include <cstdint>
#include <deque>
#include <functional>
#include <memory>
#include <optional>
#include <string>
#include <utility>
#include <vector>

// The desktop session uses Krita devices when available, otherwise standalone tiles.
// No UI state, JNI objects or platform handles survive a call into the renderer.
namespace reverie::desktop {
using Pixel = uint32_t; // straight ARGB
constexpr int MaxSide = 8192;
constexpr int MaxPatternPixels = 16 * 1024 * 1024;
constexpr int MaxLayers = 128;
constexpr int MaxDepth = 16;
using PixelLimits = std::array<int, MaxLayers + 1>;
bool configurePixelLimits(const PixelLimits &limits);
int totalPixelLimit();
constexpr int MaxNameLength = 1024;
constexpr int MaxPanelLength = 64 * 1024; // PanelMetadata.MAX_LENGTH, in UTF-16 units.
constexpr int MaxTextLength = 512 * 1024; // UTF-16 code units, shared with the layer text codec.
constexpr int MaxBatch = 256;
constexpr int MaxStrokeCopies = 71;
constexpr int MaxShapeVertices = 24; // 12 star tips and their inner corners
bool hasKritaBrushes();
constexpr int MaxStampSide = 512;
constexpr int MaxMaskFrames = 64;
constexpr int MaxMaskBytes = 4 * 1024 * 1024;
constexpr int MaxGradientStops = 64;
constexpr int MaxThumbnailSide = 512;
// Sampled previews only. Full-resolution filter previews use the canvas tile buffers.
constexpr int MaxCanvasPreviewSide = 1024;

// Bit positions are the LayerBlend ordinals, including any unavailable entries.
enum class BlendMode {
    Normal, Darken, Multiply, Lighten, Screen, Overlay, HardLight, Difference, Exclusion,
    Erase, Burn, LinearBurn, Dodge, LinearDodge, Add, LuminositySai, Glow, SoftLight,
    VividLight, PinLight, LinearLight, Subtract, Divide, Hue, Saturation, Color, Value, Count
};
uint32_t supportedBlendModes();
inline bool supportsBlendMode(BlendMode mode)
{
    return mode >= BlendMode::Normal && mode < BlendMode::Count && (supportedBlendModes() & (1u << int(mode)));
}
enum Brush {
    Round, Soft, Pencil, Eraser, Line, Rectangle, Ellipse, Calligraphy, Spray, Pigment,
    LinearGradient, RadialGradient, Liquify, StampBrush, PresetBrush, Polygon, Smudge
};

bool validDimensions(int width, int height, int count);
struct Document;
struct BrushPreviewPressure;

// Committed layers and history share tiles. A mutable copy detaches touched tiles only.
class Raster {
public:
    Raster(int w, int h, Pixel background = 0);
#ifdef REVERIE_KRITA
    Raster(const Raster &other);
    Raster &operator=(const Raster &) = delete;
    struct Device;
    const Device &device() const;
    void touched(DirtyRect rect);
#endif
    Pixel pixel(int x, int y) const;
    void setPixel(int x, int y, Pixel color);
    void fillSpan(int left, int right, int y, Pixel color);
    void readRow(int y, Pixel *out) const;
    void putRow(int y, const Pixel *in);
    DirtyRect alphaBounds(bool wholeIfPresent = false) const;
    DirtyRect maskCoverageBounds() const;

    static constexpr int Side = 64;
    int tileStride(int x) const;
    // Pointer into a single tile row, only until the next access to this device.
    // Callers sampling elsewhere must copy their span before moving the cursor.
    const Pixel *span(int x, int y) const;
    bool fits(int w, int h) const { return m_width == w && m_height == h; }
    int width() const { return m_width; }
    int height() const { return m_height; }
    size_t changeCost(const Raster &other) const;
    static size_t snapshotCost(const Document &doc);
private:
#ifdef REVERIE_KRITA
    std::shared_ptr<Device> m_device;
#else
    using Tile = std::vector<Pixel>;
    std::vector<std::shared_ptr<Tile>> m_tiles;
#endif
    int index(int x, int y) const { return y / Side * m_cols + x / Side; }
    int offset(int x, int y) const { return y % Side * tileStride(x) + x % Side; }
    Pixel *detach(int x, int y);
    int m_width;
    int m_height;
    int m_cols;
};

// Stable transfer values, shared with the desktop bridge.
enum class TimelineAction { Enable, Blank, Duplicate, Remove, Move, Tag, Hold, Onion, Copy };
enum class TimelineBatch {
    Clear, Copy, Cut, Paste, Shift, Delete, Duplicate, AdjustExposure, SetDuration, RippleDelete, RippleDuration
};

// Keep both single and batch edits within the limits of RevpTimeline.kt.
constexpr int MaxTimelineKeys = 4096;
constexpr int MaxTimelineExposures = 10000;
constexpr int MaxTimelineTime = 1000000;
constexpr int MaxTimelineCycles = 64;
constexpr int MaxCameraKeys = 256;
// Match document-core AnimationMotionModel. Retain the original little-endian records across history.
constexpr int MaxMotionKeys = 4096;
constexpr int MaxTotalMotionKeys = 65536;
constexpr int MaxMotionBytes = 1 + 48 * MaxMotionKeys;
struct MotionPose {
    double tx, ty, scale, angle, px, py;
};
struct TimelineMotion {
    std::vector<uint8_t> bytes;
    int64_t revision = 0;
    int stride() const { return bytes[0] == 1 ? 32 : 48; }
    int count() const { return int(bytes.size()) / stride(); }
    int frame(int index) const;
    bool valid() const;
    MotionPose sample(int time) const;
};
struct MotionSurface;
struct PanelChange;
constexpr int MaxCyclePlays = 99;

struct RasterKey {
    int time;
    int tag;
    std::shared_ptr<const Raster> image;
};

struct RasterTrack {
    std::vector<RasterKey> keys;
    int lastHold = 1;
    bool onion = false;
    const RasterKey *frameAt(int time) const;
    std::vector<RasterKey>::iterator slot(int time);
};

struct TimelineCycle {
    int startFrame, endFrame, plays;
    bool operator==(const TimelineCycle &other) const {
        return startFrame == other.startFrame && endFrame == other.endFrame && plays == other.plays;
    }
};
using TimelineCycles = std::vector<TimelineCycle>;

// Camera samples affect playback and export only. Editing continues in untransformed document space.
struct TimelineCameraKey {
    int time;
    float tx, ty, scale, rotation;
    bool operator==(const TimelineCameraKey &other) const {
        return time == other.time && tx == other.tx && ty == other.ty &&
            scale == other.scale && rotation == other.rotation;
    }
};
using TimelineCamera = std::vector<TimelineCameraKey>;

// The script shares storage across frame retiming, painting and history. The Kotlin
// codec owns SRT syntax. Native code owns the layer binding and exposure mapping.
constexpr int MaxStoryboardCues = 1000;
constexpr int MaxStoryboardText = 1024 * 1024;
enum class StoryboardAction { Clear, Import, Caption, Split, Remove };
using StoryboardText = std::shared_ptr<const std::u16string>;
struct TimelineStoryboard {
    StoryboardText script;
    int64_t scriptRevision = 0;
    int count = 0;
    int fps = 0;
    bool single = false;
    std::vector<int> times;
    // Older millisecond SRT projects use a fixed frame grid, independent of the drawing keys.
    std::vector<int> legacyRanges;
    bool valid() const;
    bool exact(const RasterTrack &track) const;
};

// Keep the original compressed bytes in history. Only edits to the clip list
// or source assets replace this object, never strokes or a playhead change.
using AudioAsset = std::shared_ptr<const std::vector<uint8_t>>;
struct TimelineAudio {
    int64_t revision = 0;
    std::shared_ptr<const std::u16string> manifest;
    std::vector<AudioAsset> sources;
};

struct AnimationSettings {
    int fps = 12;
    int first = 0;
    int last = 0;
    int current = 0;
    bool custom = false;
    // Document-wide inclusive ranges. Share the immutable list across strokes and history.
    std::shared_ptr<const TimelineCycles> cycles = {};
    std::shared_ptr<const TimelineCamera> camera = {};
    // Markers follow the live node through moves, history and insertions, never its row number.
    int64_t backgroundId = 0, foregroundId = 0;
    std::shared_ptr<const TimelineStoryboard> storyboard = {};
    int64_t storyboardId = 0;
    std::shared_ptr<const TimelineAudio> audio = {};
    bool marked(int64_t id) const { return id && (id == backgroundId || id == foregroundId); }
    const TimelineCamera &cameraKeys() const {
        static const TimelineCamera empty;
        return camera ? *camera : empty;
    }
    const TimelineCycles &cycleList() const {
        static const TimelineCycles empty;
        return cycles ? *cycles : empty;
    }
};

// Wire values are shared with LayerNode.kt. Children precede their parent in bottom-first order.
enum class LayerKind { Paint, Group, Fill, Clone, Adjustment, Pattern, PaintedFill, Vector };
constexpr int MaxPatternSide = 2048;
using PatternTile = std::shared_ptr<const std::vector<Pixel>>;
enum class LayerAlpha { Normal, Clip, Inherit };
enum class NodeAction {
    Group, Ungroup, MoveInto, MoveOut, AddFill, SetFill, Clone, Rasterize, MoveAbove, MoveBelow,
    DeleteBranches, AddPaintAbove, AddFillAbove, SetAlpha,
    AddAdjustment, AddAdjustmentAbove, SetAdjustment, FlattenGroup, StampVisible, StampVisibleAbove,
    AddMask, SelectMask, EnableMask, InvertMask, ClearMask, ApplyMask, RemoveMask, SetBackground,
    LockMask, RenameMask, SetMaskOpacity, SetPassThrough, AddStroke, AddStrokeAbove, AddVector, AddVectorAbove
};

// Document history owns the immutable mapping, just like an adjustment's scalar parameters.
// The first 256 entries are a render-ready table. The bounded tail preserves the editor handles.
using Mapping = std::shared_ptr<const std::vector<Pixel>>;
constexpr int MappingLevels = 256;
constexpr int MaxControls = 4 + 8 * 256;
Pixel mapTone(Pixel source, const Pixel *table, bool luminance);
Pixel mixFilterOpacity(Pixel source, Pixel effect, unsigned opacity);

// Kotlin owns the text schema and layout. History shares each immutable payload with its rendered plane.
using TextJson = std::shared_ptr<const std::u16string>;
using PanelJson = std::shared_ptr<const std::u16string>;
using PageInk = std::vector<std::shared_ptr<const VectorInk>>;

// Android's non-destructive paint outline. Never store this style in the raster or in typography JSON.
struct LayerStroke {
    static constexpr int BandHeight = 192;
    int size = 6;
    Pixel color = 0xff000000u;
    int position = 0;
    int opacity = 100;

    uint64_t packet() const {
        return color | (uint64_t(size) << 32) | (uint64_t(position) << 40) | (uint64_t(opacity) << 48);
    }
    static LayerStroke unpack(uint64_t value) {
        return {int((value >> 32) & 255), Pixel(value), int((value >> 40) & 255), int(value >> 48)};
    }
    bool valid() const {
        return size >= 1 && size <= 100 && position >= 0 && position <= 2 && opacity >= 0 && opacity <= 100;
    }
    int margin() const { return opacity == 0 ? 0 : size + 3; }
    void apply(Pixel *argb, int w, int h, double scale = 1.0) const;
};

struct Layer {
    int64_t id = 0;
    std::u16string name;
    bool visible = true;
    bool locked = false;
    int opacity = 255;
    std::shared_ptr<const Raster> image;
    BlendMode blendMode = BlendMode::Normal;
    bool alphaLocked = false;
    LayerKind kind = LayerKind::Paint;
    int depth = 0;
    Pixel argument = 0; // Fill color or packed adjustment parameters.
    int64_t sourceId = 0; // Stable paint layer ID, never an array position in a live document.
    LayerAlpha alpha = LayerAlpha::Normal;
    // Derived at commit. Clipped siblings reference their base, which records the end of the chain.
    int clipBase = -1;
    int clipEnd = -1;
    int projectionParent = -1; // Destination group after resolving pass-through ancestry, or the canvas.
    // Shared by the preview, committed layer and history snapshots for unchanged gamma controls.
    std::shared_ptr<const std::array<uint8_t, 256>> adjustmentLut = {};
    // Two independently shared devices. Editing the mask must never overwrite the paint plane.
    std::shared_ptr<const Raster> mask = {};
    // The mask can be replaced on the same host. Its identity survives pixel edits, not recreation.
    int64_t maskId = 0;
    std::u16string maskUuid = {};
    bool maskEnabled = true;
    bool maskSelected = false;
    bool maskLocked = false;
    // The mask node owns this property. Its selection device still stores the original coverage.
    int maskOpacity = 255;
    // New and imported masks start white outside the canvas. History and copies retain inversions.
    bool maskDefaultBlack = false;
    std::u16string maskName = {}; // Empty keeps the localized default label.
    Mapping mapping = {};
    bool reference = false;
    bool background = false;
    std::u16string uuid = {};
    int colorLabel = 0;
    TextJson textJson = {};
    std::shared_ptr<const VectorInk> ink = {};
    // Android reverie_panel belongs to this group, independent of its row, children and optional mask.
    PanelJson panelJson = {};
    // Retain the complete source even if the canvas is smaller than one repeat.
    PatternTile pattern = {};
    bool passThrough = false; // Only groups. Keep the isolated mode and opacity for switching back.
    std::optional<LayerStroke> stroke = {};
    // An animated paint plane aliases its currently exposed key. Masks stay static.
    std::shared_ptr<const RasterTrack> track = {};
    int exposure = -1; // Key index, or -1 before the first key and on static layers.
    std::shared_ptr<const TimelineMotion> motion = {};
    // Only a detached projection may own a surface. Never replace the editable image or mask.
    std::shared_ptr<const MotionSurface> projectedMotion = {};
    bool canMove() const { return !background && (kind == LayerKind::Paint || kind == LayerKind::Group); }
    bool animatable() const { return kind == LayerKind::Paint && !background && !textJson; }
    bool hasExposure() const { return !track || exposure >= 0; }
    void mapImages(const std::function<std::shared_ptr<const Raster>(const Raster &)> &transform);
    bool isFill() const {
        return kind == LayerKind::Fill || kind == LayerKind::Pattern || kind == LayerKind::PaintedFill;
    }
    // Vector projections are stored planes, but ordinary pixel edits would invalidate their strokes.
    bool paintPlane() const { return kind == LayerKind::Paint || kind == LayerKind::PaintedFill; }
    bool storesPixels() const { return paintPlane() || kind == LayerKind::Vector; }
    bool supportsPixelEdits() const { return paintPlane() || kind == LayerKind::Fill; }
    bool supportsMask() const { return isFill() || kind == LayerKind::Paint || ink || kind == LayerKind::Group; }
    bool hasVisibleMask() const { return mask && maskEnabled; }
    // Masking a pass-through result in place would also erase the parent backdrop.
    bool passesThrough() const { return passThrough && clipEnd < 0 && !hasVisibleMask(); }
    size_t applyPixelEdit(std::shared_ptr<Raster> output);
    int patternWidth() const { return int(argument >> 16); }
    int patternHeight() const { return int(argument & 0xffff); }

    const auto &target() const { return maskSelected ? mask : image; }
    auto &target() { return maskSelected ? mask : image; }
    static unsigned coverage(Pixel p) {
        return PixelAlpha::maskValueFromQColor((p >> 16) & 255, (p >> 8) & 255, p & 255, p >> 24);
    }
    static Pixel maskGray(Pixel p) { return 0xff000000u | (coverage(p) * 0x010101u); }
    static Pixel masked(Pixel paint, Pixel p) {
        const unsigned alpha = ((paint >> 24) * coverage(p) + 127) / 255;
        return alpha ? (paint & 0xffffffu) | (alpha << 24) : 0;
    }
};

struct EncloseFill {
    Pixel ink;
    int tolerance, sampleLayers, expand, feather, closeGap;
    int method; // KisEncloseAndFillPainter method value, not the preference ID.
    Pixel regionColor;
    bool includeContour, erase;
};

struct FillPreview {
    ColorSelection seed;
    Pixel color;
    float opacity;
    BlendMode blendMode;
    int tileWidth, tileHeight;
    std::vector<Pixel> tile;
    // One threshold byte per source pixel freezes the pre-edit projection for the whole drag.
    std::vector<uint8_t> thresholds;
    std::array<bool, 101> present{};
    DirtyRect dirty;
};

struct Document {
    int width = 0;
    int height = 0;
    std::vector<Layer> layers;
    int active = -1;
    int64_t revision = 0;
    Pixel backgroundColor = 0; // Opaque solid paper only, derived from the committed paint device.
    SelectionRegion selection; // Empty means the entire canvas is editable.
    // Shared immutable snapshots keep strokes and previews independent of the number of saved masks.
    std::shared_ptr<const StoredSelections> selections;
    int64_t storedSelectionRevision = 0;
    std::optional<AnimationSettings> animation = {};
    int playhead() const { return animation ? animation->current : -1; }
    bool timelineStatic(int64_t id) const { return animation && animation->marked(id); }
    const RasterKey *exposureAt(const Layer &layer, int time) const;
    int storedPlaneCount() const;
    bool fitsCanvas(int w, int h, int addedPlanes = 0) const;
    bool storyboardTrack(int64_t id) const { return id && animation && animation->storyboardId == id; }
    bool storyboardShots(int64_t id) const { return storyboardTrack(id) && animation->storyboard->single; }
    bool retimeStoryboard(const Layer &before, const RasterTrack &after);
    bool auxiliaryShot(const Layer &layer) const;
    bool isolateShot(int index);
    void initializeCel(Layer &layer, bool imported) const;
    bool updateTimelineRange();
    bool hasMotion() const;
    bool mapPanels(const std::vector<PanelJson> &panels);
    bool mapPage(const std::vector<PanelJson> &panels, const PageInk &inks);
    bool mapMotion(int64_t revision, double sx, double sy, double dx, double dy, bool swapAxes = false);
    size_t timelineChangeCost(const Document &next) const;
    void bindExposures();
    const StoredSelection *findSelection(const std::u16string &id) const;
    bool validSelections() const;
    bool canEditSelectionHost(int64_t hostId) const;
    void removeOrphanedSelections();
    bool duplicateSelections(int first, int last);
    size_t selectionChangeCost(const Document &next) const;
    bool mapSelections(const std::function<uint8_t(const SelectionRegion &, int, int)> &selected);
    bool hasGroups = false;
    bool hasClips = false;
    bool hasAdjustments = false;
    bool hasText = false;
    bool hasVectors = false;
    int maskCount = 0;
    int planeCount() const { return int(layers.size()) + maskCount; }
    int filterMargin = 0;
    int strokeMargin = 0;
    bool structured = false;

    int indexOf(int64_t id) const;
    int firstInBranch(int index) const;
    int parentOf(int index) const;
    bool unlocked(int index, bool requireVisible = false) const;
    bool resolveNodes(bool editing = false);
    void inheritClipping(int index, Layer &node) const;
};

// A cache key for a display projection, never part of Document or History.
struct FrameView {
    static constexpr int MaxGhosts = 20;
    // Negative modes below -1 are display-only. Timeline ghosts address each track independently.
    static constexpr int Solo = -2, Raw = -3, Mask = -4;
    static constexpr int Timeline = -5, TimelineExposures = -6;
    int active = -1;
    int background = -1;
    int tint = 0;
    int count = 0;
    // Layer index (flipbook) or signed key/time offset (timeline), tint RGB with opacity in alpha.
    std::array<std::pair<int, Pixel>, MaxGhosts> ghosts{};

    int opacityIndex = -1; // Display-only override, including for isolated frames and ghosts.
    int opacity = 255;

    // Frame mode uses a pinned background, faint-to-strong onion skins, then the active drawing.
    template<class Draw>
    void visit(Draw draw) const
    {
        if (background >= 0) draw(background, nullptr);
        for (int i = 0; i < count; ++i) draw(ghosts[i].first, &ghosts[i].second);
        draw(active, nullptr);
    }

    bool soloStack() const { return background == Solo || background == Raw; }
    bool timeline() const { return background == Timeline || background == TimelineExposures; }
    bool valid(const Document &doc) const;
    // Sampled transform and filter previews operate on actual frames, never neighboring keys.
    bool validPreview(const Document &doc) const { return !timeline() && valid(doc); }
    Document soloDocument(const Document &doc) const;
    bool operator==(const FrameView &other) const;
};

struct ToneTable {
    static constexpr int Levels = MappingLevels;
    Pixel entries[Levels];
    bool luminance;
    int opacity;
    bool valid() const { return opacity >= 0 && opacity <= 255; }
};

// Wire values shared with ReverieCoreBridge. Preserve all jint bits until validation.
enum class SelectionTransform : int { None = 0, Cut = 1, Copy = 2, Clipboard = 3 };

constexpr int MaxPuppetFloats = 1 + 256 * 7; // Density and packed [rest XY, current XY, angle, lock, depth].

struct LayerTransform {
    float tx, ty, scaleX, scaleY, rotation;
    bool nearest;
    SelectionTransform selectionMode = SelectionTransform::None;
    std::optional<std::array<float, 8>> quad = {}; // TL, TR, BR, BL in document coordinates
    std::optional<std::array<float, 32>> mesh = {}; // 4x4 row-major document coordinates
    std::vector<float> puppet = {};
    bool valid() const;
};

// Borrowed only for one synchronous projection. Clones sample their transformed paint source.
using TransformSources = std::array<const Raster *, MaxLayers>;

// Reuse buffers while painting. Isolated groups and clip rows are allocated only when encountered.
struct LayerArea {
    DirtyRect rect;
    double scale = 1;
    std::optional<Document> solo; // One set of descriptors per sampled preview, shared across rows.
    std::vector<Pixel> pixels, scratch;
    std::array<std::vector<Pixel>, MaxDepth> groups;
    std::array<std::vector<Pixel>, MaxDepth + 1> clips;
};

// Per-request parameters and optional neighborhood samples, never part of document history.
struct PixelFilter {
    Layer config;
    std::vector<Pixel> samples;
    std::optional<FrameView> frame;
    bool original = false;
    // Projection reads both a paint layer and its live clones from the same filtered source.
    std::array<int, MaxLayers> sources{};
};

struct LayerCompState {
    bool visible;
    int opacity;
    BlendMode blend;
    bool maskEnabled;
    int maskOpacity; // -1 leaves absent and unbound masks unchanged.
};

class DesktopRaster {
    struct Transform;
    struct Puppet;
public:
    struct TransformPreview {
        TransformSources sources{};
        std::optional<FrameView> frame;
        std::shared_ptr<Transform> plan;
        std::vector<float> puppetResult;
    };

    bool create(int width, int height, Pixel background, std::u16string layerName, std::u16string backgroundName);
    bool replace(Document next, const std::vector<int> &selectionHosts = {}, bool timeline = false);
    void close();
    const Document &document() const { return m_current; }
    bool painting() const { return m_brush >= 0 || m_fill != nullptr; }
    bool setBrushFlow(float flow)
    {
        if (painting() || m_current.layers.empty() || !(flow >= 0 && flow <= 1)) return false;
        m_brushFlow = flow;
        return true;
    }
    bool setPigmentMixing(bool enabled)
    {
        if (painting() || m_current.layers.empty()) return false;
        m_pigmentMixing = enabled;
        return true;
    }
    bool addLayer(std::u16string name);
    bool applyPanels(int64_t revision, const PanelChange &change);
    bool setTextLayer(int64_t revision, int64_t layerId, std::u16string name,
                      std::shared_ptr<Raster> image, TextJson json);
    using ReadPixels = std::function<bool(int offset, int count, Pixel *out)>;
    bool importLayer(std::u16string name, int width, int height, int x, int y, const ReadPixels &read);
    bool beginClipboardTransform(int64_t revision, int64_t layerId, int width, int height, int x, int y,
                                 const ReadPixels &read);
    void cancelClipboardTransform() { if (!m_clipboard.source.layers.empty()) m_clipboard = {}; }
    bool pasteClipboardLayer(int64_t revision, std::u16string name, int width, int height, int x, int y,
                             const ReadPixels &read);
    bool removeLayer(int index);
    bool moveLayer(int from, int to);
    bool editBranches(int anchor, const int *indices, int count, NodeAction action,
                      bool aboveGroup, std::u16string name);
    bool prepareAdjustment(Document &next, int index, NodeAction action, int value,
                           const Mapping &mapping, bool original = false) const;
    bool prepareTextPreview(Document &next, int64_t revision, int64_t layerId, std::shared_ptr<Raster> image) const;
    bool renderDetachedRow(LayerArea &area, const Document &preview, int width, int height, int y, uint8_t *out) const;
    bool setFillLayerPattern(int index, int width, int height, PatternTile tile);
    bool changeNode(int index, NodeAction action, int value, std::u16string name, const Mapping &mapping = {});
    bool updateStrokeStyle(int64_t revision, int64_t layerId, LayerStroke stroke, bool preview);
    int findLayersAtPoint(int x, int y, int radius, std::array<int, MaxLayers> &indices);
    bool selectLayer(int index);
    bool bindLayerUuids(int64_t revision, std::vector<std::u16string> ids);
    bool layerComp(int64_t revision, const std::vector<LayerCompState> &states, Document *preview = nullptr);
    using WriteRow = std::function<bool(int y, const Pixel *row)>;
    using ReadTimelinePlane = std::function<std::shared_ptr<Raster>(int slot, int width, int height)>;
    bool renderTimelineFrame(const int *indices, int count, int width, int height,
                             const ReadTimelinePlane &read, const WriteRow &write, int time = 0);
    const Document *stagedTimeline() const { return m_timeline ? &m_timeline->m_current : nullptr; }
    bool stageTimelineKey(int index, int time, int tag, int lastHold, bool onion,
                          std::shared_ptr<const Raster> image);
    bool installTimeline(int fps, int first, int last, int current, bool custom, TimelineCycles cycles,
                         TimelineCamera camera, int background, int foreground,
                         std::shared_ptr<TimelineStoryboard> storyboard, int storyboardRow,
                         std::shared_ptr<TimelineAudio> audio);
    bool setTimelineAudio(int64_t revision, std::shared_ptr<TimelineAudio> audio);
    void releaseTimeline() { m_timeline.reset(); }
    bool seekTimeline(int time);
    // A tool preference, independent of the document and its undo history.
    bool setAutoKeyframes(bool enabled);
    bool renderTimelineAt(int time, int width, int height, const WriteRow &write, bool hideBackground = false);
    int renderTimelineKeyPreview(int64_t revision, int64_t layerId, int time,
                                 int width, int height, const WriteRow &write) const;
    bool captureDocument(int width, int height, const WriteRow &write);
    bool editTimeline(int64_t revision, int64_t layerId, TimelineAction action, int time, int value);
    bool editTimelineKeys(int64_t revision, int64_t layerId, TimelineBatch action,
                          const std::vector<int> &times, int value);
    bool hasTimelineClipboard() const;
    bool setTimelineSettings(int64_t revision, int fps, int first, int last, bool custom);
    bool setTimelineCycles(int64_t revision, TimelineCycles cycles);
    bool setTimelineCamera(int64_t revision, TimelineCamera camera);
    bool stageTimelineMotion(int index, TimelineMotion motion, std::u16string uuid);
    bool setTimelineMotion(int64_t revision, int64_t layerId, TimelineMotion motion, std::u16string uuid);
    bool renderMotionPreview(int64_t revision, int64_t layerId, TimelineMotion pose,
                             int width, int height, const WriteRow &write);
    DirtyRect motionBounds(int64_t layerId);
    bool setTimelineStatic(int64_t revision, int64_t layerId, bool foreground, bool enabled);
    bool deleteExposure(int64_t revision, int64_t layerId);
    bool editStoryboard(int64_t revision, StoryboardAction action, int index, StoryboardText script,
                        int count, std::u16string name);
    int beginTimelineMedia(int64_t revision, int64_t layerId, int start, int fps);
    bool stageTimelineMedia(std::shared_ptr<const Raster> image);
    bool commitTimelineMedia(int count);
    void discardTimelineMedia() { m_media.reset(); }
    bool generateInbetween(int64_t revision, int64_t layerId, int timeA, int timeB,
                           int targetTime, float t, Pixel strokeColor);
    int animationPropagateColor(int64_t revision, int64_t layerId, int fromTime, int toTime);
    bool renderLayerComp(int64_t revision, const std::vector<LayerCompState> &states, const WriteRow &write);
    bool setReferenceLayer(int64_t id, bool enabled, std::u16string uuid);
    bool setLayerColorLabel(int index, int label);
    bool selectFromLayer(int index, int mode);
    bool setLayerVisible(int index, bool visible);
    bool setLayerLocked(int index, bool locked);
    bool setLayerAlphaLocked(int index, bool locked);
    bool setLayerBlendMode(int index, BlendMode mode);
    bool setLayerOpacity(int index, int opacity);
    bool renameLayer(int index, std::u16string name);
    bool clearLayer();
    bool clearLayerAt(int index);
    static constexpr int MaxFrameLayers = 64; // FramesToLayersOps.MAX_OUTPUT_LAYERS
    struct FrameLayer { int time; std::u16string name; };
    bool framesToLayers(int64_t revision, int64_t layerId, std::u16string groupName, std::vector<FrameLayer> frames);
    bool duplicateLayer(int index, std::u16string name, const std::vector<TextJson> &texts = {});
    bool mergeDown(int index);
    bool flipLayer(bool horizontal);
    bool flipLayerAt(int index, bool horizontal);
    bool flipCanvas(bool horizontal, const std::vector<PanelJson> &panels, const PageInk &inks);
    bool filterLayer(int filter);
    bool renderPixelFilterRow(LayerArea &area, PixelFilter &plan, int index, int width, int height,
                              int y, uint8_t *out) const;
    bool applyPixelFilter(int index, Pixel value, const Mapping &mapping);
    bool renderPixelFiltersRow(LayerArea &area, PixelFilter &plan, const int *indices, int count,
                               int width, int height, int y, uint8_t *out) const;
    bool applyPixelFilters(const int *indices, int count, Pixel value, const Mapping &mapping);
    bool renderTonePreviewRow(LayerArea &area, int width, int height, int y, const ToneTable &tone, uint8_t *out) const;
    bool applyTone(const ToneTable &tone);
    bool renderTransformPreviewRow(LayerArea &area, int w, int h, int y, const LayerTransform &transform, uint8_t *out) const;
    bool applyTransform(const LayerTransform &transform);
    DirtyRect transformBounds(const int *indices, int count, SelectionTransform mode) const;
    bool renderLayersTransformRow(LayerArea &area, TransformPreview &preview, const int *indices, int count,
                                  DirtyRect bounds, const LayerTransform &t, int w, int h, int y, uint8_t *out) const;
    bool applyLayersTransform(const int *indices, int count, DirtyRect bounds, const LayerTransform &t,
                              bool stashSelection = false);
    bool rotateCanvas(bool clockwise, const std::vector<PanelJson> &panels, const PageInk &inks);
    bool resizeImage(int width, int height, bool nearest, const std::vector<PanelJson> &panels);
    using RestoreInkMargin = std::function<bool(int slot, Raster &plane, DirtyRect overlap)>;
    bool resizeCanvas(int width, int height, int offsetX, int offsetY,
                      const std::vector<TextJson> &texts, const std::vector<PanelJson> &panels,
                      const PageInk &inks, const RestoreInkMargin &restoreInk);
    DirtyRect editBounds() const;
    bool hasCopyablePixels() const;
    bool setSelection(int x, int y, int width, int height, int mode = 0);
    bool selectEllipse(int x, int y, int width, int height, int mode = 0);
    bool selectLasso(std::vector<int32_t> points, int mode = 0);
    bool invertSelection();
    bool adjustSelection(int expand, int smooth, int feather);
    bool applySelectionModifiers(int expand, int smooth, int feather);
    bool colorSelection(ColorSelection options, bool preview);
    bool updateSelectionPreview(int tolerance);
    bool commitSelectionPreview();
    bool cancelSelectionPreview();
    const SelectionRegion &displayedSelection() const;
    bool renderSelectionMask(uint8_t *pixels, int width, int height, int capacity) const;
    // Runtime identity of the committed live mask, independent of the saved document revision.
    int64_t selectionRevision() const { return m_selectionRevision; }
    bool hasTransformSelection() const { return !dirtyRectEmpty(m_transformSelection); }
    bool resolveTransformSelection(bool restore);
    bool saveSelection(std::u16string id, std::u16string name, int64_t hostId = 0);
    bool renameSelection(const std::u16string &id, std::u16string name);
    bool updateSelection(const std::u16string &id);
    bool deleteSelection(const std::u16string &id);
    bool loadSelection(const std::u16string &id, int mode);
    bool copySelectionToNewLayer(bool cut, std::u16string name);
    bool deselect();
    bool moveSelection(int dx, int dy, bool copy = false);
    bool pasteSelection(int x, int y, const Raster &source);
    bool stampShape(int x, int y, int width, int height, const ReadPixels &read);
    int undoCount() const { return painting() ? 0 : int(m_undo.size()); }
    int redoCount() const { return painting() ? 0 : int(m_redo.size()); }
    bool canUndo() const { return undoCount() > 0; }
    bool canRedo() const { return redoCount() > 0; }
    void setUndoLimit(int limit);
    bool clearUndoHistory(int expectedUndo, int expectedRedo);
    bool undo();
    bool redo();

    // Primary and secondary GIH pipes have independent frame selection and sampling tables.
    struct TipPipe {
        enum Mode { Static, Random, Incremental, Pressure };
        int width = 0, height = 0, mode = Static;
        std::vector<uint8_t> pixels;
        struct Frame {
            bool solid;
            uint8_t maximum;
            std::vector<int32_t> integral;
        };
        std::vector<Frame> frames;
        uint8_t maximum = 0;
        bool empty() const { return pixels.empty(); }
        bool prepare();
    };
    // Immutable brush assets are shared by the trial pad and document. A zero key opts out.
    struct BrushSurface {
        int patternWidth, patternHeight;
        float scale, ratio, spacing, angle;
        int blend;
        std::vector<uint8_t> pattern;
        bool flipX = false, flipY = false;
        float scatter = 0;
        bool scatterBothAxes = true;
        float textureMinimum = -1;
        int textureMode = 0;
        bool textureSoft = false;
        float textureStrength = 1;
        std::vector<uint8_t> patternAlpha;
        Pixel textureBackground = 0xffffffff;
        TipPipe mask, primary;
        bool colorTexture() const { return textureMode == 2 || textureMode == 3; }
        bool pressureTexture() const { return textureMinimum >= 0 && !pattern.empty(); }
    };
    int64_t configureSurface(BrushSurface surface);

    // Bind the immutable pattern before the primary stroke emits its first dab.
    // Symmetry and stamp geometry are ready only after begin(), so start the mask last.
    template<class Begin>
    bool withSurface(float size, int64_t key, const DesktopRaster &owner, Begin begin)
    {
        if (!key) return begin();
        if (painting() || key != owner.m_surfaceKey || !owner.m_loadedSurface) return false;
        const auto &surface = *owner.m_loadedSurface;
        if (surface.colorTexture() && surface.pressureTexture()) {
            try {
                m_textureDepth.resize(m_coverage.size());
            } catch (...) {
                return false;
            }
        }
        m_surface = owner.m_loadedSurface;
        if (!begin()) {
            m_surface.reset();
            return false;
        }
        if (startSurfaceMask(size)) return true;
        m_surface.reset();
        cancelStroke();
        return false;
    }
    bool beginStroke(float x, float y, float pressure, Pixel color, float size, int brush, Pixel endColor = 0);
    bool beginSymmetricStroke(float x, float y, float pressure, Pixel color, float size, int brush,
                              const float *copies, int count);
    bool beginShapeStroke(float x, float y, Pixel color, float size, int brush,
                          bool fill, bool center, bool square, float cornerRadius,
                          const float *vertices, int vertexCount, const float *copies, int count);
    using PresetSettings = std::array<float, 5>; // size, opacity, flow, angle, spacing (0 if unavailable)
#ifdef REVERIE_KRITA
    bool loadPreset(const std::u16string &filename, PresetSettings &out);
    bool renderPresetPreview(const std::u16string &filename, const PresetSettings *edited,
                             const std::u16string &dynamics, const BrushPreviewPressure &pressure,
                             std::vector<uint8_t> &frame);
    std::u16string presetDynamics() const;
    bool setPresetDynamics(const std::u16string &config);
    bool beginPresetStroke(float x, float y, float pressure, Pixel color, float size, float flow,
                           float angle, float spacing, bool erase, const float *copies, int count, PenTilt tilt = {});
#endif
    bool beginKritaStroke(float x, float y, float pressure, Pixel color, float size,
                          int kind, float ratio, float hardness, float spacing, float angle,
                          bool erase, const float *copies, int count);
    // One immutable set per curved stroke. Linear presets continue to use the scalar minima alone.
    // The order and resolution form part of stampVariationPacket's private wire format.
    struct StampCurves {
        // Wire bits mirror StampChannel, the smudge header, tilt curves and optional motion tables.
        enum Channel {
            Size, Opacity, Flow, Ratio, Scatter, SmudgeRate, ColorRate, SmudgeRadius, SmudgeSettings,
            TiltSize, TiltOpacity, TiltFlow, TiltRatio, TiltRotation, MotionSettings, TangentSettings,
            SketchSettings, LineWidth, Density, OffsetScale,
            HatchingSettings, HatchAngle, Separation, Thickness, Crosshatching,
            CurveBrushSettings, CurvesOpacity, Count,
        };
        enum Axis { Elevation, Horizontal, Vertical, Direction, Barrel };
        static constexpr int Steps = 1024;
        std::array<std::vector<float>, Count> tables;
        std::array<Axis, MotionSettings - TiltSize> axes{};
        std::vector<StampMotionCurve> motion;
        bool randomStroke = false, motionRotation = false, motionFlow = false;
        float rotationStrength = 1;
        bool hasTilt = false;

        bool usesBarrel() const { return axes[TiltRotation - TiltSize] == Barrel; }

        static float sampleTable(const std::vector<float> &values, float input)
        {
            const float pos = std::clamp(input, 0.f, 1.f) * Steps;
            const int low = std::min(int(pos), Steps - 1);
            return values[low] + (values[low + 1] - values[low]) * (pos - low);
        }
        float sample(Channel channel, float input) const { return sampleTable(tables[channel], input); }
    };
    struct StampSmudge {
        bool enabled = false, dulling = false;
        float length = 1, colorRate = 0, radius = 0;
        bool smearAlpha = true, overlay = false, modern = false;
        bool valid() const
        {
            return length >= 0 && length <= 1 && colorRate >= 0 && colorRate <= 1 && radius >= 0 && radius <= 3;
        }
    };
    struct StampPressure {
        float sizeMinimum, opacityMinimum, flowMinimum;
        float roundnessMinimum = 1, sizeJitter = 0, angleJitter = 0, roundnessJitter = 0;
        float opacityJitter = 0, flowJitter = 0;
        int scatterCount = 1;
        bool scatterPressure = false, followDirection = false, flipXJitter = false, flipYJitter = false;
        StampColor color{};
        BlendMode composite = BlendMode::Normal;
        std::shared_ptr<const StampCurves> curves{};
        StampSmudge smudge{};
        StampTangent tangent{};
        StampSketch sketch{};
        StampHatching hatching{};
        StampCurveBrush curveBrush{};
        bool hasCurve(StampCurves::Channel channel) const
        {
            return curves && !curves->tables[channel].empty();
        }
        float value(StampCurves::Channel channel, float pressure, float minimum) const
        {
            if (hasCurve(channel)) return curves->sample(channel, pressure);
            return minimum + (1.f - minimum) * pressure;
        }
        bool active() const { return sizeMinimum >= 0; }
        bool jittered() const
        {
            return sizeJitter || angleJitter || roundnessJitter || opacityJitter || flowJitter ||
                   flipXJitter || flipYJitter;
        }
        bool rotates() const
        {
            return followDirection || angleJitter || hasCurve(StampCurves::TiltRotation) ||
                   (curves && curves->motionRotation);
        }
        bool tilted() const { return curves && curves->hasTilt; }
        bool usesMotion() const { return curves && !curves->motion.empty(); }
        bool path() const { return sketch.enabled || curveBrush.enabled; }
        bool lines() const { return path() || hatching.enabled; }
        bool varied() const
        {
            return tangent.active() || lines() || smudge.enabled || curves ||
                   roundnessMinimum != 1 || scatterCount != 1 ||
                   scatterPressure || followDirection || jittered();
        }
        bool valid() const
        {
            if (!smudge.valid() || !color.valid() ||
                (composite != BlendMode::Normal && !supportsBlendMode(composite))) return false;
            if (!tangent.valid() || !sketch.valid() || !hatching.valid() || !curveBrush.valid()) return false;
            if (lines() && (scatterPressure || scatterCount != 1 || hasCurve(StampCurves::Scatter))) return false;
            const int direct = int(tangent.active()) + int(sketch.enabled) + int(hatching.enabled) +
                               int(curveBrush.enabled);
            if (direct > 1 || (direct && (smudge.enabled || color.active()))) return false;
            if (!active()) return sizeMinimum == -1 && opacityMinimum == -1 && flowMinimum == -1 &&
                                  !varied() && !color.active() && composite == BlendMode::Normal;
            const auto unit = [](float v) { return v >= 0 && v <= 1; };
            return unit(sizeMinimum) && unit(opacityMinimum) && unit(flowMinimum) && unit(roundnessMinimum) &&
                   unit(sizeJitter) && unit(angleJitter) && unit(roundnessJitter) && unit(opacityJitter) &&
                   unit(flowJitter) && scatterCount >= 1 && scatterCount <= 16;
        }
    };
    static StampPressure defaultStampPressure() { return {-1, -1, -1}; }
    bool beginStampStroke(float x, float y, float pressure, Pixel color, float size, int width, int height,
                          const uint8_t *mask, float spacing, float angle, bool erase, const float *copies, int count,
                          float scatter = 0, bool scatterBothAxes = true,
                          StampPressure response = defaultStampPressure(), PenTilt tilt = {});
    bool beginGradientStroke(float x, float y, int kind, int repeat,
                             const float *positions, const Pixel *colors, int count,
                             BlendMode blendMode, float opacity, bool dither);
    bool beginLiquify(float x, float y, float pressure, float size, int mode, float strength, float hardness,
                      const int *indices, int count);
    // A temporary brush test surface shares the preset pool, never the document or its history.
    enum class ScratchOp { Clear, Begin, Move, End, Cancel, Undo };
    static constexpr int ScratchSide = 1024;
    static constexpr int ScratchStamp = -3;
    static constexpr int ScratchErasePreset = -4;
    struct SampledTip {
        int width;
        int height;
        const uint8_t *mask;
        float scatter;
        bool scatterBothAxes;
        StampPressure response;
    };
    bool renderStampPreview(const SampledTip &stamp, const PresetSettings &settings, int64_t surfaceKey,
                            const BrushPreviewPressure &pressure, std::vector<uint8_t> &frame) const;
    int scratch(ScratchOp action, int width, int height, const float *points, int count,
                int brush, Pixel ink, float size, float flow, float angle, float spacing,
                int shape, float ratio, float hardness, const uint8_t *&pixels, const int *times,
                const SampledTip &stamp, int64_t surfaceKey, const PenTilt *tilts = nullptr);
    bool moveStroke(const float *samples, int count, const int *times = nullptr, const PenTilt *tilts = nullptr);
    bool stashFreehand();
    bool restoreFreehand();
    bool endStroke();
    bool vectorStrokeBounds(DirtyRect &out) const;
    bool readVectorPatch(DirtyRect area, Pixel *out) const;
    bool endVectorStroke(int64_t layerId, InkBlock data, InkCounts counts);
    bool pasteVectorSelection(int64_t revision, int64_t selection, int64_t layerId,
                              Layer picked, const Layer &remainder);
    bool replaceVectorInk(int64_t revision, int64_t layerId, std::shared_ptr<Raster> image,
                          InkBlock data, InkCounts counts);
    void cancelStroke();
    bool fill(int x, int y, Pixel color);
    bool fillLayerForeground(int index, Pixel color, float opacity);
    Pixel pick(int x, int y);
    Pixel pickColor(int x, int y, int sampling);
    bool encloseAndFill(std::vector<int32_t> points, const EncloseFill &options);
    bool beginFillPreview(FillPreview fill);
    bool updateFillPreview(int tolerance);
    bool commitFillPreview();
    bool cancelFillPreview();
    Pixel pickFrame(int x, int y, int background) const;
    Pixel pickSolo(int x, int y, int index, int mode);
    const Pixel *render();
    bool renderAnimationRow(int index, int background, int width, int height, int y, Pixel *out) const;
    const uint8_t *renderFrame();
    const uint8_t *renderLayerThumbnail(int index, int width, int height, bool mask = false);
    DirtyRectList beginRenderTiles(bool forceFull, const FrameView &view = {});
    bool beginAdjustmentTiles(int index, NodeAction action, int value, bool original, const Mapping &mapping);
    bool beginPixelFilterTiles(PixelFilter &plan, const int *indices, int count);
    // Only read after a successful tile request and before the next document operation.
    const uint8_t *tileFrame() { return needsRefresh() ? renderFrame() : m_frame.data(); }
private:
    struct History {
        Document state;
        size_t bytes;
        bool restoreSelection;
        bool selectionOnly = false;
        // Other end of a transient transform: POST on undo stack, PRE on redo stack.
        SelectionRegion transformSelection{};
    };
    struct Point {
        float x;
        float y;
        float pressure;
        PenTilt tilt{};
    };
    struct StrokeCopy {
        float a, b, tx, c, d, ty, inverseDet;
        Point map(Point p) const
        {
            return {a * p.x + b * p.y + tx, c * p.x + d * p.y + ty, p.pressure,
                    {a * p.tilt.x + b * p.tilt.y, c * p.tilt.x + d * p.tilt.y, p.tilt.rotation}};
        }
        void local(float x, float y, float &u, float &v) const
        {
            u = (d * x - b * y) * inverseDet;
            v = (a * y - c * x) * inverseDet;
        }
    };
    struct DabPosition { double x, y; };
    struct Stamp {
        struct Variation {
            float size, roundness, opacity, flow;
            float cosine = 1, sine = 0;
            bool flipX = false, flipY = false;
            void rotate(double angle);
        };
        struct Branch {
            float xx, xy, yx, yy; // inverse of local rotation followed by the symmetry transform
            float halfWidth, halfHeight;
            double reachX = 0, reachY = 0; // include every allowed tip angle and both scatter axes
            float halfDet = .5f;
            bool reaches(DabPosition p, DirtyRect area) const
            {
                return p.x + reachX >= area.x && p.x - reachX <= area.x + area.w &&
                       p.y + reachY >= area.y && p.y - reachY <= area.y + area.h;
            }
        };
        struct Budget {
            Point origin;
            double untilNext;
            int64_t remaining;
        };
        int64_t stepCost = 0, remaining = 0;
        int impressions = 1;
        int width, height;
        float scale;
        double spacing, untilNext;
        bool erase, solid, bounded, animated;
        uint8_t maximum;
        bool flipX = false, flipY = false;
        uint64_t seed = 0, dabIndex = 0;
        float scatterRadius = 0, normalX = 0, normalY = 1;
        bool scatterBothAxes = true;
        StampPressure response = defaultStampPressure();
        StampMotion motion;
        std::array<float, StampMotionCurve::Targets> strokeRandom{};
        StampColorField colors;
        std::unique_ptr<SketchHistory> history;
        CurveHistory curveHistory;
        Branch branches[MaxStrokeCopies + 1];
        Branch mirrored[MaxStrokeCopies + 1];
        uint8_t mask[MaxStampSide * MaxStampSide];
        int32_t integral[(MaxStampSide + 1) * (MaxStampSide + 1)];
        static constexpr int Block = 8, Blocks = MaxStampSide / Block;
        uint8_t maxima[Blocks][Blocks];

        void prepare(int w, int h, const uint8_t *pixels, float size, float step, bool erasing,
                     uint8_t pipeMaximum = 0);
        void applyTilt(Variation &v, PenTilt tilt) const;
        void applyMotion(Variation &v, uint64_t dab, double t, PenTilt tilt) const;
        Variation vary(uint64_t index, float pressure, PenTilt tilt, double t) const;
        Branch axis(int branch, uint64_t index, const Variation &variation) const;
        void prepareMaxima();
        struct Sampler {
            int width, height;
            bool solid;
            uint8_t maximum;
            const uint8_t *mask;
            const int32_t *integral;
            float sample(float x, float y, float zoomX, float zoomY, float inverseX, float inverseY) const;
        };
        Sampler sampler(const TipPipe *pipe, uint64_t index, float pressure) const;
    };
    struct Gradient {
        enum Kind { Linear, Radial, Conical, Symmetric, Diamond };
        enum Spread { Pad, Loop, Mirror };
        static constexpr int Steps = 4096;
        Pixel ramp[Steps + 1]{};
        uint8_t stopAt[Steps + 1]{};
        Pixel colors[MaxGradientStops]{};
        float positions[MaxGradientStops]{};
        int stopCount = 0;
        Kind kind = Linear;
        Spread repeat = Pad;
        Layer paint; // Compositing properties shared by all pixels of this gradient.
        bool dither = false;
        float dx = 0;
        float dy = 0;
        float radius = 0;
        float scale = 0;
        double denominator = 0;
        double angle = 0;

        void prepare(Kind shape, Spread spread, const float *stops, const Pixel *values, int count,
                     BlendMode mode, float opacity, bool orderedDither, bool locked);
        Pixel colorAt(float t) const;
        float position(float x, float y) const;
    };

    bool hasLayer(int index) const { return index >= 0 && index < int(m_current.layers.size()); }
    bool inside(int x, int y) const { return x >= 0 && y >= 0 && x < m_current.width && y < m_current.height; }
    void clearDocument();
    void installDocument(Document next, int64_t nextId);
    bool canChangeTime() const;
    int timelinePaintLayer(int64_t revision, int64_t layerId) const;
    bool renderDocumentRows(const Document &doc, const WriteRow &write);
    bool renderSizedRows(const Document &doc, int width, int height, const WriteRow &write);
    bool commitSelections(StoredSelections items);
    bool applySelection(const SelectionRegion &incoming, int mode);
    const Raster *sampleLayer(int sampling) const;
    bool colorCandidates(const ColorSelection &options, std::vector<uint8_t> &mask, bool thresholds = false);
    bool rasterizeLasso(std::vector<int32_t> points, SelectionRegion &region, bool antialias = false) const;
    bool renderFill(FillPreview &fill, int tolerance);
    bool previewValid() const;
    void resetSelectionModifiers();
    bool editable(int index, bool requireVisible = true, bool allowMissingExposure = false) const;
    bool editable() const { return editable(m_current.active); }
    bool canEditWholeLayer(int index) const;
    bool flipLayerRect(int index, DirtyRect rect, bool horizontal);
    bool changeMask(int index, NodeAction action, int value, std::u16string name = {});
    bool preparePixelFilter(PixelFilter &plan, const int *indices, int count) const;
    bool bakeAdjustment(Layer &target, const Layer &filter, size_t &cost);
    bool canInsertLayer() const;
    // Return the number of child planes, or -1 if the subtree could not be rendered.
    int renderGroupRows(int index, const std::function<void(int, const Pixel *)> &consume);
    bool flattenGroup(int index);
    enum class NewCel { None, Blank, Imported };
    void insertLayer(std::u16string name, std::shared_ptr<Raster> image, bool clearSelection,
                     std::shared_ptr<Raster> afterCut = {}, TextJson textJson = {}, NewCel cel = NewCel::None);
    bool alphaLocked() const {
        const auto &layer = m_current.layers[m_current.active];
        return !layer.maskSelected && layer.alphaLocked;
    }
    void markFull();
    void resetUndoHistory();
    void trimUndo();
    bool commitSelection(SelectionRegion next, SelectionBaseline *baseline = nullptr);
    void stashTransformSelection(bool recorded);
    void restoreHistory(History &step, History &inverse);
    void commit(Document next, size_t cost = 0, bool restoreSelection = false);
    void commitLayer(std::shared_ptr<Raster> image, const SelectionRegion *selection = nullptr);
    void commitLayerAt(int index, std::shared_ptr<Raster> image, const SelectionRegion *selection = nullptr);
    void commitResize(Document next);
    void refresh(const Document &doc, const FrameView &view = {});
    void refreshPreview(const Document &preview, const FrameView &view);
    void refreshFilterTiles(const Document &preview, const FrameView &view);
    struct OnionLayer;
    struct OnionView;
    bool prepareMotion(Document &doc, const OnionView *onions);
    bool motionSource(const Document &doc, int index, MotionSurface &surface, const OnionView *onions);
    static void drawMotion(const Layer &layer, int left, int right, int y, Pixel *out);
    void drawLayerStroke(const Layer &layer, DirtyRect rect, Pixel *dst, int stride, const OnionLayer *onion);
    void styledRows(const Layer &layer, const std::function<void(int, const Pixel *)> &consume);
    std::shared_ptr<Raster> styledImage(const Layer &layer);
    void compositeLayer(const Layer &layer, int left, int right, int y, Pixel *out,
                        const OnionLayer *onion = nullptr);
    template<int Capacity, class Draw>
    void compositeStack(const Document &doc, Pixel *dst, int count, int y, int left, const int *cols,
                        Draw draw, LayerArea *area = nullptr) const;
    void compositeGhost(const Layer &layer, Pixel tint, int strength, int left, int right, int y);
    static Pixel ghostPixel(Pixel dst, Pixel src, Pixel tint, int strength, unsigned opacity);
    static Pixel compositePixel(Pixel dst, Pixel src, BlendMode mode, int opacity, bool preserve);
    static Pixel layerPixel(Pixel dst, Pixel src, const Layer &layer)
    {
        return compositePixel(dst, src, layer.blendMode, layer.opacity, layer.alpha != LayerAlpha::Normal);
    }
    static Pixel framePixel(const Layer &layer, const Layer *paper, Pixel src, Pixel under);
    template<int MaxSide = MaxThumbnailSide, class Select, class Adjust>
    bool renderLayerPreviewRow(LayerArea &area, const Document &doc, int width, int height, int y, uint8_t *out,
                               bool wholeLayers, Select select, Adjust adjust, const FrameView *frame = nullptr) const;
    template<int MaxSide = MaxThumbnailSide, class Adjust>
    bool renderPreviewRow(LayerArea &area, int width, int height, int y, uint8_t *out, Adjust adjust,
                          const Document *preview = nullptr) const;
    static Pixel over(Pixel dst, Pixel src, unsigned alpha);
    static Pixel blend(Pixel dst, Pixel src, unsigned alpha, BlendMode mode);
    std::shared_ptr<Raster> positionedImage(int width, int height, int x, int y, const ReadPixels &read) const;
    bool transformSources(TransformSources &sources, const int *indices, int count, SelectionTransform mode) const;
    const Puppet *preparePuppet(const int *indices, int count, DirtyRect bounds, const LayerTransform &t) const;
    bool commitTransform(const int *indices, int count, DirtyRect bounds, const LayerTransform &t,
                         bool stashSelection = false);
    Pixel paintOver(Pixel dst, Pixel src, unsigned alpha) const;
    Pixel strokePixel(Pixel dst, int at) const;
    Pixel selectedStrokePixel(Pixel dst, int x, int y, int at, unsigned amount) const;
    bool gradient() const { return m_brush == LinearGradient || m_brush == RadialGradient; }
    void beginGradient(Pixel endColor);
    void moveGradient(float x, float y);
    Pixel gradientPixel(Pixel dst, int x, int y) const;
    struct SmudgeState;
    bool beginSmudge();
    bool moveSmudge(const float *samples, int count);
    struct WetStamp;
    bool beginWetStamp(const StampSmudge &smudge, const Raster &source, unsigned opacity);
    void preserveWetProjection(DirtyRect rect);
    DirtyRect wetImpression(const Stamp &tip, const Stamp::Branch &axis, const Stamp::Sampler &sampler,
                            const Stamp::Variation &variation, int branch, uint64_t index,
                            double x, double y, float pressure, Pixel ink);
    struct LiquifyState;
    bool moveLiquify(const float *samples, int count, bool tap = false);
    const Layer *liquifyTarget(const Layer &layer) const;
    const Pixel *liquifySpan(const Layer &layer, int x, int y, int count, const Pixel *source, Pixel *out);
    void commitLiquify();
    int prepareCopies(const float *copies, int count);
    bool startSurfaceMask(float size);
    // The color's alpha caps the whole stroke. A sampled preset may additionally cap
    // each dab's contribution according to pressure, independently of its flow.
    struct DabFlow {
        float amount;
        int limit = 255;
        uint8_t accumulate(uint8_t prior, uint8_t dab) const
        {
            return uint8_t(prior + (limit - prior) * dab * (amount / 255.f) + .5f);
        }
    };
    uint8_t pressureTextureAlpha(uint8_t alpha, int x, int y, float pressure, DabFlow flow);
    unsigned surfaceInk(unsigned coverage, int at, Pixel &ink) const;
    void startStamp(Stamp &tip, std::vector<uint8_t> &field, float angle, float scatter, bool scatterBothAxes);
    DabPosition dabPosition(const Stamp *tip, int branch, Point point) const;
    bool preflightStamp(const float *samples, int count);
    bool moveDabs(Stamp *tip, std::vector<uint8_t> &field, Point point, Stamp::Budget *budget = nullptr);
    // Built-in tips use their continuous capsule at full flow and 10% diameter spacing otherwise.
    double flowSpacing() const { return m_radius > 2.5f ? .2 * m_radius : .5; }
    DirtyRect flowDab(int branch, double x, double y, float pressure);
    uint8_t tipAlpha(int x, int y, float distance, float pressure, const StrokeCopy *copy);
    DirtyRect stampDab(const Stamp &tip, std::vector<uint8_t> &field, int branch, uint64_t index,
                       double x, double y, float pressure, PenTilt tilt, double t = 1.);
    DirtyRect stampImpression(const Stamp &tip, std::vector<uint8_t> &field, int branch, uint64_t index,
                              double x, double y, float pressure, PenTilt tilt, double t);
    template<class Paint>
    void traceCapsule(Point a, Point b, const StrokeCopy *copy, float radius, int saturated, const Paint &paint);
    void trace(Point a, Point b, const StrokeCopy *copy = nullptr);
    void sketchPoint(Point point);
    void curvePoint(Point point);
    void stampLine(Point a, Point b, float width, float opacity, DabFlow flow, Pixel color);
    void traceAll(Point a, Point b);
    void ellipse(Point a, Point b, const StrokeCopy *copy = nullptr);
    void moveShape(Point end);
    void rectangle(Point a, Point b, const StrokeCopy *copy);
    void polygon(Point a, Point b);
    void fillPolygon(const Point *vertices, int count);
    void invalidateMask();
    void clearMask();
    void maskBounds(DirtyRect rect);
    void cover(int x, int y, float distance, float pressure, const StrokeCopy *copy = nullptr);

#ifdef REVERIE_KRITA
    struct KritaGraph;
    struct PresetLibrary;
    struct PresetStroke;
    std::shared_ptr<PresetLibrary> m_library;
    std::shared_ptr<KritaGraph> m_graph;
    std::shared_ptr<PresetStroke> m_preset;
    static bool usesGraph(const Document &doc);
    static void syncGraph(const Document &doc, std::shared_ptr<KritaGraph> &cache);
    void syncGraph(const Document &doc) { syncGraph(doc, m_graph); }
    static bool renderGraphRows(const Document &doc, const WriteRow &write);
    void project(DirtyRect rect);
    void movePreset(const float *samples, int count, const int *times = nullptr, const PenTilt *tilts = nullptr);
#endif
    // A prospective blank device exists only for a stroke splitting a hold. No
    // uncommitted key is visible to document readers or the undo/redo stacks.
    bool m_autoKeyframes = false;
    std::shared_ptr<const Raster> m_autoBlank;
    bool targetsVector() const;
    bool vectorWritable() const;
    bool prepareStrokeTarget(std::shared_ptr<const Raster> &blank, bool vectorBrush = false) const noexcept;
    void setStrokeBlank(std::shared_ptr<const Raster> blank);
    const Raster &strokeBase() const {
        return m_autoBlank ? *m_autoBlank : *m_current.layers[m_current.active].target();
    }
    size_t strokeChangeCost(const Raster &image, const Raster *blank, DirtyRect bounds) const;
    bool commitStrokeImage(std::shared_ptr<Raster> image, const Raster *blank, DirtyRect bounds);
    std::shared_ptr<Raster> paintedStroke() const;
    bool freehandTargetMatches() const;
    // Only the touched tiles are detached from the committed paint device.
    struct Freehand {
        std::shared_ptr<Raster> image;
        SelectionRegion selection;
        int64_t revision = 0;
        int layer = -1;
        bool mask = false;
        std::shared_ptr<const Raster> blank;
        DirtyRect bounds;
    } m_freehand;
    std::shared_ptr<Raster> m_preview;
    std::unique_ptr<FillPreview> m_fill;
    std::unique_ptr<DesktopRaster> m_scratch;
    std::unique_ptr<DesktopRaster> m_timeline;
    // One independent cel, shared until either the source or destination is edited.
    std::optional<RasterKey> m_timelineClipboard;
    // Populated only on the detached renderer during a streaming archive import.
    std::vector<RasterTrack> m_stagedTracks;
    // Sequential media imports share untouched keys. The staged copy is never used by the compositor.
    struct TimelineMedia {
        int64_t revision, layerId;
        int start, limit;
        std::shared_ptr<RasterTrack> track;
        int count = 0;
        size_t replacedBytes = 0;
    };
    std::optional<TimelineMedia> m_media;
    Document m_current;
    mutable std::shared_ptr<Puppet> m_puppet;
    // A detached source for a single paste. Its sole plane carries the destination ID for stale-target checks.
    struct {
        Document source;
        DirtyRect bounds;
        mutable std::shared_ptr<Puppet> puppet;
    } m_clipboard;
    SelectionBaseline m_selectionBase;
    SelectionRegion m_transformSelection;
    uint64_t m_nextModifierKey = 1;
    std::unique_ptr<SelectionPreview> m_selectionPreview;
    int64_t m_nextId = 1;
    int64_t m_selectionRevision = 0;
    int64_t m_nextRevision = 1;
    std::deque<History> m_undo;
    std::deque<History> m_redo;
    size_t m_undoLimit = 50;
    size_t m_undoBytes = 0;
    // A single diagonal can touch very few of the tiles in its bounding box. Keep exact
    // tile membership until compositing. Only the published frame needs the 8-rectangle ABI.
    struct StrokeTiles {
        static constexpr int Side = Raster::Side;
        static constexpr int Count = (MaxSide + Side - 1) / Side;
        struct Band {
            std::bitset<Count> tiles;
            DirtyRect bounds;
        };
        std::array<Band, Count> rows{};
        DirtyRect bounds{};

        bool empty() const { return dirtyRectEmpty(bounds); }
        void addSpan(int left, int right, int y)
        {
            auto &row = rows[y / Side];
            row.bounds = dirtyRectUnited(row.bounds, {left, y, right - left, 1});
            for (int i = left / Side; i <= (right - 1) / Side; ++i) row.tiles[i] = true;
        }
        void add(const StrokeTiles &other)
        {
            bounds = dirtyRectUnited(bounds, other.bounds);
            for (int y = other.bounds.y / Side; y * Side < other.bounds.y + other.bounds.h; ++y) {
                rows[y].tiles |= other.rows[y].tiles;
                rows[y].bounds = dirtyRectUnited(rows[y].bounds, other.rows[y].bounds);
            }
        }

        // Disjoint runs ensure overlapping dabs, mirrored tips and crossings are painted once.
        template<class Draw> void visit(const Draw &draw) const
        {
            for (int j = bounds.y / Side; j * Side < bounds.y + bounds.h; ++j) {
                const auto &row = rows[j];
                const auto &box = row.bounds;
                const int right = box.x + box.w;
                for (int i = box.x / Side; i * Side < right;) {
                    if (!row.tiles[i]) {
                        ++i;
                        continue;
                    }
                    const int left = std::max(box.x, i * Side);
                    do { ++i; } while (i * Side < right && row.tiles[i]);
                    draw(DirtyRect{left, box.y, std::min(right, i * Side) - left, box.h});
                }
            }
        }
    };
    StrokeTiles m_traceMask; // coverage accumulated since pen down
    StrokeTiles m_traceDamage; // sparse changes since the last projection, including old previews
    bool needsRefresh() const { return m_dirty.count || !m_traceDamage.empty(); }
    DirtyRectList m_dirty; // pending recomposition
    DirtyRectList m_damage; // recomposited pixels not yet consumed by the tile publisher
    std::optional<FrameView> m_projection;
    int m_projectionTime = -1; // Time-relative references may change within one held exposure.
    std::optional<Document> m_solo; // Shares the source devices across incremental stroke updates.
    LayerArea m_filterArea;
    void projectArea(const Document &doc, DirtyRect rect, LayerArea &area, bool skipPaper = false,
                     const OnionView *onions = nullptr, int offset = 0);
    void projectArea(const Document &doc, DirtyRect rect, bool skipPaper = false)
    {
        projectArea(doc, rect, m_filterArea, skipPaper);
    }
    std::vector<Pixel> m_composite;
    std::vector<uint8_t> m_frame;
    std::vector<uint8_t> m_thumbnail;
    std::vector<uint8_t> m_coverage;
    DirtyRect m_extent;
    Point m_last{};
    struct Shape {
        bool fill = false, center = false, square = false;
        float cornerRadius = 0;
        int count = 0;
        Point vertices[MaxShapeVertices]{};
    } m_shape;
    StrokeCopy m_copies[MaxStrokeCopies]{};
    int m_copyCount = 0;
    Gradient m_gradient;
    std::unique_ptr<Stamp> m_stamp;
    int64_t m_surfaceKey = 0;
    std::shared_ptr<const BrushSurface> m_loadedSurface, m_surface;
    uint64_t m_maskStrokeSequence = 0;
    std::unique_ptr<Stamp> m_maskTip;
    std::vector<uint8_t> m_maskCoverage;
    std::vector<uint8_t> m_textureDepth; // Only for pressure-dependent lightness / gradient strokes.
    std::shared_ptr<LiquifyState> m_liquify;
    std::shared_ptr<SmudgeState> m_smudge;
    std::shared_ptr<WetStamp> m_wetStamp;
    bool m_pigmentMixing = false;
    bool m_eraseTip = false;
    float m_brushFlow = 1;
    double m_flowUntilNext = 0;
    int m_brush = -1;
    float m_radius = 0;
    Pixel m_color = 0;
};
} // namespace reverie::desktop
