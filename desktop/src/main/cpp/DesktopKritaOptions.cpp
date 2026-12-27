// SPDX-License-Identifier: GPL-3.0-or-later
#include "DesktopKritaOptions.h"

#include <KisCurveOptionData.h>
#include <KisEmbeddedTextureData.h>
#include <KisResourceTypes.h>
#include <KisResourcesInterface.h>
#include <KoColorSpace.h>
#include <KoColorSpaceRegistry.h>
#include <kis_paintop_preset.h>
#include <kis_paintop_settings.h>
#include <QDomDocument>
#include <QFileInfo>
#include <cmath>

namespace reverie::desktop {
namespace {
using Settings = KisPaintOpSettings;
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
    {"SmudgeLength", "SmudgeRateValue"},
    {"ColorRate", "ColorRateValue"},
    {"SmudgeRadius", "SmudgeRadiusValue", 0, Scalar::Real, 0, 3},
    {"PaintThickness", "PaintThicknessValue"},
    {"ThicknessMode", "PaintThicknessThicknessMode", 2, Scalar::Integer, 1, 2},
};
const Scalar precision[] = {
    {"Precision", "KisPrecisionOption/precisionLevel", 5, Scalar::Integer, 1, 5},
    {"AutoPrecision", "KisPrecisionOption/AutoPrecisionEnabled", 0, Scalar::Flag},
};
const Scalar mask[] = {
    {"MaskRatio", "MaskingBrush/MasterSizeCoeff", 1, Scalar::Real, .1, 3},
    {"MaskSpacing", nullptr, .1, Scalar::Real, .02, 1.5},
    {"MaskAngle", nullptr, 0, Scalar::Real, 0, 360},
    {"MaskScatter", "MaskingBrush/Preset/ScatterValue"},
};

bool textured(const QString &id)
{
    return id == "paintbrush" || id == "colorsmudge";
}

template<typename Action>
void forEachField(const KisPaintOpPresetSP &preset, Action action)
{
    const auto id = preset->paintOp().id();
    if (textured(id)) {
        for (const auto &item : texture) action(item);
        for (const auto &item : precision) action(item);
    }
    if (id == "colorsmudge") for (const auto &item : smudge) action(item);
    if (!preset->settings()->getString(definition).isEmpty()) for (const auto &item : mask) action(item);
}

double readField(const Settings &s, const Scalar &field)
{
    const QString name(field.name);
    if (field.type == Scalar::Flag) return s.getBool(field.property, field.initial != 0);
    if (!field.property) {
        QDomDocument doc;
        if (!doc.setContent(s.getString(definition))) return field.initial;
        const auto root = doc.documentElement();
        if (name == "MaskAngle") return std::fmod(root.attribute("angle").toDouble() * 180 / M_PI + 360., 360.);
        return root.attribute("spacing", "0.1").toDouble();
    }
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
    if (field.type == Scalar::Flag) s.setProperty(field.property, value == 1);
    else if (field.type == Scalar::Integer) s.setProperty(field.property, int(value));
    else if (field.property) s.setProperty(field.property, value);
    else {
        QDomDocument doc;
        if (!doc.setContent(s.getString(definition))) return false;
        auto root = doc.documentElement();
        if (name == "MaskAngle") root.setAttribute("angle", value * M_PI / 180.);
        else {
            root.setAttribute("spacing", value);
            root.setAttribute("useAutoSpacing", 0);
        }
        s.setProperty(definition, doc.toString(-1));
    }
    if (name == "MaskRatio") s.setProperty("MaskingBrush/UseMasterSize", true);
    if (name == "MaskScatter") s.setProperty("MaskingBrush/Preset/PressureScatter", value > 0.);
    if (name == "SmudgeRadius") s.setProperty("SmudgeRadiusVersion", 2);
    if (name == "TextureStrength") s.setProperty("Pressure" + textureStrength, true);
    if (name == "SmudgeLength" || name == "ColorRate" || name == "SmudgeRadius" || name == "PaintThickness") {
        const auto key = QString(field.property).chopped(5); // strip the "Value" suffix
        s.setProperty("Pressure" + key, value > 0 || s.getBool(key + "UseCurve") || name == "SmudgeLength");
    }
    return true;
}

bool setPattern(Settings &settings, const QString &name)
{
    if (name.isEmpty() || name.size() > 255 || name.contains('/') || name.contains('\\') ||
        name.contains(QChar::Null) || (!name.endsWith(".png") && !name.endsWith(".pat"))) return false;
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
    forEachField(preset, [&](const Scalar &field) {
        append(field.name, QString::number(readField(s, field)));
    });
    if (textured(preset->paintOp().id())) {
        const auto name = QFileInfo(s.getString("Texture/Pattern/PatternFileName")).fileName();
        append("Pattern", name.isEmpty() ? defaultPattern : name);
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
    if (!s.getString(definition).isEmpty()) append("MaskMode", s.maskingBrushCompositeOp());
}

bool applyBrushOptions(const KisPaintOpPresetSP &preset, const QMap<QString, QString> &edits)
{
    auto &s = *preset->settings();
    auto pending = edits;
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
    bool valid = true;
    forEachField(preset, [&](const Scalar &field) {
        if (pending.contains(field.name) && !writeField(s, field, pending.take(field.name))) valid = false;
    });
    if (!valid) return false;
    if (textured(preset->paintOp().id())) {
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
