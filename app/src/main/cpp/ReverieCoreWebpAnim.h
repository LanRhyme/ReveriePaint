/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

#ifndef REVERIE_CORE_WEBP_ANIM_H
#define REVERIE_CORE_WEBP_ANIM_H

#include <QByteArray>
#include <QtGlobal>

/**
 * 动画 WebP 编码会话 (vendored libwebp, BSD-3-Clause, 见 third_party/libwebp-src/COPYING)。
 * 单实例引擎假设: 全局唯一会话, 调用时序由 ViewModel 保证 (串行导出回调驱动)。
 */
namespace ReverieWebpAnim
{

/** 开始会话; lossless=true 走无损, 否则 quality 0..100; loopCount 0=无限, 1=不循环 (负数按1处理) */
bool start(int w, int h, bool lossless, int quality, int loopCount);

/** 追加一帧 RGBA8888 (stride 字节); 校验宽高与步长匹配会话尺寸; durationMs 为该帧显示时长; 失败/已取消返回 false */
bool addFrame(const quint8 *rgba, int width, int height, int stride, int durationMs);

/** 收尾并返回完整 WebP 文件字节; 失败返回空 QByteArray */
QByteArray finish();

/** 取消会话 (addFrame 立即返回 false) */
void cancel();

} // namespace ReverieWebpAnim

#endif // REVERIE_CORE_WEBP_ANIM_H