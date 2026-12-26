package com.duduxia.aicalc

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat

class MainActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_SHORTCUT_CMD = "extra_shortcut_cmd"
        const val EXTRA_SHORTCUT_LENS = "extra_shortcut_lens"

        const val CMD_START_LENS = "cmd_start_lens"
        const val CMD_START_DEFAULT = "cmd_start_default"
        const val CMD_STOP_SAVE = "cmd_stop_save"
    }

    private lateinit var previewView: PreviewView
    private lateinit var etFolderPath: EditText
    private lateinit var etFileExt: EditText
    private lateinit var rgLens: RadioGroup
    private lateinit var rgDuration: RadioGroup
    private lateinit var btnToggleRecord: Button

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val cameraGranted = results[Manifest.permission.CAMERA] == true
        val audioGranted = results[Manifest.permission.RECORD_AUDIO] == true
        if (cameraGranted && audioGranted) {
            startDashcamService()
        } else {
            Toast.makeText(this, "请授予权限", Toast.LENGTH_LONG).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setupUi()
        restorePrefs()
        handleShortcutIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleShortcutIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        DashcamRecordService.previewSurfaceProvider = previewView.surfaceProvider
        updateButtonState()
    }

    override fun onPause() {
        super.onPause()
        DashcamRecordService.previewSurfaceProvider = null
    }

    private fun handleShortcutIntent(intent: Intent?) {
        val cmd = intent?.getStringExtra(EXTRA_SHORTCUT_CMD) ?: return
        intent.removeExtra(EXTRA_SHORTCUT_CMD)

        when (cmd) {
            CMD_START_LENS -> {
                val lens = intent.getStringExtra(EXTRA_SHORTCUT_LENS) ?: "WIDE"
                selectLensRadio(lens)
                checkPermissionsAndStart()
            }
            CMD_START_DEFAULT -> {
                checkPermissionsAndStart()
            }
            CMD_STOP_SAVE -> {
                stopDashcamService()
            }
        }
    }

    private fun selectLensRadio(lens: String) {
        when (lens) {
            "WIDE" -> rgLens.check(101)
            "BACK" -> rgLens.check(102)
            "FRONT" -> rgLens.check(103)
        }
    }

    private fun setupUi() {
        val rootLayout = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(24, 24, 24, 24)
        }

        previewView = PreviewView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                0,
                LinearLayout.LayoutParams.MATCH_PARENT,
                1.25f
            )
        }
        rootLayout.addView(previewView)

        val controlScroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                0,
                LinearLayout.LayoutParams.MATCH_PARENT,
                1f
            ).apply {
                marginStart = 24
            }
        }
        val controlPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }

        controlPanel.addView(TextView(this).apply {
            text = "文件夹路径 (位于 Movies/ 下):"
        })
        etFolderPath = EditText(this).apply {
            hint = "例如: DashcamVideos 或 Car/2026"
            setText("DashcamVideos")
        }
        controlPanel.addView(etFolderPath)

        controlPanel.addView(TextView(this).apply {
            text = "\n自定义文件:"
        })
        etFileExt = EditText(this).apply {
            hint = "默认: .MP4"
            setText(".MP4")
        }
        controlPanel.addView(etFileExt)

        controlPanel.addView(TextView(this).apply {
            text = "\n选:"
        })
        rgLens = RadioGroup(this).apply {
            orientation = RadioGroup.HORIZONTAL
            addView(RadioButton(context).apply { id = 102; text = "后"; isChecked = true })
            addView(RadioButton(context).apply { id = 101; text = "广" })
            addView(RadioButton(context).apply { id = 103; text = "前" })
        }
        controlPanel.addView(rgLens)
controlPanel.addView(TextView(this).apply {
            text = "\n切片时长:"
        })
        rgDuration = RadioGroup(this).apply {
            orientation = RadioGroup.HORIZONTAL
            addView(RadioButton(context).apply { id = 1; text = "1分钟" })
            addView(RadioButton(context).apply { id = 3; text = "3分钟"; isChecked = true })
            addView(RadioButton(context).apply { id = 5; text = "5分钟" })
            addView(RadioButton(context).apply { id = 10; text = "10分钟" })
        }
        controlPanel.addView(rgDuration)

        btnToggleRecord = Button(this).apply {
            text = "开始"
            setOnClickListener {
                if (DashcamRecordService.isRecording) {
                    stopDashcamService()
                } else {
                    checkPermissionsAndStart()
                }
            }
        }
        controlPanel.addView(btnToggleRecord)

        controlScroll.addView(controlPanel)
        rootLayout.addView(controlScroll)
        setContentView(rootLayout)
    }

    private fun checkPermissionsAndStart() {
        val perms = mutableListOf(
            Manifest.permission.CAMERA,
            Manifest.permission.RECORD_AUDIO
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            perms.add(Manifest.permission.POST_NOTIFICATIONS)
        }

        val needRequest = perms.any {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }

        if (needRequest) {
            permissionLauncher.launch(perms.toTypedArray())
        } else {
            startDashcamService()
        }
    }

    private fun startDashcamService() {
        val lensType = when (rgLens.checkedRadioButtonId) {
            101 -> "WIDE"
            102 -> "BACK"
            else -> "FRONT"
        }
        val durationMin = rgDuration.checkedRadioButtonId.takeIf { it in listOf(1, 3, 5, 10) } ?: 3
        val folderPath = etFolderPath.text.toString().trim().ifEmpty { "DashcamVideos" }
        val fileExt = etFileExt.text.toString().trim().ifEmpty { ".MP4" }

        savePrefs(lensType, durationMin, folderPath, fileExt)
        DashcamRecordService.previewSurfaceProvider = previewView.surfaceProvider

        val intent = Intent(this, DashcamRecordService::class.java).apply {
            action = DashcamRecordService.ACTION_START
            putExtra(DashcamRecordService.EXTRA_LENS_TYPE, lensType)
            putExtra(DashcamRecordService.EXTRA_DURATION_MIN, durationMin)
            putExtra(DashcamRecordService.EXTRA_FOLDER_PATH, folderPath)
            putExtra(DashcamRecordService.EXTRA_FILE_EXT, fileExt)
        }
        ContextCompat.startForegroundService(this, intent)

        btnToggleRecord.postDelayed({ updateButtonState() }, 300)
    }

    private fun stopDashcamService() {
        val intent = Intent(this, DashcamRecordService::class.java).apply {
            action = DashcamRecordService.ACTION_STOP_AND_SAVE
        }
        startService(intent)
        btnToggleRecord.postDelayed({ updateButtonState() }, 300)
    }

    private fun updateButtonState() {
        btnToggleRecord.text = if (DashcamRecordService.isRecording) {
            "停存"
        } else {
            "开始"
        }
    }

    private fun savePrefs(lens: String, duration: Int, folder: String, ext: String) {
        getSharedPreferences("dashcam_prefs", MODE_PRIVATE).edit()
            .putString("lens", lens)
            .putInt("duration", duration)
            .putString("folder", folder)
            .putString("ext", ext)
            .apply()
    }

    private fun restorePrefs() {
        val prefs = getSharedPreferences("dashcam_prefs", MODE_PRIVATE)
        etFolderPath.setText(prefs.getString("folder", "DashcamVideos"))
        etFileExt.setText(prefs.getString("ext", ".MP4"))
        selectLensRadio(prefs.getString("lens", "WIDE") ?: "WIDE")
        rgDuration.check(prefs.getInt("duration", 3))
    }
}
