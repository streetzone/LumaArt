package com.sudip.lumaart

import android.annotation.SuppressLint
import android.content.ContentValues
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.widget.*
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import com.sudip.lumaart.databinding.ActivityEditorBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

class EditorActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_IMAGE_URI = "extra_image_uri"
        const val EXTRA_OPEN_TAB = "extra_open_tab"
        private const val PREFS_NAME = "lumaart_presets_v4"
    }

    private enum class Tab(val label: String, val iconRes: Int) {
        AI("AI Studio", R.drawable.ic_ai),
        FILTERS("Filters", R.drawable.ic_tab_filters),
        EFFECTS("Effects", R.drawable.ic_tab_effects),
        CURVES("Curves", R.drawable.ic_curve),
        ADJUST("Adjust", R.drawable.ic_tab_adjust),
        HSL("Color Mix", R.drawable.ic_tab_hsl),
        BLEND("Blend", R.drawable.ic_blend),
        WARP("Warp", R.drawable.ic_warp),
        RETOUCH("Retouch", R.drawable.ic_tab_retouch),
        FRAME("Frame/BG", R.drawable.ic_tab_frame),
        TEXT("Text", R.drawable.ic_tab_text),
        STICKERS("Stickers", R.drawable.ic_tab_sticker),
        DRAW("Draw", R.drawable.ic_tab_draw)
    }

    private enum class AdjustTool(val label: String, val min: Int, val max: Int) {
        EXPOSURE("Exposure", -100, 100), CONTRAST("Contrast", -100, 100),
        HIGHLIGHTS("Highlights", -100, 100), SHADOWS("Shadows", -100, 100),
        WHITES("Whites", -100, 100), BLACKS("Blacks", -100, 100),
        WARMTH("Warmth", -100, 100), TINT("Tint", -100, 100),
        VIBRANCE("Vibrance", -100, 100), SATURATION("Saturation", -100, 100),
        SHARPNESS("Sharpness", 0, 100), VIGNETTE("Vignette", 0, 100),
        GRAIN("Grain", 0, 100), FADE("Fade", 0, 100)
    }

    private enum class RetouchTool(val label: String) {
        SMOOTH("Skin Smooth"), GLOW("Warm Glow"), CLARITY("Clarity Pop"), BRIGHTEN("Brighten")
    }

    private lateinit var binding: ActivityEditorBinding
    private lateinit var imageUri: Uri
    private var previewBaseBitmap: Bitmap? = null
    private var lastRenderedBitmap: Bitmap? = null
    private var blendOverlayBitmap: Bitmap? = null
    private var lastSavedShareUri: Uri? = null

    // ML Kit cached results
    private var aiMask: FloatArray? = null
    private var aiMaskW: Int = 0
    private var aiMaskH: Int = 0
    private var faceBoxes: List<Rect> = emptyList()
    private var aiReady = false

    private val filterThumbCache = mutableMapOf<String, Bitmap>()
    private val fxThumbCache = mutableMapOf<FxType, Bitmap>()
    private val customPresets = mutableListOf<FilterPreset>()

    private var currentState = EditState()
    private val undoStack = ArrayDeque<EditState>()
    private val redoStack = ArrayDeque<EditState>()

    private var activeTab = Tab.AI
    private var activeFilterCat = FilterCategory.ALL
    private var activeFxCat = FxCategory.ALL
    private var activeCurveCh = CurveChannel.MASTER
    private var activeAdjust = AdjustTool.EXPOSURE
    private var activeHsl = HslChannel.RED
    private var activeRetouch = RetouchTool.SMOOTH

    private var renderJob: Job? = null
    private var suppressSlider = false
    private var showHistogram = false

    private val pickBlendLauncher = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            lifecycleScope.launch {
                val bmp = withContext(Dispatchers.IO) { ImageProcessor.loadCorrectedBitmap(this@EditorActivity, uri, 960) }
                blendOverlayBitmap = bmp
                scheduleRender()
                renderTabContent()
            }
        }
    }

    private val stickerEmojis = listOf("✨","🔥","❤️","😍","😎","🤩","💯","🎉","🌟","⚡","🌈","🦋","🌸","🌹","🍀","🌙","☀️","❄️","💎","👑","🎯","📸","🎧","🎨","🚀","💫","🫶","🙌","💪","😂","🥰","🖤")
    private val paletteColors = listOf("#FFFFFF","#000000","#B7F34D","#8B5CF6","#EC4899","#EF4444","#F59E0B","#EAB308","#10B981","#22D3EE")

    @SuppressLint("ClickableViewAccessibility")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityEditorBinding.inflate(layoutInflater)
        setContentView(binding.root)

        val uriStr = intent.getStringExtra(EXTRA_IMAGE_URI)
        if (uriStr.isNullOrBlank()) { finish(); return }
        imageUri = Uri.parse(uriStr)
        activeTab = if (intent.getStringExtra(EXTRA_OPEN_TAB) == "AI") Tab.AI else Tab.FILTERS

        loadCustomPresets()
        setupToolbar()
        setupBottomTabs()
        setupSlider()
        setupCurveView()

        binding.editorCanvas.onSelectionChanged = { l -> binding.btnDeleteLayer.visibility = if (l != null) View.VISIBLE else View.GONE }
        binding.btnDeleteLayer.setOnClickListener {
            binding.editorCanvas.selectedLayer?.let { binding.editorCanvas.layers.remove(it); binding.editorCanvas.selectedLayer = null }
        }
        binding.btnCompare.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { binding.editorCanvas.displayBitmap = previewBaseBitmap; binding.tvCompareBadge.visibility = View.VISIBLE; true }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { binding.editorCanvas.displayBitmap = lastRenderedBitmap ?: previewBaseBitmap; binding.tvCompareBadge.visibility = View.GONE; true }
                else -> false
            }
        }
        binding.btnSavedContinue.setOnClickListener { binding.savedOverlay.visibility = View.GONE }
        binding.btnSavedShare.setOnClickListener {
            lastSavedShareUri?.let { u ->
                startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                    type = "image/jpeg"; putExtra(Intent.EXTRA_STREAM, u); addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }, "Share Photo"))
            }
        }

        loadImage()
    }

    private fun loadImage() {
        binding.progressOverlay.visibility = View.VISIBLE
        lifecycleScope.launch {
            val bmp = withContext(Dispatchers.IO) { ImageProcessor.loadCorrectedBitmap(this@EditorActivity, imageUri, 1080) }
            binding.progressOverlay.visibility = View.GONE
            if (bmp == null) { Toast.makeText(this@EditorActivity, "Failed to load photo", Toast.LENGTH_SHORT).show(); finish(); return@launch }
            previewBaseBitmap = bmp; lastRenderedBitmap = bmp
            binding.editorCanvas.originalBitmap = bmp; binding.editorCanvas.displayBitmap = bmp
            binding.histogramView.updateFromBitmap(bmp)
            renderTabContent()
            prebuildThumbnails(bmp)
            runAiAnalysis(bmp)
        }
    }

    private fun runAiAnalysis(bmp: Bitmap) {
        AiStudio.runSegmentation(bmp) { mask, mw, mh ->
            aiMask = mask; aiMaskW = mw; aiMaskH = mh; aiReady = mask != null
            if (currentState.aiMode != AiMode.OFF) scheduleRender()
        }
        AiStudio.detectFaces(bmp) { boxes ->
            faceBoxes = boxes
            if (currentState.aiMode == AiMode.FACE_RETOUCH) scheduleRender()
        }
    }

    private fun prebuildThumbnails(base: Bitmap) {
        lifecycleScope.launch(Dispatchers.Default) {
            FilterLibrary.all.forEach { p -> if (!filterThumbCache.containsKey(p.id)) filterThumbCache[p.id] = ImageProcessor.makeThumbnail(base, p.apply(EditState())) }
            withContext(Dispatchers.Main) { if (activeTab == Tab.FILTERS) renderTabContent() }
            FxType.values().forEach { fx -> if (!fxThumbCache.containsKey(fx)) fxThumbCache[fx] = ImageProcessor.makeThumbnail(base, EditState(fxType = fx, fxIntensity = 72)) }
            withContext(Dispatchers.Main) { if (activeTab == Tab.EFFECTS) renderTabContent() }
        }
    }

    private fun setupCurveView() {
        binding.toneCurveView.onCurveChanged = { pts ->
            currentState = when (activeCurveCh) {
                CurveChannel.MASTER -> currentState.copy(masterCurve = pts)
                CurveChannel.RED -> currentState.copy(redCurve = pts)
                CurveChannel.GREEN -> currentState.copy(greenCurve = pts)
                CurveChannel.BLUE -> currentState.copy(blueCurve = pts)
            }
            scheduleRender()
        }
    }

    private fun setupToolbar() {
        binding.btnClose.setOnClickListener { finish() }
        binding.btnCopyRecipe.setOnClickListener {
            val existing = RecipeClipboard.savedRecipe
            if (existing == null) {
                RecipeClipboard.savedRecipe = currentState
                Toast.makeText(this, "Edit recipe copied!", Toast.LENGTH_SHORT).show()
            } else {
                AlertDialog.Builder(this).setTitle("Edit Recipe")
                    .setItems(arrayOf("Copy Current Look", "Paste Saved Look")) { _, w ->
                        if (w == 0) { RecipeClipboard.savedRecipe = currentState; Toast.makeText(this, "Copied!", Toast.LENGTH_SHORT).show() }
                        else { pushUndo(); currentState = existing.copy(aiMode = currentState.aiMode); scheduleRender(); renderTabContent() }
                    }.show()
            }
        }
        binding.btnSavePreset.setOnClickListener { saveCurrentAsPreset() }
        binding.btnUndo.setOnClickListener {
            if (binding.editorCanvas.isDrawMode && binding.editorCanvas.strokes.isNotEmpty()) {
                binding.editorCanvas.strokes.removeLastOrNull(); binding.editorCanvas.invalidate(); return@setOnClickListener
            }
            if (undoStack.isNotEmpty()) { redoStack.addLast(currentState); currentState = undoStack.removeLast(); syncSliderToState(); scheduleRender() }
        }
        binding.btnRedo.setOnClickListener {
            if (redoStack.isNotEmpty()) { undoStack.addLast(currentState); currentState = redoStack.removeLast(); syncSliderToState(); scheduleRender() }
        }
        binding.btnSplit.setOnClickListener {
            val on = !binding.editorCanvas.isSplitCompare
            binding.editorCanvas.isSplitCompare = on
            binding.btnSplit.setColorFilter(ContextCompat.getColor(this, if (on) R.color.accent_lime else R.color.text_primary))
        }
        binding.btnHistogram.setOnClickListener {
            showHistogram = !showHistogram
            binding.histogramView.visibility = if (showHistogram) View.VISIBLE else View.GONE
            if (showHistogram) lastRenderedBitmap?.let { binding.histogramView.updateFromBitmap(it) }
        }
        binding.btnReset.setOnClickListener {
            pushUndo(); currentState = EditState(); blendOverlayBitmap = null
            binding.editorCanvas.strokes.clear(); binding.editorCanvas.layers.clear(); binding.editorCanvas.resetWarp()
            binding.editorCanvas.selectedLayer = null; syncSliderToState(); scheduleRender(); renderTabContent()
        }
        binding.btnExport.setOnClickListener { exportAndShowOverlay() }
    }

    private fun saveCurrentAsPreset() {
        val input = EditText(this).apply { hint = "Preset name"; setTextColor(Color.WHITE); setHintTextColor(Color.GRAY) }
        AlertDialog.Builder(this).setTitle("Save Custom Preset").setView(input)
            .setPositiveButton("Save") { _, _ ->
                val name = input.text.toString().trim().ifEmpty { "My Look ${customPresets.size + 1}" }
                val snap = currentState; val id = "custom_${System.currentTimeMillis()}"
                val ser = listOf(snap.exposure, snap.contrast, snap.highlights, snap.shadows, snap.warmth, snap.tint, snap.vibrance, snap.saturation, snap.fade, snap.grain).joinToString(",")
                getSharedPreferences(PREFS_NAME, MODE_PRIVATE).edit().putString("$id|$name", ser).apply()
                customPresets.add(FilterPreset(id, name, FilterCategory.SAVED) {
                    it.copy(exposure = snap.exposure, contrast = snap.contrast, highlights = snap.highlights, shadows = snap.shadows, warmth = snap.warmth, tint = snap.tint, vibrance = snap.vibrance, saturation = snap.saturation, fade = snap.fade, grain = snap.grain, presetId = id)
                })
                Toast.makeText(this, "Saved '$name'", Toast.LENGTH_SHORT).show()
            }.setNegativeButton("Cancel", null).show()
    }

    private fun loadCustomPresets() {
        getSharedPreferences(PREFS_NAME, MODE_PRIVATE).all.forEach { (k, v) ->
            val parts = k.split("|"); val vals = (v as? String)?.split(",")?.mapNotNull { it.toIntOrNull() } ?: return@forEach
            if (parts.size == 2 && vals.size == 10) {
                customPresets.add(FilterPreset(parts[0], parts[1], FilterCategory.SAVED) {
                    it.copy(exposure = vals[0], contrast = vals[1], highlights = vals[2], shadows = vals[3], warmth = vals[4], tint = vals[5], vibrance = vals[6], saturation = vals[7], fade = vals[8], grain = vals[9], presetId = parts[0])
                })
            }
        }
    }

    private fun setupBottomTabs() {
        binding.bottomTabsRow.removeAllViews()
        Tab.values().forEach { tab ->
            val col = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(dp(64), LinearLayout.LayoutParams.MATCH_PARENT)
                setOnClickListener {
                    activeTab = tab
                    binding.editorCanvas.isDrawMode = (tab == Tab.DRAW)
                    binding.editorCanvas.isWarpMode = (tab == Tab.WARP)
                    if (tab == Tab.DRAW || tab == Tab.WARP) { binding.editorCanvas.selectedLayer = null; binding.editorCanvas.isSplitCompare = false }
                    setupBottomTabs(); renderTabContent()
                }
            }
            val tint = ContextCompat.getColor(this, if (tab == activeTab) R.color.accent_lime else R.color.text_secondary)
            col.addView(ImageView(this).apply { layoutParams = LinearLayout.LayoutParams(dp(22), dp(22)).apply { bottomMargin = dp(3) }; setImageResource(tab.iconRes); setColorFilter(tint) })
            col.addView(TextView(this).apply { text = tab.label; textSize = 9.5f; setTextColor(tint); gravity = Gravity.CENTER })
            binding.bottomTabsRow.addView(col)
        }
    }

    private fun pushUndo() { undoStack.addLast(currentState); if (undoStack.size > 25) undoStack.removeFirst(); redoStack.clear() }

    private fun setupSlider() {
        binding.tvSliderLabel.setOnClickListener {
            when (activeTab) {
                Tab.ADJUST -> { currentState = updateAdjustValue(currentState, activeAdjust, 0); syncSliderToState(); scheduleRender() }
                Tab.HSL -> { val m = currentState.hslSat.toMutableMap(); m[activeHsl] = 0; currentState = currentState.copy(hslSat = m); syncSliderToState(); scheduleRender() }
                else -> {}
            }
        }
        binding.seekAdjustment.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onStartTrackingTouch(seekBar: SeekBar?) { if (activeTab != Tab.DRAW) pushUndo() }
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (!fromUser || suppressSlider) return
                when (activeTab) {
                    Tab.AI -> { binding.tvSliderValue.text = "$progress%"; currentState = currentState.copy(aiStrength = progress); scheduleRender() }
                    Tab.FILTERS -> { binding.tvSliderValue.text = "$progress%"; currentState = currentState.copy(filterIntensity = progress); scheduleRender() }
                    Tab.BLEND -> { binding.tvSliderValue.text = "$progress%"; currentState = currentState.copy(blendOpacity = progress); scheduleRender() }
                    Tab.ADJUST -> { val v = progress + activeAdjust.min; binding.tvSliderValue.text = v.toString(); currentState = updateAdjustValue(currentState, activeAdjust, v); scheduleRender() }
                    Tab.HSL -> { val v = progress - 100; binding.tvSliderValue.text = v.toString(); val m = currentState.hslSat.toMutableMap(); m[activeHsl] = v; currentState = currentState.copy(hslSat = m); scheduleRender() }
                    Tab.EFFECTS -> { binding.tvSliderValue.text = progress.toString(); currentState = currentState.copy(fxIntensity = progress); scheduleRender() }
                    Tab.RETOUCH -> {
                        binding.tvSliderValue.text = progress.toString()
                        currentState = when (activeRetouch) { RetouchTool.SMOOTH -> currentState.copy(skinSmooth = progress); RetouchTool.GLOW -> currentState.copy(warmGlow = progress); RetouchTool.CLARITY -> currentState.copy(clarityPop = progress); RetouchTool.BRIGHTEN -> currentState.copy(brightenFace = progress) }
                        scheduleRender()
                    }
                    Tab.FRAME -> { binding.tvSliderValue.text = progress.toString(); currentState = currentState.copy(bgPadding = progress, cornerRadius = (progress * 0.9f).toInt()); scheduleRender() }
                    Tab.DRAW -> { val sz = progress.coerceAtLeast(3); binding.tvSliderValue.text = "${sz}px"; binding.editorCanvas.brushSizePx = sz.toFloat() }
                    else -> {}
                }
            }
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })
    }

    private fun renderTabContent() {
        binding.categoryContainer.removeAllViews(); binding.subOptionsContainer.removeAllViews(); binding.secondaryOptionsContainer.removeAllViews()
        binding.categoryScroll.visibility = View.GONE; binding.secondaryOptionsScroll.visibility = View.GONE
        binding.sliderRow.visibility = View.GONE; binding.toneCurveView.visibility = View.GONE

        when (activeTab) {
            Tab.AI -> {
                if (currentState.aiMode != AiMode.OFF) binding.sliderRow.visibility = View.VISIBLE
                AiMode.values().forEach { mode ->
                    binding.subOptionsContainer.addView(makeChip(mode.label, currentState.aiMode == mode) {
                        if (mode != AiMode.OFF && mode != AiMode.FACE_RETOUCH && !aiReady) {
                            Toast.makeText(this, "AI analyzing photo...", Toast.LENGTH_SHORT).show()
                        }
                        if (mode == AiMode.FACE_RETOUCH && faceBoxes.isEmpty()) {
                            Toast.makeText(this, "No face detected in photo", Toast.LENGTH_SHORT).show()
                        }
                        pushUndo(); currentState = currentState.copy(aiMode = mode); scheduleRender(); renderTabContent()
                    })
                }
                syncSliderToState()
            }
            Tab.CURVES -> {
                binding.toneCurveView.visibility = View.VISIBLE
                CurveChannel.values().forEach { ch ->
                    binding.subOptionsContainer.addView(makeChip(ch.label, ch == activeCurveCh) {
                        activeCurveCh = ch; syncCurveUi(); renderTabContent()
                    })
                }
                binding.subOptionsContainer.addView(makeChip("Reset Curve", false) {
                    val def = floatArrayOf(0f, 0.25f, 0.5f, 0.75f, 1f)
                    currentState = currentState.copy(masterCurve = def.copyOf(), redCurve = def.copyOf(), greenCurve = def.copyOf(), blueCurve = def.copyOf())
                    syncCurveUi(); scheduleRender()
                })
                syncCurveUi()
            }
            Tab.BLEND -> {
                binding.sliderRow.visibility = if (blendOverlayBitmap != null) View.VISIBLE else View.GONE
                binding.subOptionsContainer.addView(makeChip("+ Pick 2nd Photo", true) {
                    pickBlendLauncher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                })
                BlendModeOption.values().forEach { bm ->
                    binding.subOptionsContainer.addView(makeChip(bm.label, currentState.blendMode == bm) {
                        currentState = currentState.copy(blendMode = bm); scheduleRender(); renderTabContent()
                    })
                }
                if (blendOverlayBitmap != null) {
                    binding.subOptionsContainer.addView(makeChip("Remove", false) {
                        blendOverlayBitmap = null; scheduleRender(); renderTabContent()
                    })
                }
                syncSliderToState()
            }
            Tab.WARP -> {
                binding.subOptionsContainer.addView(makeChip("Drag photo to reshape", true) {})
                binding.subOptionsContainer.addView(makeChip("Reset Warp", false) { binding.editorCanvas.resetWarp() })
            }
            Tab.FILTERS -> {
                binding.categoryScroll.visibility = View.VISIBLE
                if (currentState.presetId != "original") binding.sliderRow.visibility = View.VISIBLE
                FilterCategory.values().forEach { cat -> binding.categoryContainer.addView(makeTextTab(cat.label, cat == activeFilterCat) { activeFilterCat = cat; renderTabContent() }) }
                val list = when (activeFilterCat) {
                    FilterCategory.ALL -> FilterLibrary.all
                    FilterCategory.SAVED -> listOf(FilterLibrary.all.first()) + customPresets
                    else -> FilterLibrary.all.filter { it.category == activeFilterCat || it.id == "original" }
                }
                list.forEach { p ->
                    binding.subOptionsContainer.addView(makeThumbCard(p.name, filterThumbCache[p.id] ?: previewBaseBitmap, currentState.presetId == p.id) {
                        pushUndo(); currentState = p.apply(currentState).copy(filterIntensity = 100); scheduleRender(); renderTabContent()
                    })
                }
                syncSliderToState()
            }
            Tab.EFFECTS -> {
                binding.categoryScroll.visibility = View.VISIBLE
                if (currentState.fxType != FxType.NONE) binding.sliderRow.visibility = View.VISIBLE
                FxCategory.values().forEach { cat -> binding.categoryContainer.addView(makeTextTab(cat.label, cat == activeFxCat) { activeFxCat = cat; renderTabContent() }) }
                val list = if (activeFxCat == FxCategory.ALL) FxType.values().toList() else listOf(FxType.NONE) + FxType.values().filter { it.category == activeFxCat }
                list.forEach { fx ->
                    binding.subOptionsContainer.addView(makeThumbCard(fx.displayName, fxThumbCache[fx] ?: previewBaseBitmap, currentState.fxType == fx) {
                        pushUndo(); currentState = currentState.copy(fxType = fx); scheduleRender(); renderTabContent()
                    })
                }
                syncSliderToState()
            }
            Tab.ADJUST -> {
                binding.sliderRow.visibility = View.VISIBLE
                AdjustTool.values().forEach { tool ->
                    val lbl = if (getAdjustValue(currentState, tool) != 0) "• ${tool.label}" else tool.label
                    binding.subOptionsContainer.addView(makeChip(lbl, tool == activeAdjust) { activeAdjust = tool; syncSliderToState(); renderTabContent() })
                }
                syncSliderToState()
            }
            Tab.HSL -> {
                binding.sliderRow.visibility = View.VISIBLE; binding.secondaryOptionsScroll.visibility = View.VISIBLE
                HslChannel.values().forEach { ch ->
                    val lbl = if ((currentState.hslSat[ch] ?: 0) != 0) "• ${ch.label}" else ch.label
                    binding.subOptionsContainer.addView(makeChip(lbl, ch == activeHsl) { activeHsl = ch; syncSliderToState(); renderTabContent() })
                }
                SplashMode.values().forEach { sm ->
                    binding.secondaryOptionsContainer.addView(makeChip(sm.label, currentState.splashMode == sm) { pushUndo(); currentState = currentState.copy(splashMode = sm); scheduleRender(); renderTabContent() })
                }
                syncSliderToState()
            }
            Tab.RETOUCH -> {
                binding.sliderRow.visibility = View.VISIBLE; binding.secondaryOptionsScroll.visibility = View.VISIBLE
                RetouchTool.values().forEach { tool -> binding.subOptionsContainer.addView(makeChip(tool.label, tool == activeRetouch) { activeRetouch = tool; syncSliderToState(); renderTabContent() }) }
                binding.secondaryOptionsContainer.addView(makeChip(if (currentState.dateStamp) "Date Stamp: ON" else "90s Date Stamp", currentState.dateStamp) {
                    pushUndo(); currentState = currentState.copy(dateStamp = !currentState.dateStamp); scheduleRender(); renderTabContent()
                })
                syncSliderToState()
            }
            Tab.FRAME -> {
                binding.sliderRow.visibility = View.VISIBLE; binding.secondaryOptionsScroll.visibility = View.VISIBLE
                AspectRatioOption.values().forEach { r -> binding.subOptionsContainer.addView(makeChip(r.label, r == currentState.aspectRatio) { pushUndo(); currentState = currentState.copy(aspectRatio = r); scheduleRender(); renderTabContent() }) }
                binding.secondaryOptionsContainer.addView(makeChip("Rotate 90°", false) { pushUndo(); currentState = currentState.copy(rotationDegrees = (currentState.rotationDegrees + 90) % 360); scheduleRender() })
                binding.secondaryOptionsContainer.addView(makeChip("Flip H", currentState.flipHorizontal) { pushUndo(); currentState = currentState.copy(flipHorizontal = !currentState.flipHorizontal); scheduleRender(); renderTabContent() })
                BgMode.values().forEach { m -> binding.secondaryOptionsContainer.addView(makeChip(m.label, m == currentState.bgMode) { pushUndo(); currentState = currentState.copy(bgMode = m, bgPadding = if (m != BgMode.NONE && currentState.bgPadding == 0) 14 else currentState.bgPadding); scheduleRender(); renderTabContent() }) }
                syncSliderToState()
            }
            Tab.TEXT -> {
                binding.subOptionsContainer.addView(makeChip("+ Add Text", true) { showAddTextDialog() })
                binding.subOptionsContainer.addView(makeChip("Clear Layers", false) { binding.editorCanvas.layers.clear(); binding.editorCanvas.selectedLayer = null; binding.editorCanvas.invalidate() })
            }
            Tab.STICKERS -> {
                stickerEmojis.forEach { e -> binding.subOptionsContainer.addView(TextView(this).apply { text = e; textSize = 26f; setPadding(dp(10), dp(6), dp(10), dp(6)); setOnClickListener { val l = OverlayLayer(isText = false, text = e, scale = 1.0f); binding.editorCanvas.layers.add(l); binding.editorCanvas.selectedLayer = l } }) }
            }
            Tab.DRAW -> {
                binding.sliderRow.visibility = View.VISIBLE; binding.secondaryOptionsScroll.visibility = View.VISIBLE
                binding.subOptionsContainer.addView(makeChip("Brush", !binding.editorCanvas.isNeonBrush && binding.editorCanvas.brushAlpha == 255) { binding.editorCanvas.isNeonBrush = false; binding.editorCanvas.brushAlpha = 255; renderTabContent() })
                binding.subOptionsContainer.addView(makeChip("Neon Glow", binding.editorCanvas.isNeonBrush) { binding.editorCanvas.isNeonBrush = true; binding.editorCanvas.brushAlpha = 255; renderTabContent() })
                binding.subOptionsContainer.addView(makeChip("Highlighter", binding.editorCanvas.brushAlpha < 255) { binding.editorCanvas.isNeonBrush = false; binding.editorCanvas.brushAlpha = 120; renderTabContent() })
                binding.subOptionsContainer.addView(makeChip("Clear", false) { binding.editorCanvas.strokes.clear(); binding.editorCanvas.invalidate() })
                paletteColors.forEach { hex -> val c = Color.parseColor(hex); binding.secondaryOptionsContainer.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(dp(30), dp(30)).apply { marginEnd = dp(10) }; setBackgroundColor(c); alpha = if (binding.editorCanvas.brushColor == c) 1f else 0.65f; setOnClickListener { binding.editorCanvas.brushColor = c; renderTabContent() } }) }
                syncSliderToState()
            }
        }
    }

    private fun syncCurveUi() {
        binding.toneCurveView.lineColor = activeCurveCh.lineColor
        binding.toneCurveView.points = when (activeCurveCh) {
            CurveChannel.MASTER -> currentState.masterCurve; CurveChannel.RED -> currentState.redCurve
            CurveChannel.GREEN -> currentState.greenCurve; CurveChannel.BLUE -> currentState.blueCurve
        }
    }

    private fun makeThumbCard(label: String, bmp: Bitmap?, selected: Boolean, onClick: () -> Unit): View {
        val v = LayoutInflater.from(this).inflate(R.layout.item_thumb_card, binding.subOptionsContainer, false)
        v.findViewById<FrameLayout>(R.id.thumbFrame).setBackgroundResource(if (selected) R.drawable.bg_thumb_selected else R.drawable.bg_thumb_normal)
        v.findViewById<ImageView>(R.id.ivSelectedBadge).visibility = if (selected) View.VISIBLE else View.GONE
        v.findViewById<TextView>(R.id.tvThumbName).apply { text = label; setTextColor(ContextCompat.getColor(this@EditorActivity, if (selected) R.color.accent_lime else R.color.text_secondary)) }
        if (bmp != null) v.findViewById<ImageView>(R.id.ivThumb).setImageBitmap(bmp)
        v.setOnClickListener { onClick() }; return v
    }

    private fun makeTextTab(label: String, selected: Boolean, onClick: () -> Unit): TextView = TextView(this).apply {
        text = label; textSize = 12f; setTextColor(ContextCompat.getColor(this@EditorActivity, if (selected) R.color.accent_lime else R.color.text_secondary))
        setPadding(dp(12), dp(4), dp(12), dp(4)); setOnClickListener { onClick() }
    }

    private fun makeChip(label: String, selected: Boolean, onClick: () -> Unit): TextView = TextView(this).apply {
        text = label; textSize = 12f; setTextColor(ContextCompat.getColor(this@EditorActivity, if (selected) R.color.accent_lime else R.color.text_primary))
        setBackgroundResource(if (selected) R.drawable.bg_chip_selected else R.drawable.bg_chip_normal)
        setPadding(dp(14), dp(8), dp(14), dp(8))
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(8) }
        setOnClickListener { onClick() }
    }

    private fun syncSliderToState() {
        suppressSlider = true
        when (activeTab) {
            Tab.AI -> { binding.tvSliderLabel.text = "AI Strength"; binding.seekAdjustment.max = 100; binding.seekAdjustment.progress = currentState.aiStrength; binding.tvSliderValue.text = "${currentState.aiStrength}%" }
            Tab.BLEND -> { binding.tvSliderLabel.text = "Opacity"; binding.seekAdjustment.max = 100; binding.seekAdjustment.progress = currentState.blendOpacity; binding.tvSliderValue.text = "${currentState.blendOpacity}%" }
            Tab.FILTERS -> { binding.tvSliderLabel.text = "Strength"; binding.seekAdjustment.max = 100; binding.seekAdjustment.progress = currentState.filterIntensity; binding.tvSliderValue.text = "${currentState.filterIntensity}%" }
            Tab.ADJUST -> { binding.tvSliderLabel.text = activeAdjust.label; binding.seekAdjustment.max = activeAdjust.max - activeAdjust.min; val v = getAdjustValue(currentState, activeAdjust); binding.seekAdjustment.progress = (v - activeAdjust.min).coerceIn(0, binding.seekAdjustment.max); binding.tvSliderValue.text = v.toString() }
            Tab.HSL -> { binding.tvSliderLabel.text = "${activeHsl.label} Sat"; binding.seekAdjustment.max = 200; val v = currentState.hslSat[activeHsl] ?: 0; binding.seekAdjustment.progress = (v + 100).coerceIn(0, 200); binding.tvSliderValue.text = v.toString() }
            Tab.EFFECTS -> { binding.tvSliderLabel.text = "Intensity"; binding.seekAdjustment.max = 100; binding.seekAdjustment.progress = currentState.fxIntensity; binding.tvSliderValue.text = currentState.fxIntensity.toString() }
            Tab.RETOUCH -> { binding.tvSliderLabel.text = activeRetouch.label; binding.seekAdjustment.max = 100; val v = when (activeRetouch) { RetouchTool.SMOOTH -> currentState.skinSmooth; RetouchTool.GLOW -> currentState.warmGlow; RetouchTool.CLARITY -> currentState.clarityPop; RetouchTool.BRIGHTEN -> currentState.brightenFace }; binding.seekAdjustment.progress = v; binding.tvSliderValue.text = v.toString() }
            Tab.FRAME -> { binding.tvSliderLabel.text = "Border"; binding.seekAdjustment.max = 40; binding.seekAdjustment.progress = currentState.bgPadding; binding.tvSliderValue.text = currentState.bgPadding.toString() }
            Tab.DRAW -> { binding.tvSliderLabel.text = "Brush"; binding.seekAdjustment.max = 60; val sz = binding.editorCanvas.brushSizePx.toInt().coerceIn(3, 60); binding.seekAdjustment.progress = sz; binding.tvSliderValue.text = "${sz}px" }
            else -> {}
        }
        suppressSlider = false
    }

    private fun getAdjustValue(s: EditState, t: AdjustTool): Int = when (t) {
        AdjustTool.EXPOSURE -> s.exposure; AdjustTool.CONTRAST -> s.contrast; AdjustTool.HIGHLIGHTS -> s.highlights; AdjustTool.SHADOWS -> s.shadows
        AdjustTool.WHITES -> s.whites; AdjustTool.BLACKS -> s.blacks; AdjustTool.WARMTH -> s.warmth; AdjustTool.TINT -> s.tint
        AdjustTool.VIBRANCE -> s.vibrance; AdjustTool.SATURATION -> s.saturation; AdjustTool.SHARPNESS -> s.sharpness; AdjustTool.VIGNETTE -> s.vignette; AdjustTool.GRAIN -> s.grain; AdjustTool.FADE -> s.fade
    }

    private fun updateAdjustValue(s: EditState, t: AdjustTool, v: Int): EditState = when (t) {
        AdjustTool.EXPOSURE -> s.copy(exposure = v, presetId = "custom"); AdjustTool.CONTRAST -> s.copy(contrast = v, presetId = "custom"); AdjustTool.HIGHLIGHTS -> s.copy(highlights = v, presetId = "custom"); AdjustTool.SHADOWS -> s.copy(shadows = v, presetId = "custom")
        AdjustTool.WHITES -> s.copy(whites = v, presetId = "custom"); AdjustTool.BLACKS -> s.copy(blacks = v, presetId = "custom"); AdjustTool.WARMTH -> s.copy(warmth = v, presetId = "custom"); AdjustTool.TINT -> s.copy(tint = v, presetId = "custom")
        AdjustTool.VIBRANCE -> s.copy(vibrance = v, presetId = "custom"); AdjustTool.SATURATION -> s.copy(saturation = v, presetId = "custom"); AdjustTool.SHARPNESS -> s.copy(sharpness = v, presetId = "custom"); AdjustTool.VIGNETTE -> s.copy(vignette = v, presetId = "custom"); AdjustTool.GRAIN -> s.copy(grain = v, presetId = "custom"); AdjustTool.FADE -> s.copy(fade = v, presetId = "custom")
    }

    private fun scheduleRender() {
        val base = previewBaseBitmap ?: return
        val snap = currentState
        val m = aiMask; val mw = aiMaskW; val mh = aiMaskH; val faces = faceBoxes; val blend = blendOverlayBitmap
        renderJob?.cancel()
        renderJob = lifecycleScope.launch {
            delay(32)
            val result = withContext(Dispatchers.Default) { ImageProcessor.applyEdits(base, snap, m, mw, mh, faces, blend) }
            lastRenderedBitmap = result; binding.editorCanvas.displayBitmap = result
            if (showHistogram) binding.histogramView.updateFromBitmap(result)
        }
    }

    private fun showAddTextDialog() {
        val container = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(12), dp(20), dp(8)) }
        val input = EditText(this).apply { hint = "Write text..."; setTextColor(Color.WHITE); setHintTextColor(Color.GRAY) }
        container.addView(input)
        val bgToggle = CheckBox(this).apply { text = "Dark pill background"; setTextColor(Color.WHITE) }; container.addView(bgToggle)
        val fg = RadioGroup(this).apply { orientation = RadioGroup.HORIZONTAL }
        listOf("Sans", "Serif", "Mono").forEachIndexed { idx, name -> fg.addView(RadioButton(this).apply { id = idx + 100; text = name; setTextColor(Color.WHITE); isChecked = idx == 0 }) }
        container.addView(fg)
        var chosen = Color.WHITE
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(10), 0, dp(4)) }
        paletteColors.take(7).forEach { hex -> val c = Color.parseColor(hex); row.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(dp(28), dp(28)).apply { marginEnd = dp(8) }; setBackgroundColor(c); setOnClickListener { chosen = c } }) }
        container.addView(row)
        AlertDialog.Builder(this).setTitle("Add Text").setView(container).setPositiveButton("Add") { _, _ ->
            val txt = input.text.toString().trim()
            if (txt.isNotEmpty()) {
                val l = OverlayLayer(isText = true, text = txt, color = chosen, bgColor = if (bgToggle.isChecked) Color.argb(190, 15, 15, 22) else Color.TRANSPARENT, fontStyle = (fg.checkedRadioButtonId - 100).coerceIn(0, 2))
                binding.editorCanvas.layers.add(l); binding.editorCanvas.selectedLayer = l
            }
        }.setNegativeButton("Cancel", null).show()
    }

    private fun exportAndShowOverlay() {
        binding.progressOverlay.visibility = View.VISIBLE
        val snap = currentState; val strokesCopy = binding.editorCanvas.strokes.toList(); val layersCopy = binding.editorCanvas.layers.toList()
        val m = aiMask; val mw = aiMaskW; val mh = aiMaskH; val faces = faceBoxes; val blend = blendOverlayBitmap
        lifecycleScope.launch {
            val resultPair = withContext(Dispatchers.IO) {
                val full = ImageProcessor.loadCorrectedBitmap(this@EditorActivity, imageUri, 2400) ?: return@withContext null
                val graded = ImageProcessor.applyEdits(full, snap, m, mw, mh, faces, blend)
                val finalBmp = ImageProcessor.renderOverlaysToBitmap(graded, strokesCopy, layersCopy)
                val name = "LumaArt_${System.currentTimeMillis()}.jpg"
                val shareDir = File(cacheDir, "exports").apply { mkdirs() }
                val shareFile = File(shareDir, name)
                FileOutputStream(shareFile).use { finalBmp.compress(Bitmap.CompressFormat.JPEG, 95, it) }
                val shareUri = FileProvider.getUriForFile(this@EditorActivity, "${packageName}.fileprovider", shareFile)

                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, name); put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) { put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/LumaArt"); put(MediaStore.Images.Media.IS_PENDING, 1) }
                }
                val u = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return@withContext null
                contentResolver.openOutputStream(u)?.use { finalBmp.compress(Bitmap.CompressFormat.JPEG, 95, it) }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) { values.clear(); values.put(MediaStore.Images.Media.IS_PENDING, 0); contentResolver.update(u, values, null, null) }
                Triple(finalBmp, shareUri, "${finalBmp.width} × ${finalBmp.height} px")
            }
            binding.progressOverlay.visibility = View.GONE
            if (resultPair == null) { Toast.makeText(this@EditorActivity, "Save failed", Toast.LENGTH_SHORT).show(); return@launch }
            val (bmp, shareUri, info) = resultPair
            lastSavedShareUri = shareUri
            binding.ivSavedPreview.setImageBitmap(bmp); binding.tvSavedInfo.text = "Pictures/LumaArt • $info"
            binding.savedOverlay.visibility = View.VISIBLE
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
