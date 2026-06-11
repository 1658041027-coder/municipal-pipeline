package com.example.municipalpipeline.ui

import android.content.Context
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.amap.api.maps.AMap
import com.amap.api.maps.CameraUpdateFactory
import com.amap.api.maps.TextureMapView
import com.amap.api.maps.model.CameraPosition
import com.amap.api.maps.model.BitmapDescriptorFactory
import com.amap.api.maps.model.LatLng
import com.amap.api.maps.model.LatLngBounds
import com.amap.api.maps.model.Marker
import com.amap.api.maps.model.MarkerOptions
import com.amap.api.maps.model.Polygon
import com.amap.api.maps.model.PolygonOptions
import com.amap.api.maps.model.Polyline
import com.amap.api.maps.model.PolylineOptions
import com.amap.api.maps.model.Text
import com.amap.api.maps.model.TextOptions
import com.example.municipalpipeline.data.GcjBounds
import com.example.municipalpipeline.data.GeometryKind
import com.example.municipalpipeline.data.MapCoordinate
import com.example.municipalpipeline.data.PipelineDataStore
import com.example.municipalpipeline.data.PipelineFeature
import com.example.municipalpipeline.data.PipelineGeometry
import com.example.municipalpipeline.data.ViewportLoadResult
import com.example.municipalpipeline.map.MapDefaults
import com.example.municipalpipeline.map.MapLocationController

class PipelineMapView(context: Context) : FrameLayout(context) {
    private var amapView: TextureMapView? = null
    private var aMap: AMap? = null
    private var locationController: MapLocationController? = null
    var onLocateClick: (() -> Unit)? = null
    var onFeatureIdSelected: ((String) -> Unit)? = null
    var onViewportFeaturesChanged: ((ViewportLoadResult) -> Unit)? = null
    private val overlays = mutableListOf<FeatureOverlay>()
    private val overlayOwners = mutableMapOf<Any, String>()
    private var dataStore: PipelineDataStore? = null
    private var features: List<PipelineFeature> = emptyList()
    private var pinnedFeature: PipelineFeature? = null
    private var visibleLayers = GeometryKind.entries.toSet()
    private var geometryLayerBar: LinearLayout? = null
    private var mapLayerToggleButton: Button? = null
    private var selectedFeatureId: String? = null
    private var mapCreated = false
    private var mapLoaded = false
    private var pendingDataExtent: GcjBounds? = null
    private var pendingDefaultRegion = false
    private var mapDisplayMode = MapDisplayMode.SATELLITE
    private var viewportLoadGeneration = 0
    private val mainHandler = Handler(Looper.getMainLooper())
    private var viewportLoadRunnable: Runnable? = null

    fun onCreate(savedInstanceState: Bundle?) {
        if (mapCreated) return
        mapCreated = true

        try {
            amapView = TextureMapView(context).also { mapView ->
                addView(mapView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
                mapView.onCreate(savedInstanceState)
                aMap = mapView.map.apply {
                    uiSettings.isZoomControlsEnabled = true
                    uiSettings.isCompassEnabled = true
                    uiSettings.isScaleControlsEnabled = true
                    uiSettings.isRotateGesturesEnabled = true
                    uiSettings.isTiltGesturesEnabled = true
                    setOnMapLoadedListener {
                        mapLoaded = true
                        applyMapDisplayMode(this)
                        if (pendingDataExtent != null) {
                            moveToDataExtent(this, pendingDataExtent!!)
                            pendingDataExtent = null
                        } else {
                            moveToDefaultRegion(this)
                        }
                        pendingDefaultRegion = false
                        scheduleViewportLoad(immediate = true)
                    }
                    setOnCameraChangeListener(object : AMap.OnCameraChangeListener {
                        override fun onCameraChange(position: CameraPosition?) {
                            scheduleViewportLoad()
                        }

                        override fun onCameraChangeFinish(position: CameraPosition?) {
                            scheduleViewportLoad(immediate = true)
                        }
                    })
                    setupMapClickListeners(this)
                }
                locationController = MapLocationController(context).also { controller ->
                    controller.attach(mapView.map)
                }
                addMapLayerControls()
                addGeometryLayerControls()
                addLocateButton()
            }
        } catch (error: Throwable) {
            Log.e(TAG, "高德地图初始化失败", error)
            showMapError(error)
        }
    }

    fun onResume() {
        amapView?.onResume()
    }

    fun onPause() {
        locationController?.onPause()
        amapView?.onPause()
    }

    fun onDestroy() {
        viewportLoadRunnable?.let { mainHandler.removeCallbacks(it) }
        clearOverlays()
        locationController?.detach()
        locationController = null
        amapView?.onDestroy()
        amapView = null
        aMap = null
        mapCreated = false
        mapLoaded = false
    }

    fun locateToCurrentPosition(onResult: (success: Boolean, message: String) -> Unit) {
        locationController?.locateToCurrentPosition(onResult)
            ?: onResult(false, "地图未就绪")
    }

    fun onSaveInstanceState(outState: Bundle) {
        amapView?.onSaveInstanceState(outState)
    }

    fun attachDataStore(store: PipelineDataStore) {
        dataStore = store
    }

    fun refreshViewport() {
        scheduleViewportLoad(immediate = true)
    }

    fun moveToDefaultRegion() {
        val map = aMap
        if (map == null || !mapLoaded) {
            pendingDefaultRegion = true
            return
        }
        moveToDefaultRegion(map)
    }

    fun moveToDataExtent(bounds: GcjBounds) {
        val map = aMap
        if (map == null || !mapLoaded) {
            pendingDataExtent = bounds
            return
        }
        moveToDataExtent(map, bounds)
        scheduleViewportLoad(immediate = true)
    }

    fun selectFeature(featureId: String?, pinned: PipelineFeature? = null) {
        selectedFeatureId = featureId
        pinnedFeature = pinned
        scheduleViewportLoad(immediate = true)
    }

    private fun scheduleViewportLoad(immediate: Boolean = false) {
        if (!mapLoaded || dataStore == null) return
        viewportLoadRunnable?.let { mainHandler.removeCallbacks(it) }
        val runnable = Runnable { loadFeaturesInViewport() }
        viewportLoadRunnable = runnable
        if (immediate) {
            mainHandler.post(runnable)
        } else {
            mainHandler.postDelayed(runnable, VIEWPORT_LOAD_DEBOUNCE_MS)
        }
    }

    private fun loadFeaturesInViewport() {
        val map = aMap ?: return
        val store = dataStore ?: return
        val projection = map.projection ?: return
        val region = projection.visibleRegion ?: return
        val bounds = GcjBounds.fromCorners(
            listOf(region.farLeft, region.farRight, region.nearLeft, region.nearRight),
        ) ?: return

        val generation = ++viewportLoadGeneration
        Thread {
            val result = store.loadViewport(
                viewport = bounds,
                kinds = visibleLayers,
                pinnedFeature = pinnedFeature?.takeIf { it.id == selectedFeatureId },
            )
            mainHandler.post {
                if (generation != viewportLoadGeneration) return@post
                features = result.features
                runCatching { renderFeatures() }
                    .onFailure { error -> Log.e(TAG, "地图要素渲染失败", error) }
                onViewportFeaturesChanged?.invoke(result)
            }
        }.start()
    }

    private fun setupMapClickListeners(map: AMap) {
        map.setOnMarkerClickListener { marker ->
            overlayOwners[marker]?.let { onFeatureIdSelected?.invoke(it) }
            true
        }
        map.setOnPolylineClickListener { polyline ->
            overlayOwners[polyline]?.let { onFeatureIdSelected?.invoke(it) }
        }
    }

    private fun addGeometryLayerControls() {
        val bar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(8, 8, 8, 8)
            setBackgroundColor(Color.argb(170, 255, 255, 255))
        }
        geometryLayerBar = bar
        GeometryKind.entries.forEach { kind ->
            bar.addView(geometryLayerButton(kind))
        }
        addView(
            bar,
            LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                gravity = Gravity.TOP or Gravity.START
                topMargin = dp(12)
                marginStart = dp(12)
            },
        )
    }

    private fun geometryLayerButton(kind: GeometryKind): Button {
        return Button(context).apply {
            text = kind.displayName
            isAllCaps = false
            textSize = 13f
            minHeight = 0
            minimumHeight = 0
            setPadding(dp(14), dp(6), dp(14), dp(6))
            refreshGeometryLayerButton(this, kind)
            setOnClickListener { toggleGeometryLayer(kind) }
        }
    }

    private fun toggleGeometryLayer(kind: GeometryKind) {
        visibleLayers = if (visibleLayers.contains(kind)) {
            visibleLayers - kind
        } else {
            visibleLayers + kind
        }
        geometryLayerBar?.let { bar ->
            GeometryKind.entries.forEachIndexed { index, layerKind ->
                refreshGeometryLayerButton(bar.getChildAt(index) as Button, layerKind)
            }
        }
        scheduleViewportLoad(immediate = true)
    }

    private fun refreshGeometryLayerButton(button: Button, kind: GeometryKind) {
        val enabled = visibleLayers.contains(kind)
        button.alpha = if (enabled) 1f else 0.45f
        button.setBackgroundColor(
            if (enabled) Color.argb(230, 225, 241, 234) else Color.argb(120, 240, 240, 240),
        )
    }

    private fun addMapLayerControls() {
        val button = Button(context).apply {
            text = "卫星"
            isAllCaps = false
            textSize = 13f
            minHeight = 0
            minimumHeight = 0
            setPadding(dp(14), dp(6), dp(14), dp(6))
            setOnClickListener { toggleMapDisplayMode() }
        }
        mapLayerToggleButton = button
        refreshMapLayerToggleButton()
        addView(
            button,
            LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                gravity = Gravity.TOP or Gravity.END
                topMargin = dp(12)
                marginEnd = dp(12)
            },
        )
    }

    private fun addLocateButton() {
        addView(
            Button(context).apply {
                text = "定位"
                isAllCaps = false
                textSize = 14f
                minHeight = 0
                minimumHeight = 0
                setPadding(dp(18), dp(10), dp(18), dp(10))
                setBackgroundColor(Color.argb(220, 255, 255, 255))
                setOnClickListener { onLocateClick?.invoke() }
            },
            LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                gravity = Gravity.BOTTOM or Gravity.START
                bottomMargin = dp(24)
                marginStart = dp(12)
            },
        )
    }

    private fun toggleMapDisplayMode() {
        mapDisplayMode = when (mapDisplayMode) {
            MapDisplayMode.SATELLITE -> MapDisplayMode.NORMAL
            MapDisplayMode.NORMAL -> MapDisplayMode.SATELLITE
        }
        aMap?.let { applyMapDisplayMode(it) }
        refreshMapLayerToggleButton()
    }

    private fun refreshMapLayerToggleButton() {
        val satelliteOn = mapDisplayMode == MapDisplayMode.SATELLITE
        mapLayerToggleButton?.apply {
            text = "卫星"
            alpha = if (satelliteOn) 1f else 0.55f
            setBackgroundColor(
                if (satelliteOn) Color.argb(230, 225, 241, 234) else Color.argb(220, 255, 255, 255),
            )
        }
    }

    private fun applyMapDisplayMode(map: AMap) {
        when (mapDisplayMode) {
            MapDisplayMode.NORMAL -> map.mapType = AMap.MAP_TYPE_NORMAL
            MapDisplayMode.SATELLITE -> map.mapType = AMap.MAP_TYPE_SATELLITE
        }
        if (mapLoaded) {
            map.showMapText(true)
        }
    }

    private fun renderFeatures() {
        val map = aMap ?: return
        clearOverlays()

        val selected = features.firstOrNull { it.id == selectedFeatureId }
        val pointFeatures = features.filter {
            it.geometryKind == GeometryKind.POINT && it.id != selectedFeatureId
        }
        val otherFeatures = features.filter { it.geometryKind != GeometryKind.POINT }

        addPointMarkers(map, pointFeatures)
        otherFeatures.forEach { addFeatureOverlay(map, it) }
        selected?.let { addFeatureOverlay(map, it) }
    }

    /** 单点 Marker 过多会闪退，视野内最多绘制 [MAX_POINT_MARKERS] 个 */
    private fun addPointMarkers(map: AMap, pointFeatures: List<PipelineFeature>) {
        if (pointFeatures.isEmpty()) return
        val max = MAX_POINT_MARKERS
        val step = if (pointFeatures.size <= max) 1 else pointFeatures.size / max
        var drawn = 0
        pointFeatures.forEachIndexed { index, feature ->
            if (index % step != 0) return@forEachIndexed
            if (drawn >= max) return
            val coordinate = (feature.geometry as? PipelineGeometry.Point)?.coordinate ?: return@forEachIndexed
            addPoint(map, feature, coordinate, selected = false)
            drawn++
        }
    }

    private fun moveToDefaultRegion(map: AMap) {
        map.moveCamera(
            CameraUpdateFactory.newLatLngZoom(
                MapDefaults.WUHU_ZHUJIAQIAO_CENTER,
                MapDefaults.DEFAULT_ZOOM,
            ),
        )
    }

    private fun moveToDataExtent(map: AMap, bounds: GcjBounds) {
        val southwest = LatLng(bounds.minLatitude, bounds.minLongitude)
        val northeast = LatLng(bounds.maxLatitude, bounds.maxLongitude)
        try {
            map.moveCamera(
                CameraUpdateFactory.newLatLngBounds(
                    LatLngBounds(southwest, northeast),
                    120,
                ),
            )
        } catch (error: Throwable) {
            Log.w(TAG, "移动到数据范围失败", error)
            moveToDefaultRegion(map)
        }
    }

    private fun addFeatureOverlay(map: AMap, feature: PipelineFeature) {
        val selected = feature.id == selectedFeatureId
        when (val geometry = feature.geometry) {
            is PipelineGeometry.Point -> addPoint(map, feature, geometry.coordinate, selected)
            is PipelineGeometry.LineString -> addLine(map, feature, geometry.coordinates, selected)
            is PipelineGeometry.Polygon -> addPolygon(map, feature, geometry.rings, selected)
            is PipelineGeometry.MultiLineString -> geometry.lines.forEach { addLine(map, feature, it, selected) }
            is PipelineGeometry.MultiPolygon -> geometry.polygons.forEach { addPolygon(map, feature, it, selected) }
        }
        addFeatureLabel(map, feature, selected)
    }

    private fun addPoint(map: AMap, feature: PipelineFeature, coordinate: MapCoordinate, selected: Boolean) {
        val marker = map.addMarker(
            MarkerOptions()
                .position(coordinate.toLatLng())
                .title(feature.name)
                .snippet(feature.category)
                .zIndex(4f)
                .icon(
                    BitmapDescriptorFactory.defaultMarker(
                        if (selected) BitmapDescriptorFactory.HUE_ORANGE
                        else BitmapDescriptorFactory.HUE_AZURE,
                    ),
                ),
        )
        overlayOwners[marker] = feature.id
        if (selected) marker.showInfoWindow()
        overlays.add(FeatureOverlay.MarkerOverlay(marker))
    }

    private fun addLine(
        map: AMap,
        feature: PipelineFeature,
        coordinates: List<MapCoordinate>,
        selected: Boolean,
    ) {
        if (coordinates.size < 2) return
        val polyline = map.addPolyline(
            PolylineOptions()
                .addAll(coordinates.map { it.toLatLng() })
                .color(strokeColor(feature.geometryKind, selected))
                .width(if (selected) 12f else lineWidth(feature.geometryKind))
                .zIndex(2f),
        )
        overlayOwners[polyline] = feature.id
        overlays.add(FeatureOverlay.PolylineOverlay(polyline))
    }

    private fun addPolygon(
        map: AMap,
        feature: PipelineFeature,
        rings: List<List<MapCoordinate>>,
        selected: Boolean,
    ) {
        val outerRing = rings.firstOrNull()?.takeIf { it.size >= 3 } ?: return
        val polygon = map.addPolygon(
            PolygonOptions()
                .addAll(outerRing.map { it.toLatLng() })
                .strokeColor(strokeColor(feature.geometryKind, selected))
                .fillColor(fillColor(feature.geometryKind, selected))
                .strokeWidth(if (selected) 6f else 3f),
        )
        overlayOwners[polygon] = feature.id
        overlays.add(FeatureOverlay.PolygonOverlay(polygon))
    }

    private fun addFeatureLabel(map: AMap, feature: PipelineFeature, selected: Boolean) {
        if (!selected) return
        val anchor = feature.geometry.labelAnchor() ?: return
        val text = map.addText(
            TextOptions()
                .text(feature.name)
                .position(anchor.toLatLng())
                .fontSize(LABEL_FONT_SIZE)
                .fontColor(LABEL_TEXT_COLOR)
                .backgroundColor(LABEL_BG_COLOR)
                .zIndex(2f),
        )
        overlays.add(FeatureOverlay.TextOverlay(text))
    }

    private fun strokeColor(kind: GeometryKind, selected: Boolean): Int {
        if (selected) return SELECTED_STROKE_COLOR
        return when (kind) {
            GeometryKind.POINT -> POINT_COLOR
            GeometryKind.LINE -> LINE_COLOR
            GeometryKind.POLYGON -> POLYGON_STROKE_COLOR
        }
    }

    private fun fillColor(kind: GeometryKind, selected: Boolean): Int {
        if (selected) return SELECTED_FILL_COLOR
        return when (kind) {
            GeometryKind.POINT -> Color.argb(80, 66, 133, 244)
            GeometryKind.LINE -> Color.argb(40, 72, 210, 110)
            GeometryKind.POLYGON -> POLYGON_FILL_COLOR
        }
    }

    private fun lineWidth(kind: GeometryKind): Float {
        return when (kind) {
            GeometryKind.LINE -> 5f
            else -> 6f
        }
    }

    private fun clearOverlays() {
        overlays.forEach { it.remove() }
        overlays.clear()
        overlayOwners.clear()
    }

    private fun showMapError(error: Throwable) {
        removeAllViews()
        addView(TextView(context).apply {
            text = buildString {
                appendLine("高德地图初始化失败")
                appendLine(error::class.java.simpleName)
                appendLine(error.message ?: "无错误信息")
                appendLine()
                appendLine("请检查：")
                appendLine("1. 设备网络是否正常")
                appendLine("2. 高德控制台 Key 是否绑定本应用包名与签名 SHA1")
            }
            gravity = Gravity.CENTER
            setPadding(32, 32, 32, 32)
            setTextColor(Color.rgb(180, 40, 40))
            textSize = 15f
        }, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }

    private fun dp(value: Int): Int {
        return TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            resources.displayMetrics,
        ).toInt()
    }

    private fun MapCoordinate.toLatLng(): LatLng = LatLng(latitude, longitude)

    private fun PipelineGeometry.coordinates(): List<MapCoordinate> = when (this) {
        is PipelineGeometry.Point -> listOf(coordinate)
        is PipelineGeometry.LineString -> coordinates
        is PipelineGeometry.Polygon -> rings.flatten()
        is PipelineGeometry.MultiLineString -> lines.flatten()
        is PipelineGeometry.MultiPolygon -> polygons.flatten().flatten()
    }

    private fun PipelineGeometry.labelAnchor(): MapCoordinate? = when (this) {
        is PipelineGeometry.Point -> coordinate
        is PipelineGeometry.LineString -> coordinates.getOrNull(coordinates.size / 2)
        is PipelineGeometry.Polygon -> rings.firstOrNull()?.getOrNull(0)
        is PipelineGeometry.MultiLineString -> lines.firstOrNull()?.getOrNull(0)
        is PipelineGeometry.MultiPolygon -> polygons.firstOrNull()?.firstOrNull()?.getOrNull(0)
    }

    private enum class MapDisplayMode {
        NORMAL,
        SATELLITE,
    }

    private sealed interface FeatureOverlay {
        fun remove()

        class MarkerOverlay(private val marker: Marker) : FeatureOverlay {
            override fun remove() = marker.remove()
        }

        class PolylineOverlay(private val polyline: Polyline) : FeatureOverlay {
            override fun remove() = polyline.remove()
        }

        class PolygonOverlay(private val polygon: Polygon) : FeatureOverlay {
            override fun remove() = polygon.remove()
        }

        class TextOverlay(private val text: Text) : FeatureOverlay {
            override fun remove() = text.remove()
        }
    }

    private companion object {
        const val TAG = "PipelineMapView"
        const val VIEWPORT_LOAD_DEBOUNCE_MS = 350L
        const val MAX_POINT_MARKERS = 120
        const val DEFAULT_ZOOM = 16f
        const val LABEL_FONT_SIZE = 26
        val POINT_COLOR: Int = Color.argb(210, 66, 133, 244)
        val LINE_COLOR: Int = Color.rgb(0, 188, 212)
        val POLYGON_STROKE_COLOR: Int = Color.rgb(72, 210, 110)
        val POLYGON_FILL_COLOR: Int = Color.argb(72, 72, 210, 110)
        val SELECTED_STROKE_COLOR: Int = Color.rgb(255, 72, 72)
        val SELECTED_FILL_COLOR: Int = Color.argb(96, 255, 72, 72)
        val LABEL_TEXT_COLOR: Int = Color.rgb(30, 30, 30)
        val LABEL_BG_COLOR: Int = Color.argb(210, 255, 255, 255)
    }
}
