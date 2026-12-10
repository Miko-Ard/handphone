package com.screenanswer.island

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.google.android.material.switchmaterial.SwitchMaterial

class MainActivity : AppCompatActivity() {

    companion object {
        const val PREFS_NAME = "screen_answer_prefs"
        const val KEY_API_KEY = "api_key"
        const val KEY_MODEL = "model"
        const val KEY_BASE_URL = "base_url"
    }

    private lateinit var switchIsland: SwitchMaterial
    private lateinit var tvStatus: TextView
    private lateinit var etApiKey: EditText
    private lateinit var etModel: EditText
    private lateinit var etBaseUrl: EditText
    private var suppressSwitchEvent = false

    private val overlayPermLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        if (Settings.canDrawOverlays(this)) {
            requestScreenCapture()
        } else {
            setSwitchState(false)
            Toast.makeText(this, "Izin Overlay diperlukan untuk Dynamic Island", Toast.LENGTH_SHORT).show()
        }
    }

    private val notifPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        proceedStartFlow()
    }

    private val screenCaptureLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK && result.data != null) {
            val svcIntent = Intent(this, DynamicIslandService::class.java).apply {
                action = DynamicIslandService.ACTION_START
                putExtra(DynamicIslandService.EXTRA_RESULT_CODE, result.resultCode)
                putExtra(DynamicIslandService.EXTRA_RESULT_DATA, result.data)
            }
            ContextCompat.startForegroundService(this, svcIntent)
            setSwitchState(true)
        } else {
            setSwitchState(false)
            Toast.makeText(this, "Izin rekam layar dibatalkan", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        switchIsland = findViewById(R.id.switchIsland)
        tvStatus = findViewById(R.id.tvStatus)
        etApiKey = findViewById(R.id.etApiKey)
        etModel = findViewById(R.id.etModel)
        etBaseUrl = findViewById(R.id.etBaseUrl)
        val btnSave = findViewById<Button>(R.id.btnSave)

        val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        etApiKey.setText(prefs.getString(KEY_API_KEY, ""))
        etModel.setText(prefs.getString(KEY_MODEL, "claude-sonnet-5-5"))
        etBaseUrl.setText(prefs.getString(KEY_BASE_URL, "https://ai.geraikita.com/v1/chat/completions"))

        btnSave.setOnClickListener {
            savePrefs()
            Toast.makeText(this, "Pengaturan disimpan!", Toast.LENGTH_SHORT).show()
        }

        switchIsland.setOnCheckedChangeListener { _, isChecked ->
            if (suppressSwitchEvent) return@setOnCheckedChangeListener
            if (isChecked) {
                savePrefs()
                if (etApiKey.text.toString().isBlank()) {
                    setSwitchState(false)
                    Toast.makeText(this, "Isi API Key gk-... terlebih dahulu", Toast.LENGTH_SHORT).show()
                    return@setOnCheckedChangeListener
                }
                startIslandFlow()
            } else {
                stopIsland()
            }
        }
    }

    override fun onResume() {
        super.onResume()
        setSwitchState(DynamicIslandService.isRunning)
    }

    private fun savePrefs() {
        getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putString(KEY_API_KEY, etApiKey.text.toString().trim())
            .putString(KEY_MODEL, etModel.text.toString().trim().ifBlank { "claude-sonnet-5-5" })
            .putString(KEY_BASE_URL, etBaseUrl.text.toString().trim().ifBlank { "https://ai.geraikita.com/v1/chat/completions" })
            .apply()
    }

    private fun startIslandFlow() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            return
        }
        proceedStartFlow()
    }

    private fun proceedStartFlow() {
        if (!Settings.canDrawOverlays(this)) {
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:$packageName")
            )
            overlayPermLauncher.launch(intent)
            return
        }
        requestScreenCapture()
    }

    private fun requestScreenCapture() {
        val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        screenCaptureLauncher.launch(mpm.createScreenCaptureIntent())
    }

    private fun stopIsland() {
        stopService(Intent(this, DynamicIslandService::class.java))
        setSwitchState(false)
    }

    private fun setSwitchState(active: Boolean) {
        suppressSwitchEvent = true
        switchIsland.isChecked = active
        suppressSwitchEvent = false
        tvStatus.text = if (active) {
            "Aktif — Dynamic Island tampil di atas layar"
        } else {
            "Nonaktif — nyalakan saat ujian"
        }
    }
}
