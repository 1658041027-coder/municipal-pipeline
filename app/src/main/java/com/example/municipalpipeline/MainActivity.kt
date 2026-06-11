package com.example.municipalpipeline

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.example.municipalpipeline.data.GeometryKind
import com.example.municipalpipeline.data.IndexBuildResult
import com.example.municipalpipeline.data.PipelineDataStore
import com.example.municipalpipeline.data.PipelineFeature
import com.example.municipalpipeline.data.PipelineGeometry
import com.example.municipalpipeline.data.ViewportLoadResult
import com.example.municipalpipeline.map.MapDefaults
import com.example.municipalpipeline.ui.PipelineFeatureAdapter
import com.example.municipalpipeline.ui.PipelineMapView

class MainActivity : Activity() {
    private lateinit var detailView: TextView
    private lateinit var editButton: Button
    private lateinit var deleteButton: Button
    private lateinit var adapter: PipelineFeatureAdapter
    private lateinit var mapView: PipelineMapView
    private lateinit var dataStore: PipelineDataStore
    private val features = mutableListOf<PipelineFeature>()
    private var selectedFeature: PipelineFeature? = null
    private var indexResult: IndexBuildResult? = null
    private var lastViewportSummary: String = ""
    private var lastEmptyDetailHint: String = "暂无管线要素"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        adapter = PipelineFeatureAdapter(::selectFeature)

        detailView = TextView(this).apply {
            setPadding(32, 28, 32, 28)
            textSize = 15f
            setTextColor(Color.rgb(35, 43, 40))
        }

        editButton = actionButton("编辑").apply {
            setOnClickListener { selectedFeature?.let(::showEditDialog) }
        }
        deleteButton = actionButton("删除").apply {
            setOnClickListener { selectedFeature?.let(::confirmDelete) }
        }
        mapView = PipelineMapView(this)

        val list = RecyclerView(this).apply {
            layoutManager = LinearLayoutManager(this@MainActivity)
            this.adapter = this@MainActivity.adapter
        }

        val actionBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(24, 20, 24, 4)
            addView(editButton, LinearLayout.LayoutParams(
                0,
                LinearLayout.LayoutParams.WRAP_CONTENT,
                1f,
            ))
            addView(deleteButton, LinearLayout.LayoutParams(
                0,
                LinearLayout.LayoutParams.WRAP_CONTENT,
                1f,
            ).apply { marginStart = 16 })
        }

        val detailPane = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(list, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f,
            ))
            addView(separator(false))
            addView(actionBar)
            addView(detailView, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ))
        }

        val wideLayout = isWideLayout()
        val content = LinearLayout(this).apply {
            orientation = if (wideLayout) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
            addView(mapView, LinearLayout.LayoutParams(
                if (wideLayout) 0 else LinearLayout.LayoutParams.MATCH_PARENT,
                if (wideLayout) LinearLayout.LayoutParams.MATCH_PARENT else 0,
                1.4f,
            ))
            addView(separator(wideLayout))
            addView(detailPane, LinearLayout.LayoutParams(
                if (wideLayout) 0 else LinearLayout.LayoutParams.MATCH_PARENT,
                if (wideLayout) LinearLayout.LayoutParams.MATCH_PARENT else 0,
                1f,
            ))
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.rgb(247, 250, 248))
            addView(header())
            addView(content, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f,
            ))
        }

        setContentView(root)
        mapView.onCreate(savedInstanceState)
        mapView.moveToDefaultRegion()
        mapView.onLocateClick = ::requestLocateToCurrentPosition
        mapView.onFeatureIdSelected = ::selectFeatureById
        mapView.onViewportFeaturesChanged = ::onViewportFeaturesChanged
        syncViews(null)
        detailView.text = "地图已定位到芜湖朱家桥，正在准备管线数据…"
        prepareDataStoreAsync()
    }

    private fun requestLocateToCurrentPosition() {
        if (hasLocationPermission()) {
            startLocate()
        } else {
            requestPermissions(LOCATION_PERMISSIONS, REQUEST_LOCATION_PERMISSION)
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray,
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != REQUEST_LOCATION_PERMISSION) return
        if (grantResults.any { it == PackageManager.PERMISSION_GRANTED }) {
            startLocate()
        } else {
            Toast.makeText(this, "需要定位权限才能定位到当前位置", Toast.LENGTH_SHORT).show()
        }
    }

    private fun hasLocationPermission(): Boolean {
        return LOCATION_PERMISSIONS.any {
            checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED
        }
    }

    private fun startLocate() {
        mapView.locateToCurrentPosition { success, message ->
            if (!success) {
                Toast.makeText(
                    this,
                    message.ifBlank { "定位失败，请检查 GPS 或网络" },
                    Toast.LENGTH_LONG,
                ).show()
            }
        }
    }

    private fun prepareDataStoreAsync() {
        Thread {
            val store = PipelineDataStore(this)
            dataStore = store
            store.onSpatialIndexUpdated = {
                runOnUiThread {
                    if (::mapView.isInitialized) {
                        mapView.refreshViewport()
                        val kinds = store.indexedGeometryKinds()
                        val kindHint = when {
                            kinds.containsAll(GeometryKind.entries) -> "点/线/面"
                            kinds.contains(GeometryKind.POINT) -> "面/点"
                            kinds.contains(GeometryKind.LINE) -> "面/线"
                            else -> "面"
                        }
                        if (features.isEmpty()) {
                            detailView.text = "索引已更新（$kindHint），拖动地图加载当前视野要素"
                        }
                    }
                }
            }
            var partialAttached = false
            val result = runCatching {
                store.prepareIndex(
                    onProgress = { message ->
                        runOnUiThread { detailView.text = message }
                    },
                    onPolygonReady = { extent ->
                        runOnUiThread {
                            if (partialAttached) return@runOnUiThread
                            partialAttached = true
                            mapView.attachDataStore(store)
                            mapView.moveToDataExtent(extent ?: MapDefaults.WUHU_REGION_BOUNDS)
                            detailView.text = "面要素已可浏览；点/线正在并行建索引，约 10 秒后可拖动地图查看"
                        }
                    },
                )
            }
            runOnUiThread {
                result.onSuccess { builtIndex ->
                    indexResult = builtIndex
                    if (!partialAttached) {
                        mapView.attachDataStore(dataStore)
                    }
                    Toast.makeText(this, builtIndex.summaryText(), Toast.LENGTH_LONG).show()
                    builtIndex.dataExtent?.let { mapView.moveToDataExtent(it) }
                    mapView.refreshViewport()
                    if (features.isEmpty()) {
                        detailView.text = "索引完成，拖动地图即可加载当前视野内的点、线、面"
                    }
                }.onFailure { error ->
                    syncViews(null)
                    detailView.text = buildString {
                        appendLine("数据索引失败")
                        appendLine(error::class.java.simpleName)
                        appendLine(error.message ?: "无错误信息")
                    }
                }
            }
        }.start()
    }

    private fun onViewportFeaturesChanged(result: ViewportLoadResult) {
        features.clear()
        features.addAll(result.features)
        lastViewportSummary = result.summaryText()
        lastEmptyDetailHint = result.emptyDetailHint()
        val keepSelection = selectedFeature?.takeIf { feature ->
            result.features.any { it.id == feature.id }
        }
        syncViews(keepSelection ?: features.firstOrNull())
        if (result.truncatedKinds.isNotEmpty()) {
            Toast.makeText(this, result.summaryText(), Toast.LENGTH_SHORT).show()
        }
    }

    override fun onResume() {
        super.onResume()
        mapView.onResume()
    }

    override fun onPause() {
        mapView.onPause()
        super.onPause()
    }

    override fun onDestroy() {
        mapView.onDestroy()
        super.onDestroy()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        mapView.onSaveInstanceState(outState)
    }

    private lateinit var headerView: TextView

    private fun header(): TextView {
        return TextView(this).apply {
            headerView = this
            updateHeaderTitle()
            gravity = Gravity.CENTER_VERTICAL
            setPadding(32, 0, 32, 0)
            textSize = 20f
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.rgb(27, 127, 92))
        }.also { view ->
            view.layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                72,
            )
        }
    }

    private fun actionButton(label: String): Button {
        return Button(this).apply {
            text = label
            isAllCaps = false
        }
    }

    private fun separator(wideLayout: Boolean): View {
        return View(this).apply {
            setBackgroundColor(Color.rgb(220, 228, 224))
        }.also { view ->
            view.layoutParams = LinearLayout.LayoutParams(
                if (wideLayout) 1 else LinearLayout.LayoutParams.MATCH_PARENT,
                if (wideLayout) LinearLayout.LayoutParams.MATCH_PARENT else 1,
            )
        }
    }

    private fun isWideLayout(): Boolean {
        return resources.configuration.screenWidthDp >= 700
    }

    private fun selectFeature(feature: PipelineFeature) {
        selectedFeature = feature
        adapter.selectFeature(feature.id)
        mapView.selectFeature(feature.id, pinned = feature)
        showFeatureDetail(feature)
        setActionEnabled(true)
    }

    private fun selectFeatureById(featureId: String) {
        features.firstOrNull { it.id == featureId }?.let(::selectFeature)
            ?: run {
                if (::dataStore.isInitialized) {
                    dataStore.loadFeatureById(featureId)?.let(::selectFeature)
                }
            }
    }

    private fun updateHeaderTitle() {
        if (::headerView.isInitialized) {
            val indexed = indexResult?.totalIndexed
            headerView.text = if (indexed != null) {
                "市政管线 GIS  视野内 ${features.size} / 共 $indexed"
            } else {
                "市政管线 GIS  ${features.size} 个要素"
            }
        }
    }

    private fun syncViews(nextSelection: PipelineFeature?) {
        selectedFeature = nextSelection
        updateHeaderTitle()
        adapter.submitList(features)
        adapter.selectFeature(nextSelection?.id)
        mapView.selectFeature(nextSelection?.id, pinned = nextSelection)
        setActionEnabled(nextSelection != null)
        if (nextSelection == null) {
            detailView.text = lastEmptyDetailHint
        } else {
            showFeatureDetail(nextSelection)
        }
    }

    private fun setActionEnabled(enabled: Boolean) {
        editButton.isEnabled = enabled
        deleteButton.isEnabled = enabled
    }

    private fun showFeatureDetail(feature: PipelineFeature) {
        detailView.text = buildString {
            appendLine(feature.name)
            appendLine("图层: ${feature.geometryKind.displayName} · ${feature.category}")
            appendLine("来源: ${feature.sourceFile}  第 ${feature.sourceLine} 行")
            appendLine("几何: ${feature.geometry.displayName()}")
            appendLine("坐标: ${feature.geometry.coordinateSummary()}")
            appendLine()
            feature.properties.forEach { (key, value) ->
                appendLine("$key: $value")
            }
        }
    }

    private fun showEditDialog(feature: PipelineFeature) {
        val nameInput = editText(feature.name)
        val categoryInput = editText(feature.category)
        val propertiesInput = editText(feature.properties.entries.joinToString("\n") { "${it.key}=${it.value}" }).apply {
            minLines = 4
            gravity = Gravity.TOP
        }

        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 12, 48, 0)
            addView(fieldLabel("名称"))
            addView(nameInput)
            addView(fieldLabel("类型"))
            addView(categoryInput)
            addView(fieldLabel("属性 key=value，每行一条"))
            addView(propertiesInput)
        }

        AlertDialog.Builder(this)
            .setTitle("编辑要素")
            .setView(form)
            .setNegativeButton("取消", null)
            .setPositiveButton("保存", null)
            .create()
            .apply {
                setOnShowListener {
                    getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                        val nextFeature = feature.copy(
                            name = nameInput.text.toString().trim(),
                            category = categoryInput.text.toString().trim(),
                            properties = parseProperties(propertiesInput.text.toString()),
                        )
                        if (nextFeature.name.isBlank() || nextFeature.category.isBlank()) {
                            Toast.makeText(this@MainActivity, "名称和类型不能为空", Toast.LENGTH_SHORT).show()
                            return@setOnClickListener
                        }
                        replaceFeature(nextFeature)
                        dismiss()
                    }
                }
            }
            .show()
    }

    private fun confirmDelete(feature: PipelineFeature) {
        AlertDialog.Builder(this)
            .setTitle("删除要素")
            .setMessage("确认删除 ${feature.name}？")
            .setNegativeButton("取消", null)
            .setPositiveButton("删除") { _, _ -> deleteFeature(feature) }
            .show()
    }

    private fun replaceFeature(feature: PipelineFeature) {
        val index = features.indexOfFirst { it.id == feature.id }
        if (index == -1) return
        features[index] = feature
        syncViews(feature)
    }

    private fun deleteFeature(feature: PipelineFeature) {
        val index = features.indexOfFirst { it.id == feature.id }
        if (index == -1) return
        features.removeAt(index)
        syncViews(features.getOrNull(index) ?: features.getOrNull(index - 1))
    }

    private fun editText(value: String): EditText {
        return EditText(this).apply {
            setText(value)
            selectAll()
            textSize = 15f
        }
    }

    private fun fieldLabel(value: String): TextView {
        return TextView(this).apply {
            text = value
            setPadding(0, 18, 0, 0)
            textSize = 13f
            setTextColor(Color.rgb(84, 96, 90))
        }
    }

    private fun parseProperties(text: String): Map<String, String> {
        return text.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .mapNotNull { line ->
                val separator = line.indexOf('=')
                if (separator <= 0) return@mapNotNull null
                line.substring(0, separator).trim() to line.substring(separator + 1).trim()
            }
            .toMap()
    }

    private fun PipelineGeometry.displayName(): String = when (this) {
        is PipelineGeometry.Point -> "点"
        is PipelineGeometry.LineString -> "线"
        is PipelineGeometry.Polygon -> "面"
        is PipelineGeometry.MultiLineString -> "多线"
        is PipelineGeometry.MultiPolygon -> "多面"
    }

    private fun PipelineGeometry.coordinateSummary(): String = when (this) {
        is PipelineGeometry.Point -> coordinate.format()
        is PipelineGeometry.LineString -> "${coordinates.size} 个节点"
        is PipelineGeometry.Polygon -> "${rings.sumOf { it.size }} 个节点"
        is PipelineGeometry.MultiLineString -> "${lines.sumOf { it.size }} 个节点"
        is PipelineGeometry.MultiPolygon -> "${polygons.sumOf { polygon -> polygon.sumOf { it.size } }} 个节点"
    }

    private fun com.example.municipalpipeline.data.MapCoordinate.format(): String {
        return "%.6f, %.6f".format(longitude, latitude)
    }

    private companion object {
        const val REQUEST_LOCATION_PERMISSION = 1001
        val LOCATION_PERMISSIONS = arrayOf(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION,
        )
    }
}
