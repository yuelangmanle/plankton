package com.plankton.one102.data.cache

import android.content.Context
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * 自动清理超过 24 小时的临时导出、备份分享和图片识别缓存文件，
 * 避免敏感实验数据长期滞留缓存目录并控制存储占用。
 */
object TempCacheCleaner {
    private val MAX_AGE_MS = TimeUnit.HOURS.toMillis(24)
    private val TARGET_DIRS = listOf("exports", "backups", "image_import")

    fun cleanupStaleFiles(context: Context, nowMs: Long = System.currentTimeMillis()): Int {
        val cacheRoot = context.cacheDir ?: return 0
        var removed = 0
        for (dirName in TARGET_DIRS) {
            val dir = File(cacheRoot, dirName)
            if (!dir.exists() || !dir.isDirectory) continue
            val children = dir.listFiles() ?: continue
            for (file in children) {
                if (!file.isFile) continue
                val age = nowMs - file.lastModified()
                if (age > MAX_AGE_MS && runCatching { file.delete() }.getOrDefault(false)) {
                    removed += 1
                }
            }
        }
        return removed
    }
}
