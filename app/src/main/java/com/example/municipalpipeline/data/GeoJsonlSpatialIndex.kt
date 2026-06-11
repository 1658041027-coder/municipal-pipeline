package com.example.municipalpipeline.data

class GeoJsonlSpatialIndex(
    var dataExtent: GcjBounds?,
) {
    private val entries = ArrayList<FeatureIndexEntry>(256)
    private val grids: Map<GeometryKind, HashMap<Long, MutableList<Int>>> =
        GeometryKind.entries.associateWith { HashMap() }
    private val indexedKinds = mutableSetOf<GeometryKind>()

    val entryCount: Int
        get() = entries.size

    fun indexedKinds(): Set<GeometryKind> = indexedKinds.toSet()

    fun findEntryById(featureId: String): FeatureIndexEntry? {
        return entries.firstOrNull { "${it.sourceFile}:${it.entityHandle}" == featureId }
    }

    fun addEntries(newEntries: List<FeatureIndexEntry>) {
        if (newEntries.isEmpty()) return
        newEntries.forEach { indexedKinds.add(it.geometryKind) }
        val startIndex = entries.size
        entries.addAll(newEntries)
        newEntries.forEachIndexed { offset, entry ->
            val index = startIndex + offset
            val grid = grids.getValue(entry.geometryKind)
            cellsForBounds(entry.bounds, cellSizeFor(entry.geometryKind)).forEach { key ->
                grid.getOrPut(key) { mutableListOf() }.add(index)
            }
        }
    }

    fun query(
        viewport: GcjBounds,
        kinds: Set<GeometryKind>,
        maxPerKind: Map<GeometryKind, Int>,
    ): QueryResult {
        val matched = mutableListOf<FeatureIndexEntry>()
        val truncatedKinds = mutableSetOf<GeometryKind>()
        var totalInViewport = 0

        kinds.forEach { kind ->
            val grid = grids[kind] ?: return@forEach
            val limit = maxPerKind[kind] ?: Int.MAX_VALUE
            var matchedCount = 0
            var kindTotal = 0
            val seen = HashSet<Int>(limit.coerceAtLeast(16))

            val cells = cellsForBounds(viewport, cellSizeFor(kind))
            cellLoop@ for (key in cells) {
                val bucket = grid[key] ?: continue
                for (index in bucket) {
                    if (!seen.add(index)) continue
                    val entry = entries[index]
                    if (!entry.bounds.intersects(viewport)) continue

                    kindTotal++
                    if (matchedCount < limit) {
                        matched.add(entry)
                        matchedCount++
                    } else {
                        truncatedKinds.add(kind)
                        if (kindTotal > limit + 50) break@cellLoop
                    }
                }
            }
            totalInViewport += kindTotal.coerceAtMost(limit + 1000)
        }

        return QueryResult(
            entries = matched,
            truncatedKinds = truncatedKinds,
            totalInViewport = totalInViewport,
        )
    }

    data class QueryResult(
        val entries: List<FeatureIndexEntry>,
        val truncatedKinds: Set<GeometryKind>,
        val totalInViewport: Int,
    )

    private fun cellsForBounds(bounds: GcjBounds, cellSize: Double): Set<Long> {
        val minCellX = cellCoordinate(bounds.minLongitude, cellSize)
        val maxCellX = cellCoordinate(bounds.maxLongitude, cellSize)
        val minCellY = cellCoordinate(bounds.minLatitude, cellSize)
        val maxCellY = cellCoordinate(bounds.maxLatitude, cellSize)
        val width = (maxCellX - minCellX).toLong() + 1
        val height = (maxCellY - minCellY).toLong() + 1
        if (width <= 0 || height <= 0) {
            return setOf(packCell(minCellX, minCellY))
        }
        val cellCount = width * height
        if (cellCount > MAX_CELLS_PER_QUERY) {
            val scale = kotlin.math.ceil(
                kotlin.math.sqrt(cellCount.toDouble() / MAX_CELLS_PER_QUERY),
            ).toInt().coerceAtLeast(2)
            val coarseSize = cellSize * scale
            val coarseMinX = cellCoordinate(bounds.minLongitude, coarseSize)
            val coarseMaxX = cellCoordinate(bounds.maxLongitude, coarseSize)
            val coarseMinY = cellCoordinate(bounds.minLatitude, coarseSize)
            val coarseMaxY = cellCoordinate(bounds.maxLatitude, coarseSize)
            val cells = HashSet<Long>((MAX_CELLS_PER_QUERY * 2).toInt())
            for (cx in coarseMinX..coarseMaxX) {
                for (cy in coarseMinY..coarseMaxY) {
                    val fineMinX = cx * scale
                    val fineMaxX = (cx + 1) * scale - 1
                    val fineMinY = cy * scale
                    val fineMaxY = (cy + 1) * scale - 1
                    for (fx in fineMinX..fineMaxX) {
                        for (fy in fineMinY..fineMaxY) {
                            cells.add(packCell(fx, fy))
                        }
                    }
                }
            }
            return cells
        }
        val cells = HashSet<Long>(cellCount.toInt())
        for (x in minCellX..maxCellX) {
            for (y in minCellY..maxCellY) {
                cells.add(packCell(x, y))
            }
        }
        return cells
    }

    private fun cellCoordinate(value: Double, cellSize: Double): Int {
        return kotlin.math.floor(value / cellSize).toInt()
    }

    private fun packCell(x: Int, y: Int): Long {
        return (x.toLong() shl 32) or (y.toLong() and 0xffffffffL)
    }

    private fun cellSizeFor(kind: GeometryKind): Double {
        return when (kind) {
            GeometryKind.POINT -> POINT_CELL_SIZE
            GeometryKind.LINE -> LINE_CELL_SIZE
            GeometryKind.POLYGON -> POLYGON_CELL_SIZE
        }
    }

    companion object {
        private const val POINT_CELL_SIZE = 0.0008
        private const val LINE_CELL_SIZE = 0.0012
        private const val POLYGON_CELL_SIZE = 0.0015
        private const val MAX_CELLS_PER_QUERY = 8_000L
    }
}
