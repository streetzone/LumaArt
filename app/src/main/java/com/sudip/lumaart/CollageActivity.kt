package com.sudip.lumaart

import android.content.ContentValues
import android.content.Intent
import android.graphics.*
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.widget.Toast
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import com.sudip.lumaart.databinding.ActivityCollageBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

class CollageActivity : AppCompatActivity() {

    private lateinit var binding: ActivityCollageBinding
    private var bmp1: Bitmap? = null
    private var bmp2: Bitmap? = null
    private var collageBmp: Bitmap? = null
    private var isSideBySide = true
    private var pickingSlot = 1

    private val pickLauncher = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) loadSlot(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityCollageBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.btnBackCollage.setOnClickListener { finish() }
        binding.btnPick1.setOnClickListener { pickingSlot = 1; launchPicker() }
        binding.btnPick2.setOnClickListener { pickingSlot = 2; launchPicker() }
        binding.btnToggleLayout.setOnClickListener {
            isSideBySide = !isSideBySide
            binding.btnToggleLayout.text = if (isSideBySide) "Side by Side" else "Top & Bottom"
            renderCollage()
        }
        binding.btnSaveCollage.setOnClickListener { saveCollage(false) }
        binding.btnOpenInEditor.setOnClickListener { saveCollage(true) }
        renderCollage()
    }

    private fun launchPicker() {
        pickLauncher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
    }

    private fun loadSlot(uri: Uri) {
        lifecycleScope.launch {
            val bmp = withContext(Dispatchers.IO) { ImageProcessor.loadCorrectedBitmap(this@CollageActivity, uri, 900) }
            if (pickingSlot == 1) bmp1 = bmp else bmp2 = bmp
            renderCollage()
        }
    }

    private fun renderCollage() {
        val w = 1080; val h = 1080; val gap = 18f
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(out); c.drawColor(Color.parseColor("#111118"))
        val r1 = if (isSideBySide) RectF(gap, gap, w / 2f - gap / 2f, h - gap) else RectF(gap, gap, w - gap, h / 2f - gap / 2f)
        val r2 = if (isSideBySide) RectF(w / 2f + gap / 2f, gap, w - gap, h - gap) else RectF(gap, h / 2f + gap / 2f, w - gap, h - gap)
        drawSlot(c, bmp1, r1, "Tap Photo 1"); drawSlot(c, bmp2, r2, "Tap Photo 2")
        collageBmp = out; binding.ivCollagePreview.setImageBitmap(out)
    }

    private fun drawSlot(canvas: Canvas, bmp: Bitmap?, rect: RectF, label: String) {
        val path = Path().apply { addRoundRect(rect, 26f, 26f, Path.Direction.CW) }
        canvas.save(); canvas.clipPath(path)
        if (bmp != null) {
            val srcR = bmp.width.toFloat() / bmp.height
            val dstR = rect.width() / rect.height()
            val src = if (srcR > dstR) { val nw = (bmp.height * dstR).toInt(); Rect((bmp.width - nw) / 2, 0, (bmp.width + nw) / 2, bmp.height) }
            else { val nh = (bmp.width / dstR).toInt(); Rect(0, (bmp.height - nh) / 2, bmp.width, (bmp.height + nh) / 2) }
            canvas.drawBitmap(bmp, src, rect, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
        } else {
            canvas.drawColor(Color.parseColor("#1E1E2B"))
            canvas.drawText(label, rect.centerX(), rect.centerY() + 12f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.GRAY; textSize = 36f; textAlign = Paint.Align.CENTER })
        }
        canvas.restore()
    }

    private fun saveCollage(openInEditor: Boolean) {
        val bmp = collageBmp ?: return
        if (bmp1 == null && bmp2 == null) { Toast.makeText(this, "Pick at least 1 photo", Toast.LENGTH_SHORT).show(); return }
        lifecycleScope.launch {
            val uri = withContext(Dispatchers.IO) {
                val name = "LumaArt_Collage_${System.currentTimeMillis()}.jpg"
                if (openInEditor) {
                    val dir = File(cacheDir, "collage").apply { mkdirs() }; val f = File(dir, name)
                    FileOutputStream(f).use { bmp.compress(Bitmap.CompressFormat.JPEG, 95, it) }
                    FileProvider.getUriForFile(this@CollageActivity, "${packageName}.fileprovider", f)
                } else {
                    val values = ContentValues().apply {
                        put(MediaStore.Images.Media.DISPLAY_NAME, name); put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) { put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/LumaArt"); put(MediaStore.Images.Media.IS_PENDING, 1) }
                    }
                    val u = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return@withContext null
                    contentResolver.openOutputStream(u)?.use { bmp.compress(Bitmap.CompressFormat.JPEG, 95, it) }
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) { values.clear(); values.put(MediaStore.Images.Media.IS_PENDING, 0); contentResolver.update(u, values, null, null) }
                    u
                }
            }
            if (uri == null) return@launch
            if (openInEditor) startActivity(Intent(this@CollageActivity, EditorActivity::class.java).apply { putExtra(EditorActivity.EXTRA_IMAGE_URI, uri.toString()) })
            else Toast.makeText(this@CollageActivity, "Collage saved to Pictures/LumaArt", Toast.LENGTH_LONG).show()
        }
    }
}
