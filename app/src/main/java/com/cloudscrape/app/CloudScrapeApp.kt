package com.cloudscrape.app

import android.app.Application
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import coil.memory.MemoryCache

/**
 * 统一配置 Coil 图片加载管线：
 * - RGB_565 降低海报与背景墙位图内存占用约 50%
 * - 20% 堆内存上限 + 48 MiB 持久化磁盘缓存，二次浏览海报瞬时命中
 * - 忽略冗余缓存头重校验，减少滚动时的网络往返
 */
class CloudScrapeApp : Application(), ImageLoaderFactory {
    override fun newImageLoader(): ImageLoader = ImageLoader.Builder(this)
        .memoryCache {
            MemoryCache.Builder(this)
                .maxSizePercent(0.20)
                .build()
        }
        .diskCache {
            DiskCache.Builder()
                .directory(cacheDir.resolve("tmdb_images"))
                .maxSizeBytes(48L * 1024 * 1024)
                .build()
        }
        .allowRgb565(true)
        .crossfade(160)
        .respectCacheHeaders(false)
        .build()
}
