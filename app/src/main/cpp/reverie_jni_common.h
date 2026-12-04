/*
 * Shared JNI helpers for the ReverieCoreBridge native functions.
 *
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
#ifndef REVERIE_JNI_COMMON_H
#define REVERIE_JNI_COMMON_H

#include <jni.h>

#include <QString>

#include <string>

class ReverieCore;

// The single core instance + Qt app (defined in reverie_jni_core.cpp)
ReverieCore *core();

/** jstring → UTF-8 std::string（走 UTF-16，避免 modified UTF-8 弄坏补充平面字符） */
inline std::string reverieJstringToStd(JNIEnv *env, jstring s)
{
    if (!s) return std::string();
    const jsize len = env->GetStringLength(s);
    if (len <= 0) return std::string();
    const jchar *chars = env->GetStringChars(s, nullptr);
    if (!chars) return std::string();
    const QString q = QString::fromUtf16(reinterpret_cast<const char16_t *>(chars), static_cast<int>(len));
    env->ReleaseStringChars(s, chars);
    const QByteArray utf8 = q.toUtf8();
    return std::string(utf8.constData(), static_cast<size_t>(utf8.size()));
}

/** UTF-8 std::string → jstring（NewStringUTF 期望 modified UTF-8，必须改走 NewString） */
inline jstring reverieStdToJstring(JNIEnv *env, const std::string &s)
{
    const QString q = QString::fromUtf8(s.data(), static_cast<int>(s.size()));
    if (q.isEmpty()) return env->NewString(reinterpret_cast<const jchar *>(u""), 0);
    return env->NewString(reinterpret_cast<const jchar *>(q.utf16()), static_cast<jsize>(q.size()));
}

/**
 * 同 reverieJstringToStd，但区分"未提供"与"取字符失败"：
 * null jstring 返回 true（按未提供处理），GetStringChars 失败（OOM）返回 false。
 * 原先靠 `if (!chars) return` / `nullptr` 保留旧值的调用点用它保持语义。
 */
inline bool reverieJstringToStdChecked(JNIEnv *env, jstring s, std::string &out)
{
    out.clear();
    if (!s) return true;
    const jsize len = env->GetStringLength(s);
    if (len <= 0) return true;
    const jchar *chars = env->GetStringChars(s, nullptr);
    if (!chars) return false;
    const QString q = QString::fromUtf16(reinterpret_cast<const char16_t *>(chars), static_cast<int>(len));
    env->ReleaseStringChars(s, chars);
    const QByteArray utf8 = q.toUtf8();
    out.assign(utf8.constData(), static_cast<size_t>(utf8.size()));
    return true;
}

/** QString → jstring */
inline jstring reverieQStringToJstring(JNIEnv *env, const QString &q)
{
    if (q.isEmpty()) return env->NewString(reinterpret_cast<const jchar *>(u""), 0);
    return env->NewString(reinterpret_cast<const jchar *>(q.utf16()), static_cast<jsize>(q.size()));
}

#endif // REVERIE_JNI_COMMON_H
