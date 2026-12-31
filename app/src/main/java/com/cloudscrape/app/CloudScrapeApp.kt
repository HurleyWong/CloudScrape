package com.cloudscrape.app

import android.app.Application
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import coil.memory.MemoryCache
import coil.size.Precision
import com.cloudscrape.app.data.http
import java.util.concurrent.TimeUnit

/**
 * 统一配置 Coil 图片加载管线：
 * - 复用全局 OkHttp 连接池与线程调度器，避免重复创建线程池和 TLS 连接
 * - RGB_565 + Precision.INEXACT 降低海报与背景墙位图内存占用约 50%
 * - 20% 堆内存上限 + 48 MiB 持久化磁盘缓存，二次浏览海报瞬时命中
 */
class CloudScrapeApp : Application(), ImageLoaderFactory {
    override fun newImageLoader(): ImageLoader = ImageLoader.Builder(this)
        .okHttpClient {
            http.newBuilder()
                .followRedirects(true)
                .followSslRedirects(true)
                .retryOnConnectionFailure(true)
                .callTimeout(25, TimeUnit.SECONDS)
                .build()
        }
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
        .precision(Precision.INEXACT)
        .crossfade(140)
        .respectCacheHeaders(false)
        .build()
}
