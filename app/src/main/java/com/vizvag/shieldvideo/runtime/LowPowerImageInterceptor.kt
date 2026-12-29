package com.vizvag.shieldvideo.runtime

import coil.intercept.Interceptor
import coil.request.ImageResult
import coil.size.Dimension

/** Cap decoded artwork, not the video stream, on low-power devices. */
class LowPowerImageInterceptor(private val reduced: () -> Boolean) : Interceptor {
    override suspend fun intercept(chain: Interceptor.Chain): ImageResult {
        if (!reduced()) return chain.proceed(chain.request)
        val size = chain.request.sizeResolver.size()
        fun edge(value: Dimension): Int = (value as? Dimension.Pixels)?.px?.coerceAtMost(1024) ?: 1024
        return chain.withSize(coil.size.Size(edge(size.width), edge(size.height))).proceed(chain.request)
    }
}