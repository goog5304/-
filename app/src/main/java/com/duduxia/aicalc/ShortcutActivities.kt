package com.duduxia.aicalc

import android.app.Activity
import android.content.Intent
import android.os.Bundle

abstract class BaseShortcutActivity(
    private val targetCommand: String,
    private val targetLens: String? = null
) : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(MainActivity.EXTRA_SHORTCUT_CMD, targetCommand)
            targetLens?.let { putExtra(MainActivity.EXTRA_SHORTCUT_LENS, it) }
        }
        startActivity(intent)
        finish()
    }
}

class QianActivity : BaseShortcutActivity(MainActivity.CMD_START_LENS, "FRONT")
class HouActivity : BaseShortcutActivity(MainActivity.CMD_START_LENS, "BACK")
class GuangActivity : BaseShortcutActivity(MainActivity.CMD_START_LENS, "WIDE")
class StopActivity : BaseShortcutActivity(MainActivity.CMD_STOP_SAVE)
