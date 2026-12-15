package com.woka.waserver.runtime

import android.content.Context
import android.content.res.AssetManager
import com.woka.waserver.BuildConfig
import java.io.File
import java.io.FileOutputStream

object AssetExtractor {
    private const val ASSET_ROOT = "nodejs-server"
    private const val MANIFEST_FILE = "asset-manifest.txt"
    private const val VERSION_STAMP_FILE = ".extracted_version"

    fun getServerDir(context: Context): File = File(context.filesDir, ASSET_ROOT)

    fun getAuthDir(context: Context): File = File(context.filesDir, "auth_info")

    private val extractLock = Any()

    fun extractIfNeeded(
        context: Context,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
        onLog: (String) -> Unit = {}
    ): File = synchronized(extractLock) {
        val targetDir = getServerDir(context)
        val versionStamp = "${BuildConfig.VERSION_CODE}:${BuildConfig.VERSION_NAME}"
        val stampFile = File(targetDir, VERSION_STAMP_FILE)
        val serverJs = File(targetDir, "server.js")
        val expressPkg = File(targetDir, "node_modules/express/package.json")

        val isUpToDate = stampFile.exists() &&
            stampFile.readText().trim() == versionStamp &&
            serverJs.exists() &&
            expressPkg.exists()

        if (isUpToDate) {
            onLog("Aset Node.js sudah siap (v${BuildConfig.VERSION_NAME}).")
            return@synchronized targetDir
        }

        onLog("Mengekstrak aset Node.js ke storage internal (v${BuildConfig.VERSION_NAME})...")
        // Bersihkan folder nodejs-server lama saja; filesDir/auth_info tetap aman!
        if (targetDir.exists()) {
            targetDir.deleteRecursively()
        }
        targetDir.mkdirs()

        val assetManager = context.assets
        val manifestLines = readManifest(assetManager)

        if (manifestLines != null && manifestLines.isNotEmpty()) {
            val total = manifestLines.size
            manifestLines.forEachIndexed { index, relativePath ->
                copySingleAsset(assetManager, "$ASSET_ROOT/$relativePath", File(targetDir, relativePath))
                if (index == 0 || (index + 1) % 50 == 0 || index + 1 == total) {
                    onProgress(index + 1, total)
                }
            }
            onLog("Ekstraksi selesai ($total file).")
        } else {
            var count = 0
            copyRecursive(assetManager, ASSET_ROOT, targetDir) {
                count++
                if (count % 50 == 0) onProgress(count, 0)
            }
            onProgress(count, count)
            onLog("Ekstraksi rekursif selesai ($count file).")
        }

        // Pastikan folder auth_info juga tersedia dengan izin privat
        getAuthDir(context).mkdirs()
        stampFile.writeText(versionStamp)
        targetDir
    }

    private fun readManifest(assetManager: AssetManager): List<String>? {
        return try {
            assetManager.open("$ASSET_ROOT/$MANIFEST_FILE").bufferedReader().useLines { lines ->
                lines.map { it.trim() }.filter { it.isNotEmpty() }.toList()
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun copyRecursive(
        assetManager: AssetManager,
        assetPath: String,
        outPath: File,
        onFileCopied: () -> Unit
    ) {
        val children = assetManager.list(assetPath)
        if (children != null && children.isNotEmpty()) {
            outPath.mkdirs()
            for (child in children) {
                if (child == MANIFEST_FILE) continue
                copyRecursive(assetManager, "$assetPath/$child", File(outPath, child), onFileCopied)
            }
        } else {
            copySingleAsset(assetManager, assetPath, outPath)
            onFileCopied()
        }
    }

    private fun copySingleAsset(assetManager: AssetManager, assetPath: String, outFile: File) {
        outFile.parentFile?.mkdirs()
        assetManager.open(assetPath).use { input ->
            FileOutputStream(outFile).use { output ->
                input.copyTo(output, bufferSize = 16 * 1024)
            }
        }
    }
}
