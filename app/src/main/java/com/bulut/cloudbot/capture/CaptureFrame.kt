package com.bulut.cloudbot.capture

import android.graphics.Bitmap

enum class CaptureMode { WINDOW, DISPLAY }
enum class CaptureFailure { UNAVAILABLE, SESSION, BUSY, RATE_LIMIT, UNSAFE_WINDOW, SECURE, ANDROID_ERROR, GEOMETRY, MEMORY_LIMIT, STALE, TIMEOUT }

/** Borrowed for the duration of the callback only. Do not retain or persist the Bitmap. */
class CaptureFrame internal constructor(
    val bitmap: Bitmap, val geometry: CaptureGeometry, val mode: CaptureMode,
    val timestamp: Long
)
