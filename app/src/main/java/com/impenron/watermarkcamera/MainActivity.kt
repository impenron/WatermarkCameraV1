package com.impenron.watermarkcamera

import android.Manifest
import android.content.ContentValues
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

class MainActivity : ComponentActivity() {
    private lateinit var previewView: PreviewView
    private lateinit var cameraExecutor: ExecutorService
    private var imageCapture: ImageCapture? = null
    private var watermarkStyle = 0

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) startCamera() else toast("需要相机权限才能拍照")
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        cameraExecutor = Executors.newSingleThreadExecutor()
        buildUi()
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED) startCamera()
        else permissionLauncher.launch(Manifest.permission.CAMERA)
    }

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.BLACK)
        }
        previewView = PreviewView(this).apply {
            scaleType = PreviewView.ScaleType.FILL_CENTER
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
            )
        }
        root.addView(previewView)
        val watermark = TextView(this).apply {
            text = watermarkLabel()
            textSize = 16f
            setTextColor(Color.WHITE)
            setPadding(18, 12, 18, 12)
            setBackgroundColor(0x66000000)
            gravity = Gravity.CENTER
        }
        root.addView(watermark, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ))
        val controls = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(12, 16, 12, 22)
            setBackgroundColor(Color.BLACK)
        }
        val styleButton = Button(this).apply {
            text = "切换水印"
            setOnClickListener {
                watermarkStyle = (watermarkStyle + 1) % 3
                watermark.text = watermarkLabel()
            }
        }
        val captureButton = Button(this).apply {
            text = "拍照"
            textSize = 18f
            setOnClickListener { takePhoto() }
        }
        controls.addView(styleButton, LinearLayout.LayoutParams(0, 58, 1f))
        controls.addView(captureButton, LinearLayout.LayoutParams(0, 58, 1f))
        root.addView(controls)
        setContentView(root)
    }

    private fun watermarkLabel(): String {
        val time = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date())
        return when (watermarkStyle) {
            0 -> "$time  |  水印相机"
            1 -> "实景记录  |  $time"
            else -> "自定义记录  |  $time"
        }
    }

    private fun startCamera() {
        val providerFuture = ProcessCameraProvider.getInstance(this)
        providerFuture.addListener({
            val provider = providerFuture.get()
            val preview = Preview.Builder().build().also {
                it.setSurfaceProvider(previewView.surfaceProvider)
            }
            imageCapture = ImageCapture.Builder()
                .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY).build()
            try {
                provider.unbindAll()
                provider.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, preview, imageCapture)
            } catch (e: Exception) {
                toast("相机启动失败：${e.localizedMessage}")
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun takePhoto() {
        val capture = imageCapture ?: run { toast("相机尚未准备好"); return }
        val temp = File(cacheDir, "capture_${System.currentTimeMillis()}.jpg")
        val options = ImageCapture.OutputFileOptions.Builder(temp).build()
        capture.takePicture(options, cameraExecutor, object : ImageCapture.OnImageSavedCallback {
            override fun onError(exception: ImageCaptureException) {
                runOnUiThread { toast("拍照失败：${exception.message}") }
            }
            override fun onImageSaved(output: ImageCapture.OutputFileResults) {
                try {
                    val bitmap = BitmapFactory.decodeFile(temp.absolutePath)
                        ?: throw IllegalStateException("无法读取照片")
                    val mutable = bitmap.copy(android.graphics.Bitmap.Config.ARGB_8888, true)
                    val canvas = Canvas(mutable)
                    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        color = Color.WHITE
                        textSize = (mutable.width * 0.035f).coerceAtLeast(28f)
                        setShadowLayer(4f, 2f, 2f, Color.BLACK)
                    }
                    val label = watermarkLabel()
                    val bounds = Rect()
                    paint.getTextBounds(label, 0, label.length, bounds)
                    val y = mutable.height - 36f
                    val bg = Paint().apply { color = 0x77000000 }
                    canvas.drawRect(0f, y - bounds.height() - 24f, mutable.width.toFloat(), mutable.height.toFloat(), bg)
                    canvas.drawText(label, 28f, y - 8f, paint)
                    val name = "Watermark_${System.currentTimeMillis()}.jpg"
                    val values = ContentValues().apply {
                        put(MediaStore.Images.Media.DISPLAY_NAME, name)
                        put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
                            put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/WatermarkCamera")
                    }
                    val uri: Uri = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                        ?: throw IllegalStateException("无法创建相册文件")
                    contentResolver.openOutputStream(uri)?.use { stream ->
                        if (!mutable.compress(android.graphics.Bitmap.CompressFormat.JPEG, 95, stream))
                            throw IllegalStateException("照片保存失败")
                    } ?: throw IllegalStateException("无法写入相册")
                    bitmap.recycle()
                    mutable.recycle()
                    temp.delete()
                    runOnUiThread { toast("已保存到相册：$name") }
                } catch (e: Exception) {
                    temp.delete()
                    runOnUiThread { toast("保存失败：${e.localizedMessage}") }
                }
            }
        })
    }

    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_SHORT).show()

    override fun onDestroy() {
        super.onDestroy()
        cameraExecutor.shutdown()
    }
}
