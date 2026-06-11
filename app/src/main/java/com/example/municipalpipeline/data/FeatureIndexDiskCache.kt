package com.example.municipalpipeline.data

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream

/**
 * 将建好的要素索引缓存到磁盘，二次启动可跳过 JSON 扫描。
 */
internal object FeatureIndexDiskCache {
    private const val MAGIC = 0x4D504958 // MPIX
    private const val VERSION = 1

    fun cacheFileFor(dataDir: File, sourceFileName: String): File {
        return File(dataDir, "$sourceFileName.mpix")
    }

    fun isCacheValid(sourceFile: File, cacheFile: File, geometryKind: GeometryKind): Boolean {
        if (!cacheFile.exists() || !sourceFile.exists()) return false
        return runCatching {
            DataInputStream(FileInputStream(cacheFile)).use { input ->
                if (input.readInt() != MAGIC) return false
                if (input.readInt() != VERSION) return false
                if (input.readInt() != geometryKind.ordinal) return false
                val cachedSize = input.readLong()
                val cachedModified = input.readLong()
                cachedSize == sourceFile.length() && cachedModified == sourceFile.lastModified()
            }
        }.getOrDefault(false)
    }

    fun load(
        sourceFileName: String,
        cacheFile: File,
        geometryKind: GeometryKind,
    ): List<FeatureIndexEntry>? {
        return runCatching {
            DataInputStream(FileInputStream(cacheFile)).use { input ->
                require(input.readInt() == MAGIC)
                require(input.readInt() == VERSION)
                require(input.readInt() == geometryKind.ordinal)
                input.readLong()
                input.readLong()
                val count = input.readInt()
                val entries = ArrayList<FeatureIndexEntry>(count)
                repeat(count) {
                    val fileOffset = input.readLong()
                    val sourceLine = input.readInt()
                    val bounds = GcjBounds(
                        minLongitude = input.readDouble(),
                        minLatitude = input.readDouble(),
                        maxLongitude = input.readDouble(),
                        maxLatitude = input.readDouble(),
                    )
                    val handleLength = input.readShort().toInt() and 0xFFFF
                    val handleBytes = ByteArray(handleLength)
                    input.readFully(handleBytes)
                    entries.add(
                        FeatureIndexEntry(
                            sourceFile = sourceFileName,
                            fileOffset = fileOffset,
                            sourceLine = sourceLine,
                            geometryKind = geometryKind,
                            entityHandle = String(handleBytes, Charsets.UTF_8),
                            bounds = bounds,
                        ),
                    )
                }
                entries
            }
        }.getOrNull()
    }

    fun save(
        sourceFile: File,
        cacheFile: File,
        geometryKind: GeometryKind,
        entries: List<FeatureIndexEntry>,
    ) {
        cacheFile.parentFile?.mkdirs()
        DataOutputStream(FileOutputStream(cacheFile)).use { output ->
            output.writeInt(MAGIC)
            output.writeInt(VERSION)
            output.writeInt(geometryKind.ordinal)
            output.writeLong(sourceFile.length())
            output.writeLong(sourceFile.lastModified())
            output.writeInt(entries.size)
            entries.forEach { entry ->
                output.writeLong(entry.fileOffset)
                output.writeInt(entry.sourceLine)
                output.writeDouble(entry.bounds.minLongitude)
                output.writeDouble(entry.bounds.minLatitude)
                output.writeDouble(entry.bounds.maxLongitude)
                output.writeDouble(entry.bounds.maxLatitude)
                val handleBytes = entry.entityHandle.toByteArray(Charsets.UTF_8)
                require(handleBytes.size <= Short.MAX_VALUE.toInt()) {
                    "EntityHandle too long: ${entry.entityHandle}"
                }
                output.writeShort(handleBytes.size)
                output.write(handleBytes)
            }
        }
    }
}
