package com.impenron.watermarkcamera

import android.Manifest
import android.content.ContentValues
import android.content.pm.PackageManager
import android.graphics.*
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.*
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.*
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
    private lateinit var cameraExecutor: ExecutorService
    private lateinit var previewView: PreviewView
    private lateinit var overlay: TextView
    private lateinit var prefs: android.content.SharedPreferences
    private var imageCapture: ImageCapture? = null
    private var camera: androidx.camera.core.Camera? = null
    private var frontCamera = false
    private var torchOn = false
    private var watermarkMode = 0
    private var countdownSeconds = 0
    private var locationText = "地点未设置"
    private var remark = "考勤打卡"
    private var showTime = true
    private var showLocation = true
    private var showCoordinates = false
    private var showWeather = false
    private var showRemark = true
    private var saveOriginal = false
    private var logoEnabled = true
    private var shutterSound = true

    private val cameraPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        if (it) startCamera() else toast("需要相机权限才能使用")
    }
    private val locationPermission = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (it.values.any { granted -> granted }) updateLocation()
        else toast("未授予定位权限，将使用手动地点")
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        cameraExecutor = Executors.newSingleThreadExecutor()
        prefs = getSharedPreferences("camera_settings", MODE_PRIVATE)
        loadPrefs()
        buildCameraUi()
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) startCamera()
        else cameraPermission.launch(Manifest.permission.CAMERA)
    }

    private fun loadPrefs() {
        showTime = prefs.getBoolean("time", true)
        showLocation = prefs.getBoolean("location", true)
        showCoordinates = prefs.getBoolean("coordinates", false)
        showWeather = prefs.getBoolean("weather", false)
        showRemark = prefs.getBoolean("remark_on", true)
        remark = prefs.getString("remark_text", "白班17#彭荣") ?: "白班17#彭荣"
        locationText = prefs.getString("location_text", "地点未设置") ?: "地点未设置"
        saveOriginal = prefs.getBoolean("original", false)
        logoEnabled = prefs.getBoolean("logo", true)
        shutterSound = prefs.getBoolean("sound", true)
    }

    private fun buildCameraUi() {
        if (resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE) {
            buildLandscapeCameraUi()
        } else {
            buildPortraitCameraUi()
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun buildLandscapeCameraUi() {
        val navy = Color.rgb(10, 16, 29)
        val panel = Color.rgb(17, 25, 42)
        val accent = Color.rgb(255, 153, 45)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(navy)
        }

        val frame = FrameLayout(this)
        previewView = PreviewView(this).apply { scaleType = PreviewView.ScaleType.FILL_CENTER }
        frame.addView(previewView, FrameLayout.LayoutParams(-1, -1))
        val focus = TextView(this).apply {
            text = "＋"; textSize = 32f; setTextColor(0xAAFFFFFF.toInt()); gravity = Gravity.CENTER
        }
        frame.addView(focus, FrameLayout.LayoutParams(dp(64), dp(64), Gravity.CENTER))
        overlay = TextView(this).apply {
            setTextColor(Color.WHITE); textSize = 12f; setPadding(dp(14), dp(10), dp(14), dp(10))
            setLineSpacing(dp(2).toFloat(), 1f)
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(0xCC111827.toInt()); cornerRadius = dp(14).toFloat()
                setStroke(1, 0x55FFFFFF)
            }
            text = watermarkText()
        }
        val overlayParams = FrameLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM)
        overlayParams.setMargins(dp(12), 0, dp(12), dp(12))
        frame.addView(overlay, overlayParams)
        root.addView(frame, LinearLayout.LayoutParams(0, -1, 1f))

        val side = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(12), dp(8), dp(12), dp(8))
            setBackgroundColor(panel)
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(TextView(this).apply {
            text = "印记相机"; textSize = 17f; setTextColor(Color.WHITE)
            setTypeface(null, android.graphics.Typeface.BOLD)
        }, LinearLayout.LayoutParams(0, -2, 1f))
        header.addView(headerAction("⚙", "设置") { showSystemSettings() })
        side.addView(header, LinearLayout.LayoutParams(-1, dp(42)))

        side.addView(TextView(this).apply {
            text = "拍摄工具"; textSize = 12f; setTextColor(0xFF91A0B8.toInt())
        })
        val tools = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        tools.addView(headerAction("◷", "倒计时") { chooseCountdown() }, LinearLayout.LayoutParams(0, dp(54), 1f))
        tools.addView(headerAction(if (torchOn) "ϟ" else "⚡", "闪光灯") { toggleTorch() }, LinearLayout.LayoutParams(0, dp(54), 1f))
        tools.addView(headerAction("↻", "翻转") { frontCamera = !frontCamera; startCamera() }, LinearLayout.LayoutParams(0, dp(54), 1f))
        side.addView(tools)

        side.addView(TextView(this).apply {
            text = "水印模板"; textSize = 13f; setTextColor(Color.WHITE)
            setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding(0, dp(8), 0, dp(6))
        })
        side.addView(templateChip("考勤打卡", true) {
            watermarkMode = 0; showTime = true; showLocation = true; showRemark = true; refreshOverlay()
        })
        side.addView(templateChip("时间地点", false) {
            watermarkMode = 1; showTime = true; showLocation = true; showRemark = false; refreshOverlay()
        })
        side.addView(templateChip("简洁时间", false) {
            watermarkMode = 2; showTime = true; showLocation = false; showRemark = false; refreshOverlay()
        })
        side.addView(TextView(this).apply {
            text = "编辑水印  ›"; textSize = 12f; gravity = Gravity.CENTER
            setTextColor(0xFFFFB45C.toInt()); setPadding(0, dp(8), 0, dp(8))
            setOnClickListener { showAttendanceSettings() }
        })
        val spacer = View(this)
        side.addView(spacer, LinearLayout.LayoutParams(1, 0, 1f))

        val shutter = FrameLayout(this).apply {
            contentDescription = "拍照"
            setOnClickListener { takePhoto() }
        }
        shutter.addView(View(this).apply {
            background = android.graphics.drawable.GradientDrawable().apply {
                shape = android.graphics.drawable.GradientDrawable.OVAL
                setColor(Color.WHITE)
            }
        }, FrameLayout.LayoutParams(dp(70), dp(70), Gravity.CENTER))
        shutter.addView(View(this).apply {
            background = android.graphics.drawable.GradientDrawable().apply {
                shape = android.graphics.drawable.GradientDrawable.OVAL
                setColor(accent); setStroke(dp(3), Color.WHITE)
            }
        }, FrameLayout.LayoutParams(dp(58), dp(58), Gravity.CENTER))
        side.addView(shutter, LinearLayout.LayoutParams(-1, dp(78)))
        side.addView(bottomAction("▧", "打开相册") { openAlbum() }, LinearLayout.LayoutParams(-1, dp(44)))
        side.addView(bottomAction("⌖", "设置地点") { editLocation() }, LinearLayout.LayoutParams(-1, dp(44)))
        root.addView(side, LinearLayout.LayoutParams(dp(220), -1))
        setContentView(root)
    }

    private fun buildPortraitCameraUi() {
        val navy = Color.rgb(10, 16, 29)
        val panel = Color.rgb(17, 25, 42)
        val accent = Color.rgb(255, 153, 45)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(navy)
        }

        // Premium camera header
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(18, 10, 18, 10)
            setBackgroundColor(navy)
        }
        val brand = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        brand.addView(TextView(this).apply {
            text = "印记相机"; setTextColor(Color.WHITE); textSize = 20f
            setTypeface(null, android.graphics.Typeface.BOLD)
        })
        brand.addView(TextView(this).apply {
            text = "每一张照片，都有据可记"; setTextColor(0xFF91A0B8.toInt()); textSize = 11f
        })
        header.addView(brand, LinearLayout.LayoutParams(0, -2, 1f))
        header.addView(headerAction("◷", "倒计时") { chooseCountdown() })
        header.addView(headerAction(if (torchOn) "ϟ" else "⚡", "闪光灯") { toggleTorch() })
        header.addView(headerAction("↻", "切换") { frontCamera = !frontCamera; startCamera() })
        header.addView(headerAction("⚙", "设置") { showSystemSettings() })
        root.addView(header, LinearLayout.LayoutParams(-1, 66))

        // Live camera preview with a readable watermark preview card
        val frame = FrameLayout(this)
        previewView = PreviewView(this).apply { scaleType = PreviewView.ScaleType.FILL_CENTER }
        frame.addView(previewView, FrameLayout.LayoutParams(-1, -1))
        val focus = TextView(this).apply {
            text = "＋"; textSize = 36f; setTextColor(0xAAFFFFFF.toInt()); gravity = Gravity.CENTER
        }
        frame.addView(focus, FrameLayout.LayoutParams(76, 76, Gravity.CENTER))
        overlay = TextView(this).apply {
            setTextColor(Color.WHITE); textSize = 13f; setPadding(16, 12, 16, 12)
            setLineSpacing(3f, 1f)
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(0xCC111827.toInt()); cornerRadius = 16f * resources.displayMetrics.density
                setStroke(1, 0x55FFFFFF)
            }
            text = watermarkText()
        }
        val overlayParams = FrameLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM)
        overlayParams.setMargins(14, 0, 14, 16)
        frame.addView(overlay, overlayParams)
        root.addView(frame, LinearLayout.LayoutParams(-1, 0, 1f))

        // Template selector
        val controlPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(14, 10, 14, 12)
            setBackgroundColor(panel)
        }
        val templateHeading = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        templateHeading.addView(TextView(this).apply {
            text = "水印模板"; textSize = 14f; setTextColor(Color.WHITE)
            setTypeface(null, android.graphics.Typeface.BOLD)
        }, LinearLayout.LayoutParams(0, -2, 1f))
        templateHeading.addView(TextView(this).apply {
            text = "编辑水印  ›"; textSize = 12f; setTextColor(0xFFFFB45C.toInt())
            setOnClickListener { showAttendanceSettings() }
        })
        controlPanel.addView(templateHeading)
        val templates = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 9, 0, 10)
        }
        templates.addView(templateChip("考勤打卡", true) {
            watermarkMode = 0; showTime = true; showLocation = true; showRemark = true; refreshOverlay()
        })
        templates.addView(templateChip("时间地点", false) {
            watermarkMode = 1; showTime = true; showLocation = true; showRemark = false; refreshOverlay()
        })
        templates.addView(templateChip("简洁时间", false) {
            watermarkMode = 2; showTime = true; showLocation = false; showRemark = false; refreshOverlay()
        })
        controlPanel.addView(templates)

        // Camera shutter row: gallery / large visible shutter / switch camera
        val actions = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(2, 2, 2, 0)
        }
        actions.addView(bottomAction("▧", "相册") { openAlbum() }, LinearLayout.LayoutParams(0, 68, 1f))
        val shutterWrap = FrameLayout(this)
        val shutterOuter = View(this).apply {
            background = android.graphics.drawable.GradientDrawable().apply {
                shape = android.graphics.drawable.GradientDrawable.OVAL
                setColor(Color.WHITE)
            }
        }
        shutterWrap.addView(shutterOuter, FrameLayout.LayoutParams(72, 72, Gravity.CENTER))
        val shutterInner = View(this).apply {
            background = android.graphics.drawable.GradientDrawable().apply {
                shape = android.graphics.drawable.GradientDrawable.OVAL
                setColor(accent)
                setStroke(3, Color.WHITE)
            }
        }
        shutterWrap.addView(shutterInner, FrameLayout.LayoutParams(60, 60, Gravity.CENTER))
        shutterWrap.setOnClickListener { takePhoto() }
        shutterWrap.contentDescription = "拍照"
        actions.addView(shutterWrap, LinearLayout.LayoutParams(0, 82, 1.4f))
        actions.addView(bottomAction("⌖", "地点") { editLocation() }, LinearLayout.LayoutParams(0, 68, 1f))
        actions.addView(bottomAction("⇄", "翻转") { frontCamera = !frontCamera; startCamera() }, LinearLayout.LayoutParams(0, 68, 1f))
        controlPanel.addView(actions)
        root.addView(controlPanel, LinearLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT))
        setContentView(root)
    }

    private fun headerAction(symbol: String, label: String, action: () -> Unit): View {
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(8, 2, 8, 2)
            addView(TextView(this@MainActivity).apply {
                text = symbol; textSize = 22f; gravity = Gravity.CENTER; setTextColor(Color.WHITE)
            })
            addView(TextView(this@MainActivity).apply {
                text = label; textSize = 10f; gravity = Gravity.CENTER; setTextColor(0xFFB7C2D5.toInt())
            })
            setOnClickListener { action() }
        }
    }

    private fun bottomAction(symbol: String, label: String, action: () -> Unit): View {
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            addView(TextView(this@MainActivity).apply {
                text = symbol; textSize = 25f; gravity = Gravity.CENTER; setTextColor(Color.WHITE)
            })
            addView(TextView(this@MainActivity).apply {
                text = label; textSize = 11f; gravity = Gravity.CENTER; setTextColor(0xFFB7C2D5.toInt())
            })
            setOnClickListener { action() }
        }
    }

    private fun templateChip(label: String, selected: Boolean, action: () -> Unit): View {
        val chip = TextView(this).apply {
            text = label; textSize = 12f; gravity = Gravity.CENTER
            setPadding(14, 8, 14, 8)
            setTextColor(if (selected) Color.WHITE else 0xFFB7C2D5.toInt())
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = 30f
                setColor(if (selected) 0xFF315A91.toInt() else 0xFF263247.toInt())
                if (selected) setStroke(1, 0xFF79AFFF.toInt())
            }
            setOnClickListener { action() }
        }
        val lp = LinearLayout.LayoutParams(-2, 34)
        lp.marginEnd = 8
        chip.layoutParams = lp
        return chip
    }

    private fun weight() = LinearLayout.LayoutParams(0, 60, 1f)
    private fun tool(label: String, action: () -> Unit) = TextView(this).apply {
        text = label; gravity = Gravity.CENTER; textSize = 14f; setTextColor(Color.WHITE)
        setOnClickListener { action() }
    }

    private fun startCamera() {
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            val provider = future.get()
            val preview = Preview.Builder().setTargetRotation(previewView.display.rotation).build().also { it.setSurfaceProvider(previewView.surfaceProvider) }
            imageCapture = ImageCapture.Builder().setTargetRotation(previewView.display.rotation).setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
                .setFlashMode(if (torchOn) ImageCapture.FLASH_MODE_ON else ImageCapture.FLASH_MODE_OFF).build()
            try {
                provider.unbindAll()
                camera = provider.bindToLifecycle(this,
                    if (frontCamera) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA,
                    preview, imageCapture)
            } catch (e: Exception) { toast("相机启动失败：${e.localizedMessage}") }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun watermarkText(): String {
        val date = SimpleDateFormat("yyyy.MM.dd  EEEE", Locale.CHINA).format(Date())
        val time = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())
        return buildList {
            add("打卡记录  $time")
            if (showTime) add(date)
            if (showLocation) add(locationText)
            if (showCoordinates) add("GPS 坐标已启用")
            if (showWeather) add("天气信息暂不可用")
            if (showRemark) add("❞ $remark")
            if (logoEnabled) add("证 水印相机记录")
        }.joinToString("\n")
    }

    private fun refreshOverlay() { if (::overlay.isInitialized) overlay.text = watermarkText() }

    private fun takePhoto() {
        if (countdownSeconds > 0) {
            val seconds = countdownSeconds
            Toast.makeText(this, "${seconds} 秒后拍照", Toast.LENGTH_SHORT).show()
            android.os.Handler(mainLooper).postDelayed({ captureNow() }, seconds * 1000L)
        } else captureNow()
    }

    private fun captureNow() {
        val capture = imageCapture ?: run { toast("相机尚未准备好"); return }
        val temp = File(cacheDir, "capture_${System.currentTimeMillis()}.jpg")
        capture.takePicture(ImageCapture.OutputFileOptions.Builder(temp).build(), cameraExecutor,
            object : ImageCapture.OnImageSavedCallback {
                override fun onError(exception: ImageCaptureException) { runOnUiThread { toast("拍照失败：${exception.message}") } }
                override fun onImageSaved(output: ImageCapture.OutputFileResults) {
                    try {
                        val original = BitmapFactory.decodeFile(temp.absolutePath) ?: error("无法读取照片")
                        val mutable = original.copy(Bitmap.Config.ARGB_8888, true)
                        val canvas = Canvas(mutable)
                        val scale = mutable.width / 900f
                        val lines = watermarkText().split("\n")
                        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                            color = Color.WHITE; textSize = 28f * scale; setShadowLayer(4f, 2f, 2f, Color.BLACK)
                        }
                        val lineHeight = paint.textSize * 1.45f
                        val blockHeight = lineHeight * lines.size + 28f * scale
                        canvas.drawRect(0f, mutable.height - blockHeight, mutable.width.toFloat(), mutable.height.toFloat(),
                            Paint().apply { color = 0x77000000 })
                        lines.forEachIndexed { index, line ->
                            canvas.drawText(line, 24f * scale, mutable.height - blockHeight + lineHeight * (index + 1), paint)
                        }
                        saveBitmap(mutable, "Watermark_${System.currentTimeMillis()}.jpg")
                        if (saveOriginal) saveBitmap(original, "Original_${System.currentTimeMillis()}.jpg")
                        original.recycle(); mutable.recycle(); temp.delete()
                        runOnUiThread { toast("照片已保存到 Pictures/WatermarkCamera") }
                    } catch (e: Exception) {
                        temp.delete(); runOnUiThread { toast("保存失败：${e.localizedMessage}") }
                    }
                }
            })
    }

    private fun saveBitmap(bitmap: android.graphics.Bitmap, name: String) {
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, name); put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            if (Build.VERSION.SDK_INT >= 29) put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/WatermarkCamera")
        }
        val uri = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: error("无法创建相册文件")
        contentResolver.openOutputStream(uri)?.use {
            if (!bitmap.compress(Bitmap.CompressFormat.JPEG, 94, it)) error("照片写入失败")
        } ?: error("无法写入相册")
    }

    private fun chooseCountdown() {
        val items = arrayOf("关闭", "3 秒", "5 秒", "10 秒")
        android.app.AlertDialog.Builder(this).setTitle("倒计时").setItems(items) { _, which ->
            countdownSeconds = when (which) { 1 -> 3; 2 -> 5; 3 -> 10; else -> 0 }
        }.show()
    }
    private fun toggleTorch() {
        torchOn = !torchOn
        try { camera?.cameraControl?.enableTorch(torchOn) } catch (_: Exception) { toast("当前摄像头不支持闪光灯") }
    }
    private fun chooseWatermark() {
        val items = arrayOf("考勤打卡", "时间地点", "简洁时间")
        android.app.AlertDialog.Builder(this).setTitle("水印模板").setItems(items) { _, which ->
            watermarkMode = which
            showTime = true
            if (which == 2) { showLocation = false; showRemark = false }
            else if (which == 0) { showLocation = true; showRemark = true }
            refreshOverlay()
        }.show()
    }
    private fun chooseFilter() {
        android.app.AlertDialog.Builder(this).setTitle("滤镜").setItems(arrayOf("原图", "黑白", "暖色")) { _, which ->
            toast(if (which == 0) "已选择原图" else "滤镜预览将在后续版本完善")
        }.show()
    }
    private fun editLocation() {
        val input = EditText(this).apply { setText(locationText); hint = "输入地点名称" }
        android.app.AlertDialog.Builder(this).setTitle("地点").setView(input)
            .setPositiveButton("保存") { _, _ -> locationText = input.text.toString().ifBlank { "地点未设置" }; prefs.edit().putString("location_text", locationText).apply(); refreshOverlay() }
            .setNeutralButton("获取当前位置") { _, _ -> requestLocation() }.setNegativeButton("取消", null).show()
    }
    private fun requestLocation() {
        val permissions = arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
        if (permissions.any { ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED }) updateLocation()
        else locationPermission.launch(permissions)
    }
    @Suppress("MissingPermission")
    private fun updateLocation() {
        try {
            val manager = getSystemService(LOCATION_SERVICE) as LocationManager
            val loc: Location? = manager.getProviders(true).asSequence().mapNotNull { provider ->
                try { manager.getLastKnownLocation(provider) } catch (_: Exception) { null }
            }.maxByOrNull { it.time }
            if (loc != null) {
                locationText = String.format(Locale.getDefault(), "%.5f, %.5f", loc.latitude, loc.longitude)
                prefs.edit().putString("location_text", locationText).apply(); refreshOverlay()
                toast("已更新定位")
            } else toast("暂时没有可用定位，请到室外或手动输入地点")
        } catch (_: Exception) { toast("获取定位失败") }
    }

    private fun showSystemSettings() {
        val scroll = ScrollView(this)
        val panel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(24, 8, 24, 8) }
        scroll.addView(panel)
        fun toggle(title: String, key: String, initial: Boolean, changed: (Boolean) -> Unit) {
            val sw = Switch(this).apply { text = title; isChecked = initial; textSize = 17f; setPadding(0, 12, 0, 12)
                setOnCheckedChangeListener { _, checked -> prefs.edit().putBoolean(key, checked).apply(); changed(checked); refreshOverlay() } }
            panel.addView(sw)
        }
        panel.addView(TextView(this).apply { text = "账号与隐私\n我的账号   ›\n个人信息   ›\n隐私   ›"; textSize = 17f; setPadding(0, 12, 0, 20) })
        toggle("快门声", "sound", shutterSound) { shutterSound = it }
        toggle("拍照时保存原图", "original", saveOriginal) { saveOriginal = it }
        toggle("右下角 Logo 水印", "logo", logoEnabled) { logoEnabled = it }
        panel.addView(TextView(this).apply { text = "保存路径：Pictures/WatermarkCamera\n照片方向校正：自动\n照片分辨率：相机默认"; textSize = 16f; setPadding(0, 18, 0, 18) })
        panel.addView(Button(this).apply { text = "考勤打卡水印设置"; setOnClickListener { showAttendanceSettings() } })
        panel.addView(TextView(this).apply { text = "反馈\n使用技巧\n关于\n用户服务协议\n个人信息收集清单\n第三方信息共享清单"; textSize = 16f; setPadding(0, 18, 0, 18) })
        android.app.AlertDialog.Builder(this).setTitle("设置").setView(scroll).setPositiveButton("完成", null).show()
    }

    private fun showAttendanceSettings() {
        val panel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(24, 8, 24, 8) }
        fun toggle(label: String, key: String, value: Boolean, update: (Boolean) -> Unit) {
            panel.addView(Switch(this).apply { text = label; isChecked = value; setOnCheckedChangeListener { _, checked -> prefs.edit().putBoolean(key, checked).apply(); update(checked); refreshOverlay() } })
        }
        toggle("拍摄时间", "time", showTime) { showTime = it }
        toggle("地点", "location", showLocation) { showLocation = it }
        toggle("经纬度", "coordinates", showCoordinates) { showCoordinates = it }
        toggle("天气", "weather", showWeather) { showWeather = it }
        toggle("备注", "remark_on", showRemark) { showRemark = it }
        panel.addView(Button(this).apply { text = "编辑地点"; setOnClickListener { editLocation() } })
        panel.addView(Button(this).apply { text = "编辑备注"; setOnClickListener {
            val input = EditText(this@MainActivity).apply { setText(remark) }
            android.app.AlertDialog.Builder(this@MainActivity).setTitle("备注").setView(input)
                .setPositiveButton("保存") { _, _ -> remark = input.text.toString(); prefs.edit().putString("remark_text", remark).apply(); refreshOverlay() }.setNegativeButton("取消", null).show()
        } })
        android.app.AlertDialog.Builder(this).setTitle("考勤打卡").setView(panel).setPositiveButton("完成", null).show()
    }

    private fun openAlbum() {
        val intent = android.content.Intent(android.content.Intent.ACTION_VIEW).apply {
            setDataAndType(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, "image/*"); addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try { startActivity(intent) } catch (_: Exception) { toast("未找到相册应用") }
    }
    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    override fun onDestroy() { super.onDestroy(); cameraExecutor.shutdown() }
}
