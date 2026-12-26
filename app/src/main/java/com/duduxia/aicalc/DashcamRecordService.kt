package com.duduxia.aicalc

import android.Manifest
import android.app.*
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.hardware.camera2.CameraCharacteristics
import android.os.*
import android.service.quicksettings.TileService
import android.util.Log
import androidx.annotation.OptIn
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.CameraSelector
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.*
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import java.io.File
import java.text.SimpleDateFormat
import java.util.*

class DashcamRecordService : LifecycleService() {

    companion object {
        const val ACTION_START = "com.duduxia.aicalc.ACTION_START"
        const val ACTION_STOP_AND_SAVE = "com.duduxia.aicalc.ACTION_STOP_AND_SAVE"

        const val EXTRA_LENS_TYPE = "extra_lens_type"
        const val EXTRA_DURATION_MIN = "extra_duration_min"
        const val EXTRA_FOLDER_PATH = "extra_folder_path"
        const val EXTRA_FILE_EXT = "extra_file_ext"

        const val CHANNEL_ID = "dashcam_record_channel"
        const val NOTIFICATION_ID = 10086
        private const val MIN_FREE_SPACE_BYTES = 1024L * 1024L * 1024L

        var isRecording = false
            private set
        var previewSurfaceProvider: Preview.SurfaceProvider? = null
    }

    private var cameraProvider: ProcessCameraProvider? = null
    private var videoCapture: VideoCapture<Recorder>? = null
    private var activeRecording: Recording? = null

    private var lensType: String = "WIDE"
    private var segmentMinutes: Int = 3
    private var customFolderPath: String = "DashcamVideos"
    private var fileExtension: String = ".MP4"

    private val handler = Handler(Looper.getMainLooper())
    private var wakeLock: PowerManager.WakeLock? = null

    private val segmentRunnable = object : Runnable {
        override fun run() {
            if (isRecording) {
                Log.i("DashcamService", "达到切片时长 (${segmentMinutes}分钟)，切换下一段")
                startNewSegment()
                handler.postDelayed(this, segmentMinutes * 60 * 1000L)
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Dashcam::RecordWakeLock").apply {
            acquire(12 * 60 * 60 * 1000L)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        when (intent?.action) {
            ACTION_START -> {
                lensType = intent.getStringExtra(EXTRA_LENS_TYPE) ?: "WIDE"
                segmentMinutes = intent.getIntExtra(EXTRA_DURATION_MIN, 3)
                customFolderPath = intent.getStringExtra(EXTRA_FOLDER_PATH)
                    ?.trim()?.ifEmpty { "DashcamVideos" } ?: "DashcamVideos"

                val rawExt = intent.getStringExtra(EXTRA_FILE_EXT)?.trim().orEmpty()
                fileExtension = normalizeExtension(rawExt)

                startForegroundNotification()
                setupCameraAndRecord()
            }
            ACTION_STOP_AND_SAVE -> {
                stopAndSaveAll()
            }
        }
        return START_STICKY
    }

    private fun normalizeExtension(raw: String): String {
        val cleaned = raw.replace(Regex("[^a-zA-Z0-9.]"), "")
        if (cleaned.isEmpty()) return ".MP4"
        return if (cleaned.startsWith(".")) cleaned else ".$cleaned"
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "运行中",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "运行中"
                setShowBadge(true)
            }
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(channel)
        }
    }

    private fun startForegroundNotification() {
        val openAppIntent = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = Intent(this, DashcamRecordService::class.java).apply {
            action = ACTION_STOP_AND_SAVE
        }
        val stopPendingIntent = PendingIntent.getService(
            this, 1, stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setContentTitle("运行中")
            .setContentText("循环: ${segmentMinutes}分钟 | 路径: Movies/$customFolderPath (*$fileExtension)")
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setContentIntent(openAppIntent)
            .addAction(
                android.R.drawable.ic_media_pause,
                "停止并保存",
                stopPendingIntent
            )
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }
private fun setupCameraAndRecord() {
        val cameraProviderFuture = ProcessCameraProvider.getInstance(this)
        cameraProviderFuture.addListener({
            cameraProvider = cameraProviderFuture.get()
            bindCameraUseCases()
        }, ContextCompat.getMainExecutor(this))
    }

    private fun bindCameraUseCases() {
        val provider = cameraProvider ?: return
        provider.unbindAll()

        val cameraSelector = buildCameraSelector(lensType)

        val preview = Preview.Builder().build().also {
            previewSurfaceProvider?.let { surface -> it.setSurfaceProvider(surface) }
        }

        val recorder = Recorder.Builder()
            .setQualitySelector(
                QualitySelector.from(
                    Quality.FHD,
                    FallbackStrategy.lowerQualityOrHigherThan(Quality.HD)
                )
            )
            .build()
        videoCapture = VideoCapture.withOutput(recorder)

        try {
            if (previewSurfaceProvider != null) {
                provider.bindToLifecycle(this, cameraSelector, preview, videoCapture)
            } else {
                provider.bindToLifecycle(this, cameraSelector, videoCapture)
            }
            isRecording = true
            requestTileRefresh()
            startNewSegment()
            handler.removeCallbacks(segmentRunnable)
            handler.postDelayed(segmentRunnable, segmentMinutes * 60 * 1000L)
        } catch (e: Exception) {
            Log.e("DashcamService", "绑定失败: ${e.message}", e)
        }
    }

    @OptIn(ExperimentalCamera2Interop::class)
    private fun buildCameraSelector(type: String): CameraSelector {
        return when (type) {
            "FRONT" -> CameraSelector.DEFAULT_FRONT_CAMERA
            "WIDE" -> {
                CameraSelector.Builder()
                    .requireLensFacing(CameraSelector.LENS_FACING_BACK)
                    .addCameraFilter { cameraInfos ->
                        val widest = cameraInfos.minByOrNull { info ->
                            val c2Info = Camera2CameraInfo.from(info)
                            val focalLengths = c2Info.getCameraCharacteristic(
                                CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS
                            )
                            focalLengths?.minOrNull() ?: Float.MAX_VALUE
                        }
                        if (widest != null) listOf(widest) else cameraInfos
                    }
                    .build()
            }
            else -> CameraSelector.DEFAULT_BACK_CAMERA
        }
    }

    private fun startNewSegment() {
        activeRecording?.stop()
        activeRecording = null

        val outputDir = getOrCreateSaveDirectory()
        cleanOldFilesIfLowSpace(outputDir)

        val timeStamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(Date())
        val videoFile = File(outputDir, "REC_${timeStamp}${fileExtension}")
        val fileOutputOptions = FileOutputOptions.Builder(videoFile).build()

        val pendingRecording = videoCapture?.output
            ?.prepareRecording(this, fileOutputOptions)
            ?.apply {
                if (ActivityCompat.checkSelfPermission(
                        this@DashcamRecordService,
                        Manifest.permission.RECORD_AUDIO
                    ) == PackageManager.PERMISSION_GRANTED
                ) {
                    withAudioEnabled()
                }
            }

        activeRecording = pendingRecording?.start(ContextCompat.getMainExecutor(this)) { event ->
            if (event is VideoRecordEvent.Finalize) {
                if (event.hasError()) {
                    Log.e("DashcamService", "保存异常: ${event.error}")
                } else {
                    Log.i("DashcamService", "已保存: ${videoFile.absolutePath}")
                }
            }
        }
    }

    private fun getOrCreateSaveDirectory(): File {
        val moviesDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES)
        val cleanSubPath = customFolderPath.trimStart('/', '\\')
        val targetDir = File(moviesDir, cleanSubPath)
        if (!targetDir.exists()) {
            targetDir.mkdirs()
        }
        return targetDir
    }

    private fun cleanOldFilesIfLowSpace(dir: File) {
        val files = dir.listFiles { file ->
            file.isFile && file.name.startsWith("REC_")
        }?.sortedBy { it.lastModified() }?.toMutableList() ?: return

        while (dir.usableSpace < MIN_FREE_SPACE_BYTES && files.size > 1) {
            val oldest = files.removeAt(0)
            if (oldest.delete()) {
                Log.w("DashcamService", "空间不足，覆盖删除: ${oldest.name}")
            }
        }
    }

    private fun requestTileRefresh() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            TileService.requestListeningState(
                this,
                ComponentName(this, DashcamTileService::class.java)
            )
        }
    }

    private fun stopAndSaveAll() {
        isRecording = false
        handler.removeCallbacks(segmentRunnable)
        activeRecording?.stop()
        activeRecording = null
        cameraProvider?.unbindAll()
        requestTileRefresh()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        if (isRecording) {
            activeRecording?.stop()
            isRecording = false
            requestTileRefresh()
        }
        handler.removeCallbacks(segmentRunnable)
        wakeLock?.let { if (it.isHeld) it.release() }
        super.onDestroy()
    }
}

class SystemEventReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action == Intent.ACTION_SHUTDOWN ||
            action == "android.intent.action.QUICKBOOT_POWEROFF" ||
            action == "com.htc.intent.action.QUICKBOOT_POWEROFF" ||
            action == Intent.ACTION_BATTERY_LOW
        ) {
            Log.w("SystemEventReceiver", "收到系统事件 ($action)，立即停存！")
            if (DashcamRecordService.isRecording) {
                val stopIntent = Intent(context, DashcamRecordService::class.java).apply {
                    this.action = DashcamRecordService.ACTION_STOP_AND_SAVE
                }
                context.startService(stopIntent)
            }
        }
    }
}
