package com.example.municipalpipeline.data

import android.content.Context
import java.io.File
import java.io.RandomAccessFile
import kotlin.system.measureTimeMillis

class PipelineDataStore(private val context: Context) {
    private val dataDir = File(context.filesDir, DATA_DIR_NAME)
    private val localFiles = mutableMapOf<String, File>()
    private var spatialIndex: GeoJsonlSpatialIndex? = null
    private val indexMarkerFile: File
        get() = File(dataDir, INDEX_READY_MARKER)

    /** 空间索引更新后回调（面/线/点各阶段完成后），用于刷新地图视野加载 */
    var onSpatialIndexUpdated: ((GcjBounds?) -> Unit)? = null

    fun isIndexReady(): Boolean = spatialIndex != null

    fun indexedGeometryKinds(): Set<GeometryKind> {
        return spatialIndex?.indexedKinds() ?: emptySet()
    }

    /**
     * 分阶段建索引：先完成面即可浏览；点/线并行增量入库，边建边可查询。
     */
    fun prepareIndex(
        onProgress: IndexProgressListener? = null,
        onPolygonReady: IndexPartialReadyListener? = null,
    ): IndexBuildResult {
        dataDir.mkdirs()
        val allEntries = ArrayList<FeatureIndexEntry>(550_000)
        val stats = mutableListOf<PipelineFileStats>()
        var extent: GcjBounds? = null
        val indexLock = Any()

        val durationMs = measureTimeMillis {
            onProgress?.onProgress("正在准备本地数据文件…")
            DATASETS.forEach { dataset ->
                val localFile = ensureLocalFile(dataset.assetName, onProgress)
                localFiles[dataset.assetName] = localFile
            }

            val index = GeoJsonlSpatialIndex(extent)
            spatialIndex = index

            onProgress?.onProgress("正在索引面要素…")
            val polygonFile = localFiles.getValue(POLYGON_ASSET)
            val polygonBuilt = indexGeometryFile(
                file = polygonFile,
                geometryKind = GeometryKind.POLYGON,
                onProgress = onProgress,
                progressLabel = "面",
                expectedTotal = 100,
                batchSize = Int.MAX_VALUE,
                onBatch = null,
            )
            synchronized(indexLock) {
                allEntries.addAll(polygonBuilt.entries)
                stats.add(polygonBuilt.stats)
                extent = mergeExtent(extent, polygonBuilt.entries)
                index.dataExtent = extent
                index.addEntries(polygonBuilt.entries)
            }
            onPolygonReady?.onPolygonIndexReady(extent)

            val pointFile = localFiles.getValue(POINT_ASSET)
            val lineFile = localFiles.getValue(LINE_ASSET)
            val pointThread = Thread {
                indexGeometryFileParallel(
                    file = pointFile,
                    geometryKind = GeometryKind.POINT,
                    index = index,
                    indexLock = indexLock,
                    allEntries = allEntries,
                    stats = stats,
                    onProgress = onProgress,
                    progressLabel = "点",
                    expectedTotal = 246_000,
                    batchSize = INDEX_BATCH_SIZE,
                ) { batchExtent ->
                    synchronized(indexLock) {
                        extent = mergeExtent(extent, batchExtent)
                        index.dataExtent = extent
                    }
                    notifySpatialIndexUpdated(extent)
                }
            }
            val lineThread = Thread {
                indexGeometryFileParallel(
                    file = lineFile,
                    geometryKind = GeometryKind.LINE,
                    index = index,
                    indexLock = indexLock,
                    allEntries = allEntries,
                    stats = stats,
                    onProgress = onProgress,
                    progressLabel = "线",
                    expectedTotal = 293_000,
                    batchSize = INDEX_BATCH_SIZE,
                ) { batchExtent ->
                    synchronized(indexLock) {
                        extent = mergeExtent(extent, batchExtent)
                        index.dataExtent = extent
                    }
                    notifySpatialIndexUpdated(extent)
                }
            }

            onProgress?.onProgress("正在并行索引点/线要素（首批约 10 秒后可拖动地图查看）…")
            pointThread.start()
            lineThread.start()
            pointThread.join()
            lineThread.join()

            spatialIndex = index
            notifySpatialIndexUpdated(extent)
            indexMarkerFile.writeText(System.currentTimeMillis().toString())
        }

        return IndexBuildResult(
            fileStats = stats,
            totalIndexed = allEntries.size,
            dataExtent = extent,
            durationMs = durationMs,
        )
    }

    fun getDataExtent(): GcjBounds? = spatialIndex?.dataExtent

    fun loadViewport(
        viewport: GcjBounds,
        kinds: Set<GeometryKind>,
        pinnedFeature: PipelineFeature? = null,
    ): ViewportLoadResult {
        val index = spatialIndex ?: return ViewportLoadResult(emptyList(), 0, 0, emptySet())
        val indexed = index.indexedKinds()
        val pendingIndexKinds = kinds - indexed
        val queryKinds = kinds.intersect(indexed)
        if (queryKinds.isEmpty()) {
            return ViewportLoadResult(
                features = emptyList(),
                displayedCount = 0,
                totalInViewport = 0,
                truncatedKinds = emptySet(),
                pendingIndexKinds = pendingIndexKinds,
            )
        }
        val expanded = viewport.expand(VIEWPORT_PADDING_RATIO)
        val query = index.query(
            viewport = expanded,
            kinds = queryKinds,
            maxPerKind = VIEWPORT_LIMITS,
        )

        val loaded = mutableListOf<PipelineFeature>()
        val loadOrder = listOf(GeometryKind.POINT, GeometryKind.LINE, GeometryKind.POLYGON)
        loadOrder.forEach { kind ->
            query.entries.asSequence()
                .filter { it.geometryKind == kind }
                .forEach { entry ->
                    loadFeature(entry)?.let(loaded::add)
                }
        }

        val pinned = pinnedFeature?.takeIf { feature ->
            kinds.contains(feature.geometryKind) &&
                !loaded.any { it.id == feature.id }
        }
        if (pinned != null) {
            loaded.add(0, pinned)
        }

        return ViewportLoadResult(
            features = loaded,
            displayedCount = loaded.size,
            totalInViewport = query.totalInViewport,
            truncatedKinds = query.truncatedKinds,
            pendingIndexKinds = pendingIndexKinds,
        )
    }

    fun loadFeatureById(featureId: String): PipelineFeature? {
        val index = spatialIndex ?: return null
        val entry = index.findEntryById(featureId) ?: return null
        return loadFeature(entry)
    }

    private fun indexGeometryFileParallel(
        file: File,
        geometryKind: GeometryKind,
        index: GeoJsonlSpatialIndex,
        indexLock: Any,
        allEntries: ArrayList<FeatureIndexEntry>,
        stats: MutableList<PipelineFileStats>,
        onProgress: IndexProgressListener?,
        progressLabel: String,
        expectedTotal: Int,
        batchSize: Int,
        onBatchIndexed: (List<FeatureIndexEntry>) -> Unit,
    ) {
        val built = indexGeometryFile(
            file = file,
            geometryKind = geometryKind,
            onProgress = onProgress,
            progressLabel = progressLabel,
            expectedTotal = expectedTotal,
            batchSize = batchSize,
            onBatch = { batch ->
                synchronized(indexLock) {
                    allEntries.addAll(batch)
                    index.addEntries(batch)
                }
                onBatchIndexed(batch)
            },
        )
        synchronized(indexLock) {
            stats.add(built.stats)
        }
    }

    private fun indexGeometryFile(
        file: File,
        geometryKind: GeometryKind,
        onProgress: IndexProgressListener?,
        progressLabel: String,
        expectedTotal: Int,
        batchSize: Int,
        onBatch: ((List<FeatureIndexEntry>) -> Unit)?,
    ): FileIndexBuild {
        val cacheFile = FeatureIndexDiskCache.cacheFileFor(dataDir, file.name)
        if (FeatureIndexDiskCache.isCacheValid(file, cacheFile, geometryKind)) {
            onProgress?.onProgress("正在加载${progressLabel}索引缓存…")
            val cached = FeatureIndexDiskCache.load(file.name, cacheFile, geometryKind)
            if (cached != null) {
                onProgress?.onProgress("${progressLabel}索引缓存已加载（${cached.size} 条）")
                if (onBatch != null) {
                    cached.chunked(INDEX_BATCH_SIZE).forEach(onBatch)
                }
                return FileIndexBuild(
                    entries = cached,
                    stats = PipelineFileStats(
                        fileName = file.name,
                        geometryKind = geometryKind,
                        totalInFile = cached.size,
                        loadedCount = cached.size,
                        truncated = false,
                    ),
                )
            }
        }

        val built = buildFileIndex(
            file = file,
            geometryKind = geometryKind,
            batchSize = batchSize,
            onProgress = { lineNumber ->
                if (lineNumber % 10_000 == 0 || lineNumber == expectedTotal) {
                    val percent = ((lineNumber * 100.0) / expectedTotal).toInt().coerceIn(0, 99)
                    onProgress?.onProgress("正在索引${progressLabel}要素… $lineNumber 行（约 $percent%）")
                }
            },
            onBatch = onBatch,
        )
        FeatureIndexDiskCache.save(file, cacheFile, geometryKind, built.entries)
        onProgress?.onProgress("${progressLabel}索引完成（${built.entries.size} 条）")
        return built
    }

    private fun ensureLocalFile(assetName: String, onProgress: IndexProgressListener?): File {
        val target = File(dataDir, assetName)
        if (!target.exists()) {
            onProgress?.onProgress("正在复制 $assetName …")
            context.assets.open(assetName).use { input ->
                target.outputStream().use { output -> input.copyTo(output) }
            }
        }
        return target
    }

    private fun buildFileIndex(
        file: File,
        geometryKind: GeometryKind,
        batchSize: Int,
        onProgress: ((Int) -> Unit)? = null,
        onBatch: ((List<FeatureIndexEntry>) -> Unit)? = null,
    ): FileIndexBuild {
        val initialCapacity = when (geometryKind) {
            GeometryKind.POINT -> 260_000
            GeometryKind.LINE -> 300_000
            else -> 128
        }
        val entries = ArrayList<FeatureIndexEntry>(initialCapacity)
        val batch = ArrayList<FeatureIndexEntry>(batchSize.coerceAtMost(initialCapacity))
        var totalInFile = 0

        RandomAccessFile(file, "r").use { raf ->
            while (true) {
                val lineStart = raf.filePointer
                val rawLine = raf.readLine() ?: break
                if (rawLine.isNotBlank()) {
                    totalInFile++
                    onProgress?.invoke(totalInFile)
                    val line = normalizeLine(rawLine)
                    val meta = extractIndexMeta(line, "$geometryKind-$totalInFile", geometryKind)
                    if (meta != null) {
                        val entry = FeatureIndexEntry(
                            sourceFile = file.name,
                            fileOffset = lineStart,
                            sourceLine = totalInFile,
                            geometryKind = geometryKind,
                            entityHandle = meta.entityHandle,
                            bounds = meta.bounds,
                        )
                        entries.add(entry)
                        if (onBatch != null) {
                            batch.add(entry)
                            if (batch.size >= batchSize) {
                                onBatch.invoke(ArrayList(batch))
                                batch.clear()
                            }
                        }
                    }
                }
                if (raf.filePointer == lineStart) break
            }
        }

        if (onBatch != null && batch.isNotEmpty()) {
            onBatch.invoke(ArrayList(batch))
            batch.clear()
        }

        return FileIndexBuild(
            entries = entries,
            stats = PipelineFileStats(
                fileName = file.name,
                geometryKind = geometryKind,
                totalInFile = totalInFile,
                loadedCount = entries.size,
                truncated = false,
            ),
        )
    }

    private fun extractIndexMeta(
        line: String,
        fallbackId: String,
        geometryKind: GeometryKind,
    ): GeoJsonlFastBBoxExtractor.FeatureMeta? {
        val fast = GeoJsonlFastBBoxExtractor.extractFeatureMeta(line, fallbackId, geometryKind)
        if (fast != null) return fast
        return GeoJsonlBBoxExtractor.extractFeatureMeta(line, fallbackId, geometryKind)?.let {
            GeoJsonlFastBBoxExtractor.FeatureMeta(bounds = it.bounds, entityHandle = it.entityHandle)
        }
    }

    private fun mergeExtent(current: GcjBounds?, newEntries: Iterable<FeatureIndexEntry>): GcjBounds? {
        return newEntries.fold(current) { acc, entry -> GcjBounds.merge(acc, entry.bounds) }
    }

    private fun loadFeature(entry: FeatureIndexEntry): PipelineFeature? {
        val file = localFiles[entry.sourceFile] ?: File(dataDir, entry.sourceFile).takeIf { it.exists() }
        if (file == null || !file.exists()) return null
        val line = readLineAtOffset(file, entry.fileOffset) ?: return null
        return runCatching {
            GeoJsonlParser.parseFeature(
                line = line,
                sourceFile = entry.sourceFile,
                sourceLine = entry.sourceLine,
                geometryKind = entry.geometryKind,
            )
        }.getOrNull()
    }

    private fun notifySpatialIndexUpdated(extent: GcjBounds?) {
        onSpatialIndexUpdated?.invoke(extent)
    }

    private fun normalizeLine(raw: String): String {
        if (raw.all { it.code < 128 }) return raw
        return decodeLine(raw)
    }

    private fun decodeLine(raw: String): String {
        return String(raw.toByteArray(Charsets.ISO_8859_1), Charsets.UTF_8)
    }

    private fun readLineAtOffset(file: File, offset: Long): String? {
        return runCatching {
            RandomAccessFile(file, "r").use { raf ->
                raf.seek(offset)
                val raw = raf.readLine() ?: return null
                normalizeLine(raw)
            }
        }.getOrNull()
    }

    private data class FileIndexBuild(
        val entries: List<FeatureIndexEntry>,
        val stats: PipelineFileStats,
    )

    companion object {
        private const val DATA_DIR_NAME = "data"
        private const val INDEX_READY_MARKER = ".index_ready_fast_v3"
        private const val VIEWPORT_PADDING_RATIO = 0.12
        private const val INDEX_BATCH_SIZE = 20_000

        private const val POLYGON_ASSET = "zhujiaqiao_polygon.geojsonl"
        private const val LINE_ASSET = "zhujiaqiao_line.geojsonl"
        private const val POINT_ASSET = "zhujiaqiao_point.geojsonl"

        const val MAX_VIEWPORT_POINTS = 120
        const val MAX_VIEWPORT_LINES = 250
        const val MAX_VIEWPORT_POLYGONS = 100

        val VIEWPORT_LIMITS = mapOf(
            GeometryKind.POINT to MAX_VIEWPORT_POINTS,
            GeometryKind.LINE to MAX_VIEWPORT_LINES,
            GeometryKind.POLYGON to MAX_VIEWPORT_POLYGONS,
        )

        private val DATASETS = listOf(
            DatasetConfig(POLYGON_ASSET, GeometryKind.POLYGON),
            DatasetConfig(LINE_ASSET, GeometryKind.LINE),
            DatasetConfig(POINT_ASSET, GeometryKind.POINT),
        )
    }

    private data class DatasetConfig(
        val assetName: String,
        val geometryKind: GeometryKind,
    )
}
