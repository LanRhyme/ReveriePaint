// SPDX-License-Identifier: GPL-3.0-or-later
#include "DesktopKritaOptions.h"
#include "DesktopKritaInternal.h"
#include "ReverieBrushResourcePool.h"

#include <KisCurveOptionData.h>
#include <KisEmbeddedTextureData.h>
#include <KisResourceTypes.h>
#include <KisResourcesInterface.h>
#include <KoColorSpace.h>
#include <KoColorSpaceRegistry.h>
#include <KoColorTransformation.h>
#include <kis_brush.h>
#include <kis_brush_based_paintop_settings.h>
#include <kis_paintop_preset.h>
#include <kis_paintop_registry.h>
#include <kis_paintop_settings.h>
#include <QDomDocument>
#include <QFileInfo>
#include <cmath>

namespace reverie::desktop {
namespace {
using Settings = KisPaintOpSettings;
const QString mainDefinition = "brush_definition";
const QString definition = "MaskingBrush/Preset/brush_definition";
const QStringList maskModes = {
    "multiply", "darken", "overlay", "dodge", "burn", "linear_dodge", "linear_burn",
    "hard_mix_photoshop", "hard_mix_softer_photoshop", "subtract"
};
const QString defaultPattern = "01_canvas.png";
const QString textureStrength = "Texture/Strength/";

struct Scalar {
    enum Type { Real, Flag, Integer };
    const char *name;
    const char *property;
    double initial = 0;
    Type type = Real;
    double min = 0;
    double max = 1;
};

const Scalar texture[] = {
    {"Texture", "Texture/Pattern/Enabled", 0, Scalar::Flag},
    {"TextureMode", "Texture/Pattern/TexturingMode", 0, Scalar::Integer, 0, 15},
    {"TextureScale", "Texture/Pattern/Scale", 1, Scalar::Real, .2, 4},
    {"TextureStrength", "Texture/Strength/Value", 1},
    {"TextureInvert", "Texture/Pattern/Invert", 0, Scalar::Flag},
    {"TextureSoft", "Texture/Pattern/UseSoftTexturing", 0, Scalar::Flag},
    {"TextureBrightness", "Texture/Pattern/Brightness", 0, Scalar::Real, -1, 1},
    {"TextureContrast", "Texture/Pattern/Contrast", 1, Scalar::Real, 0, 2},
};
const Scalar smudge[] = {
    {"SmudgeMode", "SmudgeRateMode", 0, Scalar::Integer},
    {"SmearAlpha", "SmudgeRateSmearAlpha", 1, Scalar::Flag},
    {"SmudgeOverlay", "MergedPaint", 0, Scalar::Flag},
    {"SmudgeNew", "SmudgeRateUseNewEngine", 0, Scalar::Flag},
    {"SmudgeLength", "SmudgeRateValue", .5},
    {"ColorRate", "ColorRateValue", .5},
    {"SmudgeRadius", "SmudgeRadiusValue", 0, Scalar::Real, 0, 3},
    {"PaintThickness", "PaintThicknessValue"},
    {"ThicknessMode", "PaintThicknessThicknessMode", 2, Scalar::Integer, 1, 2},
};
const Scalar precision[] = {
    {"Precision", "KisPrecisionOption/precisionLevel", 5, Scalar::Integer, 1, 5},
    {"AutoPrecision", "KisPrecisionOption/AutoPrecisionEnabled", 0, Scalar::Flag},
};
const QStringList colorSources = {
    "plain", "gradient", "uniform_random", "total_random", "pattern", "pattern_locked"
};
const Scalar colors[] = {
    {"ColorDarken", "DarkenValue"},
    {"HueJitter", "hValue"},
    {"SatJitter", "sValue"},
    {"ValJitter", "vValue"},
};
const Scalar stroke[] = {
    {"StrokeAuto", nullptr, 0, Scalar::Integer},
    {"StrokeIsotropic", "Spacing/Isotropic", 0, Scalar::Flag},
    {"StrokeAxisX", "Scattering/AxisX", 1, Scalar::Flag},
    {"SizeJitter", nullptr},
    {"SpeedSize", nullptr},
    {"Airbrush", "PaintOpSettings/isAirbrushing", 0, Scalar::Flag},
    {"AirbrushRate", "PaintOpSettings/rate", 30, Scalar::Real, 10, 120},
};
const Scalar primaryTip[] = {
    {"TipMask", nullptr, 0, Scalar::Integer, 0, 2},
    {"TipShape", nullptr, 0, Scalar::Integer},
    {"TipSpikes", nullptr, 2, Scalar::Integer, 2, 20},
    {"TipFade", nullptr, 1},
    {"TipSoftness", "SoftnessValue", 1, Scalar::Real, .1, 1},
    {"TipDensity", nullptr, 1},
    {"TipRandomness", nullptr},
    {"TipAntiAlias", nullptr, 1, Scalar::Integer},
    {"TipApplication", nullptr, 0, Scalar::Integer, 0, 3},
    {"TipLightness", "LightnessStrengthValue", 1},
    {"TipRatio", nullptr, 1, Scalar::Real, .05, 1},
    {"TipRotation", "ReverieRotation", 0, Scalar::Real, 0, 360},
    {"TipJitter", nullptr},
    {"TipScatter", "ScatterValue"},
    {"TipSharpness", "SharpnessValue"},
    {"TipSharpnessSoftness", "Sharpness/softness", 0, Scalar::Integer, 0, 100},
};
const Scalar mask[] = {
    {"MaskRatio", "MaskingBrush/MasterSizeCoeff", 1, Scalar::Real, .1, 3},
    {"MaskSpacing", nullptr, .1, Scalar::Real, .02, 1.5},
    {"MaskAngle", nullptr, 0, Scalar::Real, 0, 360},
    {"MaskScatter", "MaskingBrush/Preset/ScatterValue"},
    {"MaskAxisX", "MaskingBrush/Preset/Scattering/AxisX", 1, Scalar::Flag},
    {"MaskShape", nullptr, 0, Scalar::Integer},
    {"MaskFade", nullptr, 1},
    {"MaskSoftness", "MaskingBrush/Preset/SoftnessValue"},
};

bool textured(const QString &id)
{
    return id == "paintbrush" || id == "colorsmudge";
}

bool hasPrimaryTip(const Settings &s)
{
    return dynamic_cast<const KisBrushBasedPaintOpSettings *>(&s) && !s.getString(mainDefinition).isEmpty();
}

bool canSwitchEngine(const KisPaintOpPresetSP &preset)
{
    const auto *registry = KisPaintOpRegistry::instance();
    return textured(preset->paintOp().id()) && hasPrimaryTip(*preset->settings()) &&
           registry->get("paintbrush") && registry->get("colorsmudge");
}

// Swapping the paintop id alone leaves the wrong concrete settings type. Use
// Krita's factory for the destination and keep the preset's typed properties.
bool switchEngine(const KisPaintOpPresetSP &preset, const QString &id)
{
    if (!textured(id) || !canSwitchEngine(preset)) return false;
    if (preset->paintOp().id() == id) return true;
    if (id == "colorsmudge" && !prepareSmudgeColorSpace()) return false;
    const auto old = preset->settings();
    auto next = KisPaintOpRegistry::instance()->createSettings(KoID(id), old->resourcesInterface());
    auto *brushSettings = dynamic_cast<KisBrushBasedPaintOpSettings *>(next.data());
    if (!brushSettings) return false;
    const auto properties = old->getProperties();
    for (auto it = properties.cbegin(); it != properties.cend(); ++it) next->setProperty(it.key(), it.value());
    next->setProperty("paintop", id);
    if (id == "colorsmudge") {
        for (const auto &field : smudge) {
            if (!next->hasProperty(field.property)) next->setProperty(field.property, field.initial);
        }
        for (const auto &name : {QStringLiteral("SmudgeRate"), QStringLiteral("ColorRate")}) {
            if (!next->hasProperty("Pressure" + name)) next->setProperty("Pressure" + name, true);
            if (!next->hasProperty(name + "UseCurve")) next->setProperty(name + "UseCurve", false);
        }
    }
    const auto tip = brushSettings->brush();
    if (!tip || tip->width() <= 0 || tip->height() <= 0) return false;
    preset->setSettings(next);
    return preset->settings() && preset->paintOp().id() == id;
}

template<typename Action>
void forEachField(const KisPaintOpPresetSP &preset, Action action)
{
    const auto id = preset->paintOp().id();
    if (textured(id)) {
        for (const auto &item : texture) action(item);
        for (const auto &item : colors) action(item);
        if (hasPrimaryTip(*preset->settings())) for (const auto &item : stroke) action(item);
        for (const auto &item : precision) action(item);
    }
    if (id == "colorsmudge") for (const auto &item : smudge) action(item);
    if (hasPrimaryTip(*preset->settings())) for (const auto &item : primaryTip) action(item);
    if (!preset->settings()->getString(definition).isEmpty()) for (const auto &item : mask) action(item);
}

// Android's mergedJitterSpec adds a fuzzy sensor without replacing an existing angle curve.
double angleJitter(const Settings &s)
{
    KisCurveOptionData rotation{KoID("Rotation")};
    if (rotation.read(&s) && rotation.isChecked && rotation.useCurve) {
        for (const auto *sensor : rotation.sensors()) {
            if (sensor->isActive && sensor->id.id() == "fuzzy") return qBound(0., rotation.strengthValue, 1.);
        }
    }
    return 0.;
}

bool setAngleJitter(Settings &s, double value)
{
    KisCurveOptionData rotation{KoID("Rotation")};
    if (!rotation.read(&s)) return false;
    KisSensorData *fuzzy = nullptr;
    bool others = false;
    for (auto *sensor : rotation.sensors()) {
        if (sensor->id.id() == "fuzzy") fuzzy = sensor;
        else if (sensor->isActive) {
            if (rotation.isChecked && rotation.useCurve) others = true;
            else sensor->isActive = false;
        }
    }
    if (!fuzzy) return false;
    if (value > 0) {
        if (!rotation.isChecked || !rotation.useCurve) {
            rotation.useSameCurve = false;
            fuzzy->curve = "0,0;1,1;";
        }
        fuzzy->isActive = true;
        rotation.isChecked = rotation.useCurve = true;
        rotation.strengthValue = value;
    } else if (rotation.isChecked && rotation.useCurve && fuzzy->isActive) {
        if (others) fuzzy->isActive = false;
        else rotation.isChecked = false;
    } else return true;
    rotation.write(&s);
    return true;
}

// Android's PresetPropertyMap encodes speed as a linear multiplier from 1 to 1 - 0.7 * amount.
// Do not claim arbitrary authored speed curves when reading the slider or clearing it.
double speedAmount(const QString &curve)
{
    const auto points = curve.split(';', Qt::SkipEmptyParts);
    if (points.size() != 2) return 0.;
    constexpr double tolerance = 1e-5;
    double coords[4];
    for (int i = 0; i < 2; ++i) {
        const auto pair = points[i].split(',');
        if (pair.size() != 2) return 0.;
        for (int j = 0; j < 2; ++j) {
            bool ok;
            const double value = pair[j].toDouble(&ok);
            if (!ok || !std::isfinite(value)) return 0.;
            coords[2 * i + j] = value;
        }
    }
    if (std::abs(coords[0]) > tolerance || std::abs(coords[1] - 1) > tolerance ||
        std::abs(coords[2] - 1) > tolerance || coords[3] < .3 - tolerance) return 0.;
    return qBound(0., (1. - coords[3]) / .7, 1.);
}

double sizeModifier(const Settings &s, bool speed)
{
    KisCurveOptionData size{KoID("Size")};
    if (!size.read(&s) || !size.isChecked || !size.useCurve) return 0.;
    for (const auto *sensor : size.sensors()) {
        if (!sensor->isActive || sensor->id.id() != (speed ? "speed" : "fuzzy")) continue;
        const auto curve = size.useSameCurve ? size.commonCurve : sensor->curve;
        if (speed) return speedAmount(curve);
        bool ok;
        const double minimum = curve.section(';', 0, 0).section(',', 1, 1).toDouble(&ok);
        return ok ? qBound(0., 1. - minimum, 1.) : 1.;
    }
    return 0.;
}

// Preserve pressure, speed and jitter independently even if they originally shared a curve.
bool setSizeModifier(Settings &s, double value, bool speed)
{
    KisCurveOptionData size{KoID("Size")};
    if (!size.read(&s)) return false;
    KisSensorData *target = nullptr;
    bool others = false;
    for (auto *sensor : size.sensors()) {
        if (sensor->id.id() == (speed ? "speed" : "fuzzy")) {
            target = sensor;
        } else if (sensor->isActive) {
            if (size.isChecked && size.useCurve) {
                others = true;
                if (size.useSameCurve) sensor->curve = size.commonCurve;
            } else sensor->isActive = false;
        }
    }
    if (!target) return false;
    if (value > (speed ? .001 : 0.)) {
        if (!size.isChecked || !size.useCurve) size.strengthValue = 1.;
        size.isChecked = size.useCurve = target->isActive = true;
        size.useSameCurve = false;
        target->curve = speed ? "0,1;1," + QString::number(1. - .7 * value) + ";"
                              : "0," + QString::number(1. - value) + ";1,1;";
    } else if (size.isChecked && size.useCurve && target->isActive) {
        if (speed && !speedAmount(size.useSameCurve ? size.commonCurve : target->curve)) return true;
        if (others) target->isActive = false;
        else size.isChecked = false;
    } else return true;
    size.write(&s);
    return true;
}

bool colorOption(const QString &name)
{
    return name == "ColorDarken" || name == "HueJitter" || name == "SatJitter" || name == "ValJitter";
}

bool setColorStrength(Settings &s, const QString &key, double value)
{
    KisCurveOptionData data{KoID(key)};
    if (!data.read(&s)) return false;
    if (key == "Darken" && !supportsDabDarkening()) data.useCurve = false;
    if (value > 0. && (!data.isChecked || !data.useCurve)) {
        if (key == "Darken") {
            data.useCurve = false;
        } else {
            // A new jitter uses Krita's per-dab random sensor. Existing active curves win.
            data.useCurve = true;
            data.useSameCurve = false;
            for (auto *sensor : data.sensors()) {
                sensor->isActive = sensor->id.id() == "fuzzy";
                if (sensor->isActive) sensor->curve = "0,0;1,1;";
            }
        }
    }
    data.isChecked = value > 0.;
    data.strengthValue = value;
    data.write(&s);
    return true;
}

double readField(const Settings &s, const Scalar &field)
{
    const QString name(field.name);
    if (name == "Airbrush") {
        return s.getBool(field.property, s.getBool("AirbrushOption/isAirbrushing", s.getBool("Airbrush/isChecked")));
    }
    if (name == "AirbrushRate") {
        const double rate = s.getDouble(field.property, s.getDouble("AirbrushOption/rate", field.initial));
        return std::isfinite(rate) ? qBound(field.min, rate, field.max) : field.initial;
    }
    if (field.type == Scalar::Flag) return s.getBool(field.property, field.initial != 0);
    if (name == "TipJitter") return angleJitter(s);
    if (name == "SizeJitter" || name == "SpeedSize") return sizeModifier(s, name == "SpeedSize");
    if (colorOption(name) && !s.getBool("Pressure" + QString(field.property).chopped(5))) return 0.;
    if (name == "TipScatter" && !s.getBool("PressureScatter")) return 0;
    if (name == "TipSharpness" && !s.getBool("PressureSharpness")) return 0;
    if (name == "TipSoftness" && !s.getBool("PressureSoftness")) return 1;
    if (name == "TipLightness" && !s.getBool("PressureLightnessStrength")) return 1;
    if (!field.property) {
        QDomDocument doc;
        const auto &key = name.startsWith("Mask") ? definition : mainDefinition;
        if (!doc.setContent(s.getString(key))) return field.initial;
        const auto root = doc.documentElement();
        const auto generator = root.firstChildElement("MaskGenerator");
        if (name == "StrokeAuto") {
            const auto enabled = root.attribute("useAutoSpacing");
            return enabled == "1" || enabled == "true";
        }
        if (name.endsWith("Shape")) return generator.attribute("type", "circle") == "circle" ? 0 : 1;
        if (name.endsWith("Fade")) return qBound(0., generator.attribute("hfade", "1").toDouble(), 1.);
        if (name == "TipMask") {
            const auto id = generator.attribute("id");
            return id == "soft" ? 2 : id == "gauss" ? 1 : 0;
        }
        if (name == "TipRatio") {
            const double ratio = generator.isNull() ?
                (s.getBool("PressureRatio") ? s.getDouble("RatioValue", 1.) : 1.) :
                generator.attribute("ratio", "1").toDouble();
            return qBound(.05, ratio, 1.);
        }
        if (name == "TipSpikes") return qBound(2, generator.attribute("spikes", "2").toInt(), 20);
        if (name == "TipAntiAlias") return generator.attribute("antialiasEdges", "1").toInt() == 1;
        if (name == "TipDensity") return qBound(0., root.attribute("density", "1").toDouble(), 1.);
        if (name == "TipRandomness") return qBound(0., root.attribute("randomness").toDouble(), 1.);
        if (name == "TipApplication") return qBound(0, root.attribute("brushApplication").toInt(), 3);
        if (name == "MaskAngle") return std::fmod(root.attribute("angle").toDouble() * 180 / M_PI + 360., 360.);
        return root.attribute("spacing", "0.1").toDouble();
    }
    if (name == "MaskScatter" && !s.getBool("MaskingBrush/Preset/PressureScatter", false)) return 0;
    double value = s.getDouble(field.property, field.initial);
    if (name == "SmudgeRadius" && s.getInt("SmudgeRadiusVersion", 1) < 2) value /= 100.;
    if (name == "ThicknessMode" && value != 1) value = 2;
    return qBound(field.min, value, field.max);
}

bool writeField(Settings &s, const Scalar &field, const QString &text)
{
    const QString name(field.name);
    bool ok;
    const double value = text.toDouble(&ok);
    if (!ok || !std::isfinite(value) || value < field.min || value > field.max) return false;
    if (field.type != Scalar::Real && QString::number(int(value)) != text) return false;
    if (name == "TipJitter") return setAngleJitter(s, value);
    if (name == "SizeJitter" || name == "SpeedSize") return setSizeModifier(s, value, name == "SpeedSize");
    if (colorOption(name)) return setColorStrength(s, QString(field.property).chopped(5), value);
    if (field.type == Scalar::Flag) s.setProperty(field.property, value == 1);
    else if (field.property && field.type == Scalar::Integer) s.setProperty(field.property, int(value));
    else if (field.property) s.setProperty(field.property, value);
    else {
        QDomDocument doc;
        const auto &key = name.startsWith("Mask") ? definition : mainDefinition;
        if (!doc.setContent(s.getString(key))) return false;
        auto root = doc.documentElement();
        const bool automatic = root.attribute("type") == "auto_brush";
        if (name == "StrokeAuto") root.setAttribute("useAutoSpacing", int(value));
        else if (name == "MaskAngle") root.setAttribute("angle", value * M_PI / 180.);
        else if (name == "MaskSpacing") {
            root.setAttribute("spacing", value);
            root.setAttribute("useAutoSpacing", 0);
        } else if (name == "TipApplication") {
            if (automatic) return true;
            root.removeAttribute("ColorAsMask");
            root.setAttribute("brushApplication", int(value));
        } else if (!automatic) {
            // Bitmaps use the Ratio option. Keep generated shape parameters dormant until switched back.
            if (name == "TipRatio") {
                // Turning on a constant ratio must not revive an unused factory pressure curve.
                if (!s.getBool("PressureRatio")) s.setProperty("RatioUseCurve", false);
                s.setProperty("RatioValue", value);
                s.setProperty("PressureRatio", true);
            }
            return true;
        } else {
            auto generator = root.firstChildElement("MaskGenerator");
            if (generator.isNull()) return false;
            if (name.endsWith("Shape")) generator.setAttribute("type", value == 1 ? "rct" : "circle");
            else if (name.endsWith("Fade")) {
                generator.setAttribute("hfade", value);
                generator.setAttribute("vfade", value);
            } else if (name == "TipMask") {
                generator.setAttribute("id", value == 2 ? "soft" : value == 1 ? "gauss" : "default");
            } else if (name == "TipSpikes") generator.setAttribute("spikes", int(value));
            else if (name == "TipRatio") generator.setAttribute("ratio", value);
            else if (name == "TipAntiAlias") generator.setAttribute("antialiasEdges", int(value));
            else if (name == "TipDensity") root.setAttribute("density", value);
            else if (name == "TipRandomness") root.setAttribute("randomness", value);
            else return false;
        }
        s.setProperty(key, doc.toString(-1));
    }
    if (name == "TipScatter") s.setProperty("PressureScatter", value > 0 || s.getBool("ScatterUseCurve"));
    if (name == "StrokeAxisX") s.setProperty("Scattering/AxisY", true);
    if (name == "TipSoftness") s.setProperty("PressureSoftness", true);
    if (name == "TipLightness") s.setProperty("PressureLightnessStrength", true);
    if (name == "TipSharpness") {
        s.setProperty("PressureSharpness", value > 0 || s.getBool("SharpnessUseCurve"));
        s.setProperty("Sharpness/alignoutline", value > 0);
    }
    if (name == "MaskSoftness") {
        s.setProperty("MaskingBrush/Preset/PressureSoftness", true);
        s.setProperty("MaskingBrush/Preset/SoftnessUseCurve", false);
    }
    if (name == "MaskRatio") s.setProperty("MaskingBrush/UseMasterSize", true);
    if (name == "MaskScatter") {
        s.setProperty("MaskingBrush/Preset/PressureScatter", value > 0.);
        if (value > 0.) {
            s.setProperty("MaskingBrush/Preset/ScatterUseCurve", true);
            s.setProperty("MaskingBrush/Preset/ScatterSensor", QStringLiteral("<params id=\"fuzzy\"/>"));
            s.setProperty("MaskingBrush/Preset/Scattering/AxisY", true);
        }
    }
    if (name == "MaskAxisX") s.setProperty("MaskingBrush/Preset/Scattering/AxisY", true);
    if (name == "SmudgeRadius") s.setProperty("SmudgeRadiusVersion", 2);
    if (name == "TextureStrength") s.setProperty("Pressure" + textureStrength, true);
    if (name == "SmudgeLength" || name == "ColorRate" || name == "SmudgeRadius" || name == "PaintThickness") {
        const auto key = QString(field.property).chopped(5); // strip the "Value" suffix
        s.setProperty("Pressure" + key, value > 0 || s.getBool(key + "UseCurve") || name == "SmudgeLength");
    }
    return true;
}

// The resource pool also indexes by stem and deduplicates identical tips. A hit may therefore
// carry a different filename (oil_knife.gbr vs oil_knife.png). Resolve collisions against an
// empty index so the filename and checksum both describe the exact asset chosen in the picker.
KisBrushSP resolveBrushTip(Settings &s, const QString &name)
{
    const auto folder = kritaRoot() + "/brushes";
    const QFileInfo file(folder + '/' + name);
    if (!file.isFile() || file.isSymLink()) return {};
    auto resources = s.resourcesInterface();
    if (!resources) return {};
    auto brush = resources->source<KisBrush>(ResourceType::Brushes).bestMatch({}, name, {});
    if (brush && brush->valid() && QFileInfo(brush->filename()).fileName() == name) return brush;
    auto *pool = dynamic_cast<ReverieBrushResourcePool *>(resources.data());
    if (!pool) return {};
    auto lookup = QSharedPointer<ReverieBrushResourcePool>::create();
    lookup->setSelfWeak(lookup);
    lookup->indexBrushDir(folder);
    auto exact = lookup->findBrushBySignature({}, name);
    if (!exact || !exact->valid() || QFileInfo(exact->filename()).fileName() != name) return {};
    pool->addResource(ResourceType::Brushes, exact, {name}, exact->md5Sum());
    return exact;
}

// Build a new tip definition so a bitmap never inherits the old tip's md5 or generator.
// Other properties (including opacity, flow and size dynamics) belong to the preset.
bool setBrushTip(Settings &s, const QString &name, bool secondary)
{
    const auto &key = secondary ? definition : mainDefinition;
    QDomDocument original;
    if (!original.setContent(s.getString(key))) return false;
    const auto old = original.documentElement();
    if (old.tagName() != "Brush") return false;
    QDomDocument doc;
    auto tip = doc.createElement("Brush");
    doc.appendChild(tip);
    for (const auto *key : {"angle", "spacing", "useAutoSpacing", "autoSpacingCoeff", "scale"}) {
        if (old.hasAttribute(key)) tip.setAttribute(key, old.attribute(key));
    }
    tip.setAttribute("BrushVersion", 2);
    const int mode = old.attribute("brushApplication").toInt();
    tip.setAttribute("brushApplication", secondary || name == "auto" ? 0 : qBound(0, mode, 3));
    if (name == "auto") {
        tip.setAttribute("type", "auto_brush");
        auto generator = doc.createElement("MaskGenerator");
        generator.setAttribute("id", "default");
        generator.setAttribute("type", "circle");
        const double diameter = s.paintOpSize() * (secondary ? s.getDouble("MaskingBrush/MasterSizeCoeff", 1.) : 1.);
        generator.setAttribute("diameter", qBound(1., diameter, 1536.));
        generator.setAttribute("hfade", 1);
        generator.setAttribute("vfade", 1);
        generator.setAttribute("spikes", 2);
        const double ratio = !secondary && s.getBool("PressureRatio") ? s.getDouble("RatioValue", 1.) : 1.;
        generator.setAttribute("ratio", qBound(.05, ratio, 1.));
        generator.setAttribute("antialiasEdges", 1);
        tip.appendChild(generator);
    } else {
        const bool png = name.endsWith(".png");
        const bool svg = name.endsWith(".svg");
        if (name.size() > 255 || name.contains('/') || name.contains('\\') ||
            (!png && !svg && !name.endsWith(".gbr") && !name.endsWith(".gih"))) return false;
        for (const auto ch : name) if (ch.category() == QChar::Other_Control) return false;
        const auto brush = resolveBrushTip(s, name);
        if (!brush) return false;
        tip.setAttribute("type", png ? "png_brush" : svg ? "svg_brush" : "gbr_brush");
        tip.setAttribute("filename", name);
        const auto generator = old.firstChildElement("MaskGenerator");
        if (!secondary && !generator.isNull()) {
            const double ratio = qBound(.05, generator.attribute("ratio", "1").toDouble(), 1.);
            if (ratio != 1.) {
                s.setProperty("RatioValue", ratio);
                s.setProperty("PressureRatio", true);
            }
        }
        if (!brush->md5Sum().isEmpty()) tip.setAttribute("md5sum", brush->md5Sum());
    }
    s.setProperty(key, doc.toString(-1));
    if (secondary) s.setProperty("MaskingBrush/UseMasterSize", true);
    return true;
}

bool tipMirror(const Settings &s, const QString &prefix, bool horizontal)
{
    return s.getBool(prefix + "PressureMirror", false) &&
        s.getBool(prefix + (horizontal ? "HorizontalMirrorEnabled" : "VerticalMirrorEnabled"), false);
}

bool applyTip(Settings &s, QMap<QString, QString> &edits, bool secondary)
{
    const QString tip = secondary ? "MaskTip" : "Tip";
    if (edits.contains(tip) && !setBrushTip(s, edits.take(tip), secondary)) return false;
    const QString flip = secondary ? "MaskFlip" : "TipFlip";
    if (!edits.contains(flip + 'X') && !edits.contains(flip + 'Y')) return true;
    const QString prefix = secondary ? "MaskingBrush/Preset/" : "";
    bool x = tipMirror(s, prefix, true);
    bool y = tipMirror(s, prefix, false);
    auto read = [&](const QString &key, bool &flag) {
        if (!edits.contains(key)) return true;
        const auto value = edits.take(key);
        if (value != "0" && value != "1") return false;
        flag = value == "1";
        return true;
    };
    if (!read(flip + 'X', x) || !read(flip + 'Y', y)) return false;
    s.setProperty(prefix + "HorizontalMirrorEnabled", x);
    s.setProperty(prefix + "VerticalMirrorEnabled", y);
    s.setProperty(prefix + "PressureMirror", x || y);
    if (x || y) {
        s.setProperty(prefix + "MirrorUseCurve", true);
        s.setProperty(prefix + "MirrorSensor", QStringLiteral("<params id=\"fuzzy\"/>"));
    }
    return true;
}

double secondaryMix(const Settings &s)
{
    if (!s.getBool("PressureMix") || s.getBool("MixUseCurve", true)) return 0.;
    return qBound(0., 1. - s.getDouble("MixValue", 1.), 1.);
}

bool pressureMix(const Settings &s)
{
    KisCurveOptionData data{KoID("Mix")};
    if (!data.read(&s) || !data.isChecked || !data.useCurve) return false;
    for (const auto *sensor : data.sensors()) {
        if (sensor->isActive && sensor->id.id() == "pressure") return true;
    }
    return false;
}

bool applyColorSource(Settings &s, QMap<QString, QString> &pending)
{
    if (pending.contains("ColorSource")) {
        auto source = pending.take("ColorSource");
        if (!colorSources.contains(source)) return false;
        if (source == "pattern_locked") source = "lockedpattern";
        s.setProperty("ColorSource/Type", source);
    }
    if (!pending.contains("SecondaryMix") && !pending.contains("PressureMix")) return true;
    double amount = secondaryMix(s);
    if (pending.contains("SecondaryMix")) {
        bool ok;
        amount = pending.take("SecondaryMix").toDouble(&ok);
        if (!ok || !std::isfinite(amount) || amount < 0. || amount > 1.) return false;
    }
    bool pressure = pressureMix(s);
    if (pending.contains("PressureMix")) {
        const auto text = pending.take("PressureMix");
        if (text != "0" && text != "1") return false;
        pressure = text == "1";
    }
    KisCurveOptionData data{KoID("Mix")};
    if (!data.read(&s)) return false;
    if (pressure) {
        if (pressureMix(s)) return true;
        for (auto *sensor : data.sensors()) {
            if (sensor->id.id() == "pressure") {
                sensor->isActive = true;
                sensor->curve = "0,0;1,1;";
            } else if (sensor->isActive) {
                if (!data.isChecked || !data.useCurve) sensor->isActive = false;
                else if (data.useSameCurve) sensor->curve = data.commonCurve;
            }
        }
        data.useCurve = data.isChecked = true;
        data.useSameCurve = false;
        data.strengthValue = 1.;
    } else {
        // The user edits the secondary share. Krita stores the foreground weight.
        data.useCurve = false;
        data.isChecked = amount > 0.;
        if (data.isChecked) data.strengthValue = 1. - amount;
    }
    data.write(&s);
    return true;
}

bool setPattern(Settings &settings, const QString &name)
{
    if (name.isEmpty() || name.size() > 255 || name.contains('/') || name.contains('\\') ||
        name.contains('%') || name.contains(QChar::Null) ||
        (!name.endsWith(".png") && !name.endsWith(".pat"))) return false;
    auto resources = settings.resourcesInterface();
    if (!resources) return false;
    const auto result = resources->source<KoPattern>(ResourceType::Patterns).bestMatch({}, name, {});
    if (!result || !result->valid() || QFileInfo(result->filename()).fileName() != name) return false;
    KisEmbeddedTextureData::fromPattern(result).write(&settings);
    settings.setProperty("Texture/Pattern/Pattern", QString());
    return true;
}

bool setTexturePressure(Settings &s, const QString &text)
{
    bool ok;
    const double minimum = text.toDouble(&ok);
    if (!ok || !(minimum == -1 || (minimum >= 0 && minimum <= 1))) return false;
    KisCurveOptionData data{KoID(textureStrength)};
    data.read(&s);
    data.isChecked = true;
    data.useCurve = minimum >= 0;
    data.strengthValue = s.getDouble(textureStrength + "Value", 1.);
    if (data.useCurve) {
        data.useSameCurve = true;
        data.commonCurve = "0," + QString::number(minimum) + ";1,1;";
        for (auto *sensor : data.sensors()) {
            sensor->isActive = sensor->id.id() == "pressure";
            if (sensor->isActive) sensor->curve = data.commonCurve;
        }
    }
    data.write(&s);
    return true;
}
} // namespace

// Minimal RGB spaces (including the headless runtime) may have no Lab darkening transform.
bool supportsDabDarkening()
{
    static const bool supported = [] {
        const auto *space = KoColorSpaceRegistry::instance()->rgb8();
        if (!space) return false;
        std::unique_ptr<KoColorTransformation> transform(space->createDarkenAdjustment(128, false, 0.));
        return bool(transform);
    }();
    return supported;
}

bool supportsPresetMask(const KisPaintOpPresetSP &preset)
{
    const auto &s = *preset->settings();
    return !s.getString(definition).isEmpty() ||
           (textured(preset->paintOp().id()) && hasPrimaryTip(s) && KisPaintOpRegistry::instance()->get("paintbrush"));
}

bool configurePresetMask(const KisPaintOpPresetSP &preset, bool enabled)
{
    if (!supportsPresetMask(preset)) return false;
    auto &s = *preset->settings();
    // Match PresetPropertyMap.writeMasking. A preset with no secondary brush
    // gets a round tip linked to the primary size. Authored dynamics survive.
    if (s.getString(definition).isEmpty()) {
        s.setProperty(definition, QStringLiteral(R"(<Brush angle="0" spacing="0.1" scale="1" useAutoSpacing="0"/>)"));
        s.setProperty("MaskingBrush/UseMasterSize", true);
        s.setProperty("MaskingBrush/MasterSizeCoeff", 1.);
        s.setProperty("MaskingBrush/MaskingCompositeOp", maskModes.first());
        s.setProperty("MaskingBrush/Preset/paintop", QStringLiteral("paintbrush"));
        for (const auto &key : {"MaskingBrush/Preset/OpacityUseCurve", "MaskingBrush/Preset/FlowUseCurve"}) {
            if (!s.hasProperty(key)) s.setProperty(key, false);
        }
        if (!setBrushTip(s, "auto", true)) return false;
    }
    s.setProperty("MaskingBrush/Enabled", enabled);
    return true;
}

void appendBrushOptions(QString &result, const KisPaintOpPresetSP &preset)
{
    auto &s = *preset->settings();
    auto append = [&](const QString &name, const QString &value) {
        result += "\n@" + name + '=' + value;
    };
    auto composite = s.paintOpCompositeOp();
    if (composite == "copy" || composite == "destination-in") composite = "normal";
    if (composite == "destination-atop") composite = "behind";
    append("Composite", composite);
    append("Eraser", s.eraserMode() ? "1" : "0");
    const auto engine = preset->paintOp().id();
    if (canSwitchEngine(preset)) {
        append("Engine", engine);
        if (engine == "paintbrush") {
            for (const auto &field : smudge) append(field.name, QString::number(readField(s, field)));
        }
    }
    if (textured(engine)) append("PaintingMode", s.getInt("PaintOpAction", 2) == 1 ? "1" : "2");
    forEachField(preset, [&](const Scalar &field) {
        append(field.name, QString::number(readField(s, field)));
    });
    if (textured(preset->paintOp().id())) {
        const auto name = QFileInfo(s.getString("Texture/Pattern/PatternFileName")).fileName();
        append("Pattern", name.isEmpty() ? defaultPattern : name);
        auto source = s.getString("ColorSource/Type", "plain");
        if (source == "lockedpattern") source = "pattern_locked";
        append("ColorSource", colorSources.contains(source) ? source : colorSources.first());
        append("SecondaryMix", QString::number(secondaryMix(s)));
        append("PressureMix", pressureMix(s) ? "1" : "0");
        KisCurveOptionData data{KoID(textureStrength)};
        double min = -1;
        if (data.read(&s) && data.isChecked && data.useCurve) {
            for (const auto *sensor : data.sensors()) {
                if (sensor->isActive && sensor->id.id() == "pressure") {
                    const auto curve = data.useSameCurve ? data.commonCurve : sensor->curve;
                    min = curve.section(';', 0, 0).section(',', 1, 1).toDouble();
                }
            }
        }
        append("TextureMinimum", QString::number(min));
    }
    auto appendTip = [&](bool secondary) {
        const QString flip = secondary ? "MaskFlip" : "TipFlip";
        const QString prefix = secondary ? "MaskingBrush/Preset/" : "";
        QDomDocument doc;
        if (!doc.setContent(s.getString(secondary ? definition : mainDefinition))) return;
        const auto tip = doc.documentElement();
        const auto asset = QFileInfo(tip.attribute("filename")).fileName();
        append(secondary ? "MaskTip" : "Tip", tip.attribute("type") == "auto_brush" ? QStringLiteral("auto") : asset);
        append(flip + 'X', tipMirror(s, prefix, true) ? "1" : "0");
        append(flip + 'Y', tipMirror(s, prefix, false) ? "1" : "0");
    };
    if (hasPrimaryTip(s)) appendTip(false);
    if (!s.getString(definition).isEmpty()) {
        append("MaskMode", s.maskingBrushCompositeOp());
        appendTip(true);
    } else if (supportsPresetMask(preset)) {
        for (const auto &field : mask) append(field.name, QString::number(field.initial));
        append("MaskMode", maskModes.first());
        append("MaskTip", "auto");
        append("MaskFlipX", "0");
        append("MaskFlipY", "0");
    }
}

bool applyBrushOptions(const KisPaintOpPresetSP &preset, const QMap<QString, QString> &edits)
{
    auto pending = edits;
    if (pending.contains("Engine") && !switchEngine(preset, pending.take("Engine"))) return false;
    auto &s = *preset->settings();
    if (pending.contains("PaintingMode")) {
        const auto value = pending.take("PaintingMode");
        if (!textured(preset->paintOp().id()) || (value != "1" && value != "2")) return false;
        s.setProperty("PaintOpAction", value.toInt());
    }
    // A switch back to pixels can retain edits for the next switch to smudge.
    if (edits.contains("Engine") && preset->paintOp().id() == "paintbrush") {
        for (const auto &field : smudge) {
            if (pending.contains(field.name) && !writeField(s, field, pending.take(field.name))) return false;
        }
    }
    if (pending.contains("Composite")) {
        const auto id = pending.take("Composite");
        const auto *cs = KoColorSpaceRegistry::instance()->rgb8();
        if (id == "copy" || id == "destination-atop" || id == "destination-in" ||
            !cs || !cs->hasCompositeOp(id)) return false;
        s.setPaintOpCompositeOp(id);
    }
    if (pending.contains("Eraser")) {
        const auto value = pending.take("Eraser");
        if (value != "0" && value != "1") return false;
        s.setEraserMode(value == "1");
    }
    if (hasPrimaryTip(s) && !applyTip(s, pending, false)) return false;
    if (!s.getString(definition).isEmpty() && !applyTip(s, pending, true)) return false;
    bool valid = true;
    forEachField(preset, [&](const Scalar &field) {
        if (pending.contains(field.name) && !writeField(s, field, pending.take(field.name))) valid = false;
    });
    if (!valid) return false;
    // The canvas background is a painter resource shared by all paintops.
    if (pending.contains("MixColor")) {
        const auto text = pending.take("MixColor");
        bool ok;
        const int rgb = text.toInt(&ok);
        if (!ok || rgb < 0 || rgb > 0xffffff || text != QString::number(rgb)) return false;
        s.setProperty("ReverieBackground", rgb);
    }
    if (textured(preset->paintOp().id())) {
        if (!applyColorSource(s, pending)) return false;
        if (pending.contains("Pattern")) {
            if (!setPattern(s, pending.take("Pattern"))) return false;
        } else if (edits.value("Texture") == "1" && s.getString("Texture/Pattern/PatternFileName").isEmpty()) {
            if (!setPattern(s, defaultPattern)) return false;
        }
        if (pending.contains("TextureMinimum") && !setTexturePressure(s, pending.take("TextureMinimum"))) return false;
    }
    if (pending.contains("MaskMode") && !s.getString(definition).isEmpty()) {
        const auto mode = pending.take("MaskMode");
        if (!maskModes.contains(mode)) return false;
        s.setProperty("MaskingBrush/MaskingCompositeOp", mode);
    }
    return pending.isEmpty();
}
} // namespace reverie::desktop
