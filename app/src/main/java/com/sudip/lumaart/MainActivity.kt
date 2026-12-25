package com.sudip.lumaart

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import com.sudip.lumaart.databinding.ActivityMainBinding
import java.io.File

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private var pendingCameraUri: Uri? = null
    private var openTabName: String? = null

    private val pickMediaLauncher = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) openEditor(uri)
    }
    private val legacyGalleryLauncher = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) openEditor(uri)
    }
    private val takePhotoLauncher = registerForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val uri = pendingCameraUri
        if (ok && uri != null) openEditor(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        val launch = { tab: String? ->
            openTabName = tab
            try { pickMediaLauncher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
            catch (_: Exception) { legacyGalleryLauncher.launch("image/*") }
        }

        binding.btnPickGallery.setOnClickListener { launch(null) }
        binding.qaEdit.setOnClickListener { launch(null) }
        binding.qaAi.setOnClickListener { launch("AI") }
        binding.qaCamera.setOnClickListener {
            openTabName = null
            val dir = File(cacheDir, "camera").apply { mkdirs() }
            val f = File(dir, "capture_${System.currentTimeMillis()}.jpg")
            val uri = FileProvider.getUriForFile(this, "${packageName}.fileprovider", f)
            pendingCameraUri = uri; takePhotoLauncher.launch(uri)
        }
        binding.qaCollage.setOnClickListener { startActivity(Intent(this, CollageActivity::class.java)) }
    }

    private fun openEditor(uri: Uri) {
        startActivity(Intent(this, EditorActivity::class.java).apply {
            putExtra(EditorActivity.EXTRA_IMAGE_URI, uri.toString())
            putExtra(EditorActivity.EXTRA_OPEN_TAB, openTabName)
        })
    }
}
