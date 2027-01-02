// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

/** 只按稳定的设备信息选择缺省值。瞬时可用内存与省电开关不应改变用户的绘画设置。 */
data class DeviceMemoryProfile(val totalMemoryMb: Long, val isLowRamDevice: Boolean) {
    // 部分 4 GB 设备也开启了 largeHeap，且系统不会标记为 low RAM。读不到总量时保留常规默认值。
    val constrained = isLowRamDevice || totalMemoryMb in 1L..4096L

    val defaultRenderSchedule = if (constrained) RenderScheduleMode.BALANCED else RenderScheduleMode.DEFAULT

    val brushCacheMb = when {
        constrained -> 32
        totalMemoryMb <= 0L -> 48
        totalMemoryMb <= 4608L -> 32
        totalMemoryMb <= 8704L -> 48
        else -> 64
    }
}
