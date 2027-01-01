// SPDX-License-Identifier: GPL-3.0-or-later
#include "DesktopKritaDynamics.h"
#include "DesktopKritaOptions.h"

#include <KisCurveOptionData.h>
#include <kis_paintop_preset.h>
#include <kis_paintop_settings.h>
#include <QSet>
#include <QStringList>

namespace reverie::desktop {
namespace {
const QStringList options = {
    "Size", "Opacity", "Flow", "Rotation", "Spacing", "Scatter", "Ratio",
    "Softness", "Sharpness", "Darken", "h", "s", "v",
    "SmudgeRate", "ColorRate", "SmudgeRadius", "PaintThickness", "LightnessStrength"
};
const QStringList sensors = {
    "pressure", "drawingangle", "fade", "distance", "speed", "time", "fuzzy", "fuzzystroke",
    "declination", "ascension", "xtilt", "ytilt", "rotation"
};

bool supports(const KisPaintOpSettings &settings, const QString &key)
{
    // KisBrushOp exposes this option even when an older preset omits its default sensor.
    if (key == "LightnessStrength") {
        return settings.getString("paintop") == "paintbrush" && !settings.getString("brush_definition").isEmpty();
    }
    // Pixel and smudge paintops both instantiate HSV options even when their sensors are omitted.
    if (key == "h" || key == "s" || key == "v") {
        const auto engine = settings.getString("paintop");
        if (engine == "paintbrush" || engine == "colorsmudge") return true;
    }
    return settings.hasProperty(key + "Sensor") || settings.hasProperty(key + "UseCurve") ||
           settings.hasProperty("Pressure" + key);
}

// Match Android PresetPropertyMap. Size and spacing own their strength, other options
// share the value with a static slider and carry dynamic strength in the sensor curve.
bool ownsValue(const QString &key) { return key == "Size" || key == "Spacing"; }
bool attenuates(const QString &key) { return key == "Opacity" || key == "Flow"; }

KisCurveOptionData option(const QString &key)
{
    using Check = KisCurveOptionData::Checkability;
    return KisCurveOptionData(KoID(key), attenuates(key) ? Check::NotCheckable : Check::Checkable);
}

KisSensorData *primarySensor(KisCurveOptionData &data)
{
    for (auto *sensor : data.sensors()) {
        if (sensor->isActive) return sensor;
    }
    return nullptr;
}

bool unit(const QString &text, double &value)
{
    bool ok = false;
    value = text.toDouble(&ok);
    return ok && value >= 0 && value <= 1;
}

QString parseCurve(QString text, const QString &key, double strength)
{
    if (text.endsWith(';')) text.chop(1);
    const auto points = text.split(';');
    if (points.size() < 2 || points.size() > 64) return {};
    QString curve;
    double previous = -1;
    for (const auto &point : points) {
        const auto comma = point.indexOf(',');
        double x, y;
        if (comma <= 0 || !unit(point.left(comma), x) || !unit(point.mid(comma + 1), y) || x <= previous) return {};
        previous = x;
        if (!ownsValue(key)) y = y * strength + (attenuates(key) ? 1. - strength : 0.);
        curve += QString::number(x, 'g', 12) + ',' + QString::number(y, 'g', 12) + ';';
    }
    return curve;
}

bool applyOption(KisPaintOpSettings &settings, const QStringList &fields)
{
    const auto &key = fields[0];
    double strength;
    if (!options.contains(key) || !supports(settings, key) || !sensors.contains(fields[2]) ||
        (fields[1] != "1" && fields[1] != "0") || !unit(fields[3], strength)) return false;
    const auto curve = parseCurve(fields[4], key, strength);
    if (curve.isEmpty()) return false;
    auto data = option(key);
    if (!data.read(&settings)) return false;
    auto *original = primarySensor(data);
    KisSensorData *next = nullptr;
    for (auto *sensor : data.sensors()) {
        if (sensor->id.id() == fields[2]) next = sensor;
        if (data.useSameCurve && sensor->isActive) sensor->curve = data.commonCurve;
    }
    if (!next || !original) return false;
    data.useCurve = fields[1] == "1";
    if (data.useCurve) {
        data.isChecked = true;
        // Keep the other sensors (including stylus, speed and jitter channels)
        // and their calibrated ranges, even when changing the primary sensor.
        if (!next->isActive) original->isActive = false;
        next->isActive = true;
        next->curve = data.commonCurve = curve;
        data.useSameCurve = false;
        if (ownsValue(key)) data.strengthValue = strength;
    }
    data.write(&settings);
    return true;
}
} // namespace

std::u16string readPresetDynamics(const KisPaintOpPresetSP &preset)
{
    auto settings = preset->settings();
    QString result = !supportsPresetMask(preset) ? "mask=-1" : settings->hasMaskingSettings() ? "mask=1" : "mask=0";
    appendBrushOptions(result, preset);
    for (const auto &key : options) {
        if (!supports(*settings, key) || (key == "Darken" && !supportsDabDarkening())) continue;
        auto data = option(key);
        if (!data.read(settings.data())) continue;
        const auto *sensor = primarySensor(data);
        if (!sensor) continue;
        const auto strength = ownsValue(key) ? data.strengthValue : settings->getDouble(key + "DynamicStrength", 1.);
        const auto curve = data.useSameCurve ? data.commonCurve : sensor->curve;
        result += '\n' + key + (data.isChecked && data.useCurve ? "|1|" : "|0|") + sensor->id.id() +
                  '|' + QString::number(strength) + '|' + settings->getString(key + "RawCurve", curve);
    }
    return result.toStdU16String();
}

KisPaintOpPresetSP withPresetDynamics(const KisPaintOpPresetSP &source, const std::u16string &config)
{
    // The wire format is defined in studio-ui/PresetDynamics.kt. Each message replaces
    // all previous edits. Always work on an isolated clone until every row is valid.
    if (config.empty() || config == u"mask=-1") return source;
    if (config.size() > 32768) return {};
    const auto rows = QString::fromStdU16String(config).split('\n');
    if (rows.size() > options.size() + 96) return {};
    auto preset = qSharedPointerDynamicCast<KisPaintOpPreset>(source->clone());
    if (!preset || !preset->settings()) return {};
    auto settings = preset->settings();
    if (rows[0] != "mask=-1") {
        if (rows[0] != "mask=0" && rows[0] != "mask=1") return {};
        if (!configurePresetMask(preset, rows[0] == "mask=1")) return {};
    }
    QSet<QString> seen;
    QMap<QString, QString> edits;
    for (qsizetype i = 1; i < rows.size(); ++i) {
        if (rows[i].startsWith('@')) {
            const auto split = rows[i].indexOf('=');
            if (split < 2) return {};
            const auto name = rows[i].mid(1, split - 1);
            if (edits.contains(name)) return {};
            edits.insert(name, rows[i].mid(split + 1));
            continue;
        }
        const auto fields = rows[i].split('|');
        if (fields.size() != 5 || seen.contains(fields[0]) || !applyOption(*settings, fields)) return {};
        seen.insert(fields[0]);
    }
    if (!edits.isEmpty() && !applyBrushOptions(preset, edits)) return {};
    return preset;
}
} // namespace reverie::desktop
