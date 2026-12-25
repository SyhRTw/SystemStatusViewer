package com.yourname.systeminspector

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.color.MaterialColors
import com.google.android.material.progressindicator.LinearProgressIndicator
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity() {

    private lateinit var content: LinearLayout
    private lateinit var progress: LinearProgressIndicator
    private lateinit var toolbar: MaterialToolbar

    private val executor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())
    private var loadToken = 0
    private var bluetoothPermissionRequested = false

    private val bluetoothPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) refresh()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContentView(R.layout.activity_main)

        toolbar = findViewById(R.id.toolbar)
        content = findViewById(R.id.content)
        progress = findViewById(R.id.progress)

        setSupportActionBar(toolbar)
        supportActionBar?.title = getString(R.string.app_name)
        supportActionBar?.subtitle = getString(R.string.subtitle_loading)

        val root = findViewById<View>(R.id.root)
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, windowInsets ->
            val insets = windowInsets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            view.setPadding(insets.left, insets.top, insets.right, insets.bottom)
            windowInsets
        }
        ViewCompat.requestApplyInsets(root)

        refresh()
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menuInflater.inflate(R.menu.main, menu)
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        return when (item.itemId) {
            R.id.action_refresh -> {
                refresh()
                true
            }

            else -> super.onOptionsItemSelected(item)
        }
    }

    override fun onDestroy() {
        loadToken++
        executor.shutdownNow()
        mainHandler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    private fun refresh() {
        if (isFinishing || isDestroyed) return

        progress.visibility = View.VISIBLE
        supportActionBar?.subtitle = getString(R.string.subtitle_loading)

        val token = ++loadToken
        executor.execute {
            val result = runCatching {
                val props = SystemPropertiesReader.readAll()
                SystemInfoProvider(applicationContext).collect(props)
            }

            mainHandler.post {
                if (isFinishing || isDestroyed || token != loadToken) return@post

                progress.visibility = View.GONE
                result.onSuccess { sections ->
                    render(sections)
                    supportActionBar?.subtitle = getString(
                        R.string.subtitle_loaded,
                        SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())
                    )
                    requestBluetoothPermissionIfNeeded()
                }.onFailure { error ->
                    val detail = buildString {
                        append(error.javaClass.simpleName)
                        error.message?.takeIf { it.isNotBlank() }?.let {
                            append("：").append(it)
                        }
                    }
                    render(
                        listOf(
                            InfoSection(
                                "读取失败",
                                listOf(InfoRow("错误", detail, InfoTone.WARN))
                            )
                        )
                    )
                    supportActionBar?.subtitle = getString(R.string.subtitle_load_failed)
                }
            }
        }
    }

    private fun requestBluetoothPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        if (bluetoothPermissionRequested) return
        if (ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.BLUETOOTH_CONNECT
            ) == PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        bluetoothPermissionRequested = true
        bluetoothPermissionLauncher.launch(Manifest.permission.BLUETOOTH_CONNECT)
    }

    private fun render(sections: List<InfoSection>) {
        content.removeAllViews()
        sections.forEach { section ->
            val sectionView = layoutInflater.inflate(R.layout.item_section, content, false)
            sectionView.findViewById<TextView>(R.id.section_title).text = section.title
            val rowsContainer = sectionView.findViewById<LinearLayout>(R.id.section_rows)

            section.rows.forEachIndexed { index, info ->
                val rowView = layoutInflater.inflate(R.layout.item_row, rowsContainer, false)
                rowView.findViewById<TextView>(R.id.row_label).text = info.label
                val valueView = rowView.findViewById<TextView>(R.id.row_value)
                valueView.text = info.value
                valueView.setTextColor(toneColor(valueView, info.tone))
                rowView.findViewById<View>(R.id.row_divider).visibility =
                    if (index == section.rows.lastIndex) View.GONE else View.VISIBLE
                rowsContainer.addView(rowView)
            }

            content.addView(sectionView)
        }
    }

    private fun toneColor(view: View, tone: InfoTone): Int {
        val attr = when (tone) {
            InfoTone.NORMAL -> com.google.android.material.R.attr.colorOnSurface
            InfoTone.GOOD -> com.google.android.material.R.attr.colorPrimary
            InfoTone.MUTED -> com.google.android.material.R.attr.colorOnSurfaceVariant
            InfoTone.WARN -> com.google.android.material.R.attr.colorError
        }
        return MaterialColors.getColor(view, attr, Color.BLACK)
    }
}
