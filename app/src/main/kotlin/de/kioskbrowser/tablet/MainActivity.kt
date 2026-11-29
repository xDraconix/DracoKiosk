package de.kioskbrowser.tablet

import android.annotation.SuppressLint
import android.app.Activity
import android.app.ActivityManager
import android.app.AlertDialog
import android.app.KeyguardManager
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.BroadcastReceiver
import android.content.Intent
import android.content.IntentFilter
import android.content.Context
import android.graphics.Color
import android.os.Build
import android.os.Handler
import android.os.Bundle
import android.os.Looper
import android.text.InputFilter
import android.text.InputType
import android.text.method.PasswordTransformationMethod
import android.util.Base64
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import android.window.OnBackInvokedDispatcher
import java.net.URI
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec
import kotlin.math.abs

class MainActivity : Activity() {
    private val preferences by lazy { getSharedPreferences("kiosk", Context.MODE_PRIVATE) }
    private lateinit var root: FrameLayout
    private lateinit var webView: WebView
    private lateinit var setup: LinearLayout
    private var sidebar: FrameLayout? = null
    private var dialog: AlertDialog? = null
    private var trackingSwipe = false
    private var startX = 0f
    private var startY = 0f
    private val idleHandler = Handler(Looper.getMainLooper())
    private val dimTimeouts = listOf(0, 30, 60, 120, 300, 600, 900, 1800)
    private val dimLabels = listOf(
        "Aus", "30 Sekunden", "1 Minute", "2 Minuten",
        "5 Minuten", "10 Minuten", "15 Minuten", "30 Minuten"
    )
    private var dimmed = false
    private var swallowingWakeTouch = false
    private var touchInProgress = false
    private var active = false
    private val dimScreen = Runnable {
        dimmed = true
        setWindowBrightness(0.01f)
    }
    private val devicePolicy by lazy { getSystemService(DevicePolicyManager::class.java) }
    private val activityManager by lazy { getSystemService(ActivityManager::class.java) }
    private val admin by lazy { ComponentName(this, KioskDeviceAdmin::class.java) }
    private val lockTaskEnabled get() = preferences.getBoolean("lock_task_enabled", false)
    private val canConfigureLockTask
        get() = devicePolicy.isDeviceOwnerApp(packageName) || devicePolicy.isLockTaskPermitted(packageName)
    private val hasPin get() = preferences.contains("pin_hash")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        webView = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            settings.setSupportMultipleWindows(false)
            webViewClient = StartPageClient()
        }
        root.addView(webView, FrameLayout.LayoutParams(-1, -1))
        setup = column().apply {
            gravity = Gravity.CENTER
            setBackgroundColor(Color.rgb(21, 28, 38))
            addView(TextView(this@MainActivity).apply {
                text = applicationInfo.loadLabel(packageManager)
                textSize = 32f
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER
            })
            addView(button("Einrichten") { showSettings(firstRun = true) })
        }
        root.addView(setup, FrameLayout.LayoutParams(-1, -1))
        setContentView(root)
        if (Build.VERSION.SDK_INT >= 33) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(
                OnBackInvokedDispatcher.PRIORITY_DEFAULT,
                ::handleBack
            )
        }
        if (hasPin) loadStartPage()
        hideSystemBars()
    }

    @Suppress("DEPRECATION")
    private fun hideSystemBars() {
        if (Build.VERSION.SDK_INT >= 30) {
            window.insetsController?.apply {
                systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                hide(WindowInsets.Type.systemBars())
            }
        } else {
            window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
                View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && dialog == null) {
            hideSystemBars()
            requestPreferredPinning()
        }
    }

    private var pinRequested = false
    private val unlockedReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == Intent.ACTION_USER_PRESENT) {
                pinRequested = false
                requestPreferredPinning()
            }
        }
    }

    override fun onStart() {
        super.onStart()
        pinRequested = false
        val filter = IntentFilter(Intent.ACTION_USER_PRESENT)
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(unlockedReceiver, filter, Context.RECEIVER_EXPORTED)
        } else {
            registerReceiver(unlockedReceiver, filter)
        }
    }

    private fun requestPreferredPinning() {
        if (!active || !hasWindowFocus() || dialog != null || isFinishing || pinRequested ||
            !preferences.getBoolean("pin_screen_enabled", false) || lockTaskEnabled ||
            getSystemService(KeyguardManager::class.java).isKeyguardLocked ||
            devicePolicy.isLockTaskPermitted(packageName) ||
            activityManager.lockTaskModeState != ActivityManager.LOCK_TASK_MODE_NONE
        ) return
        pinRequested = true
        try {
            startLockTask()
        } catch (_: RuntimeException) {
            Toast.makeText(this, R.string.pin_screen_failed, Toast.LENGTH_LONG).show()
        }
    }

    override fun onResume() {
        super.onResume()
        active = true
        resetIdleTimer()
        if (hasPin && lockTaskEnabled) activateLockTask() else requestPreferredPinning()
    }

    override fun onPause() {
        active = false
        touchInProgress = false
        swallowingWakeTouch = false
        trackingSwipe = false
        resetIdleTimer()
        super.onPause()
    }

    private fun activateLockTask() {
        if (getSystemService(KeyguardManager::class.java).isDeviceLocked ||
            activityManager.lockTaskModeState == ActivityManager.LOCK_TASK_MODE_LOCKED
        ) return

        val started = try {
            if (devicePolicy.isDeviceOwnerApp(packageName)) {
                val allowlist = devicePolicy.getLockTaskPackages(admin)
                if (packageName !in allowlist) {
                    devicePolicy.setLockTaskPackages(admin, allowlist + packageName)
                }
                devicePolicy.setLockTaskFeatures(admin, DevicePolicyManager.LOCK_TASK_FEATURE_NONE)
            }
            if (devicePolicy.isLockTaskPermitted(packageName)) {
                startLockTask()
                true
            } else {
                false
            }
        } catch (_: SecurityException) {
            false
        } catch (_: IllegalStateException) {
            false
        }
        if (!started) {
            preferences.edit().putBoolean("lock_task_enabled", false).apply()
            Toast.makeText(this, R.string.lock_task_start_failed, Toast.LENGTH_LONG).show()
        }
    }

    private fun exitLockTask(): Boolean {
        if (activityManager.lockTaskModeState == ActivityManager.LOCK_TASK_MODE_NONE) return true
        return try {
            stopLockTask()
            true
        } catch (_: SecurityException) {
            Toast.makeText(this, R.string.lock_task_stop_failed, Toast.LENGTH_LONG).show()
            false
        } catch (_: IllegalStateException) {
            Toast.makeText(this, R.string.lock_task_stop_failed, Toast.LENGTH_LONG).show()
            false
        }
    }

    private fun resetIdleTimer() {
        idleHandler.removeCallbacks(dimScreen)
        if (dimmed) {
            dimmed = false
            setWindowBrightness(WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE)
        }
        val delaySeconds = preferences.getInt("dim_timeout_seconds", 0)
        if (active && !touchInProgress && hasPin && dialog == null && sidebar == null && delaySeconds > 0) {
            idleHandler.postDelayed(dimScreen, delaySeconds * 1000L)
        }
    }

    private fun setWindowBrightness(brightness: Float) {
        window.attributes = window.attributes.apply { screenBrightness = brightness }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN) resetIdleTimer()
        return super.dispatchKeyEvent(event)
    }

    override fun onStop() {
        unregisterReceiver(unlockedReceiver)
        dialog?.dismiss()
        closeSidebar()
        super.onStop()
    }

    override fun onDestroy() {
        root.removeView(webView)
        webView.destroy()
        super.onDestroy()
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                touchInProgress = true
                swallowingWakeTouch = dimmed
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> touchInProgress = false
        }
        resetIdleTimer()
        if (swallowingWakeTouch) {
            if (event.actionMasked == MotionEvent.ACTION_UP ||
                event.actionMasked == MotionEvent.ACTION_CANCEL
            ) {
                swallowingWakeTouch = false
            }
            return true
        }
        val canOpen = hasPin && sidebar == null && dialog == null
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                startX = event.x
                startY = event.y
                trackingSwipe = canOpen && startX <= dp(56)
            }
            MotionEvent.ACTION_MOVE -> if (trackingSwipe && canOpen) {
                val dx = event.x - startX
                val dy = abs(event.y - startY)
                if (dy > dp(32) && dy > dx) trackingSwipe = false
                if (dx >= dp(72) && dx > dy * 1.5f) {
                    trackingSwipe = false
                    touchInProgress = false
                    val cancel = MotionEvent.obtain(event)
                    cancel.action = MotionEvent.ACTION_CANCEL
                    super.dispatchTouchEvent(cancel)
                    cancel.recycle()
                    requestPin()
                    return true
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN ->
                trackingSwipe = false
        }
        return super.dispatchTouchEvent(event)
    }

    // Android 12 and earlier dispatch back through the Activity.
    @SuppressLint("GestureBackNavigation")
    @Deprecated("Used on Android 12 and earlier")
    override fun onBackPressed() = handleBack()

    private fun handleBack() {
        if (sidebar != null) closeSidebar()
        else if (hasPin && webView.canGoBack()) webView.goBack()
    }

    private fun requestPin() {
        val field = pinField("Vierstellige PIN")
        showForm("Seitenleiste entsperren", "Entsperren", column().apply { addView(field) }) {
            val now = System.currentTimeMillis()
            val remaining = preferences.getLong("pin_retry_at", 0L) - now
            if (remaining > 0) {
                field.error = "Erneut versuchen in ${(remaining + 999) / 1000} Sekunden."
                return@showForm false
            }
            val pin = field.text.toString()
            if (!isPin(pin)) {
                field.error = "Bitte genau vier Ziffern eingeben."
                return@showForm false
            }
            val salt = Base64.decode(preferences.getString("pin_salt", ""), Base64.NO_WRAP)
            val expected = Base64.decode(preferences.getString("pin_hash", ""), Base64.NO_WRAP)
            if (!MessageDigest.isEqual(expected, derivePin(pin, salt))) {
                val failures = preferences.getInt("pin_failures", 0) + 1
                preferences.edit().apply {
                    putInt("pin_failures", failures % 5)
                    if (failures >= 5) putLong("pin_retry_at", now + 30_000)
                }.apply()
                field.text.clear()
                field.error = if (failures >= 5) "Bitte 30 Sekunden warten." else "PIN ist falsch."
                return@showForm false
            }
            preferences.edit().remove("pin_failures").remove("pin_retry_at").apply()
            openSidebar()
            true
        }
        field.requestFocus()
    }

    private fun openSidebar() {
        val overlay = FrameLayout(this).apply {
            setBackgroundColor(0x99000000.toInt())
            setOnClickListener { closeSidebar() }
        }
        val panel = column().apply {
            setBackgroundColor(Color.WHITE)
            isClickable = true
            addView(TextView(this@MainActivity).apply {
                text = applicationInfo.loadLabel(packageManager)
                textSize = 24f
                setTextColor(Color.BLACK)
                setPadding(0, 0, 0, dp(16))
            })
            addView(button("Einstellungen") {
                closeSidebar()
                showSettings(firstRun = false)
            })
            addView(button("Beenden") {
                if (exitLockTask()) {
                    closeSidebar()
                    finishAndRemoveTask()
                }
            })
        }
        val width = minOf(dp(300), root.width * 4 / 5)
        overlay.addView(panel, FrameLayout.LayoutParams(width, -1, Gravity.START))
        root.addView(overlay, FrameLayout.LayoutParams(-1, -1))
        sidebar = overlay
        resetIdleTimer()
    }

    private fun closeSidebar() {
        sidebar?.let { root.removeView(it) }
        sidebar = null
        resetIdleTimer()
    }

    private fun showSettings(firstRun: Boolean) {
        val originalUrl = preferences.getString("url", "").orEmpty()
        val urlField = EditText(this).apply {
            hint = "Webseiten-URL"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            setSingleLine()
            setText(originalUrl)
        }
        val newPin = pinField(if (firstRun) "Vierstellige PIN" else "Neue PIN (optional)")
        val confirmation = pinField("PIN wiederholen")
        val dimSelector = Spinner(this).apply {
            adapter = ArrayAdapter(
                this@MainActivity, android.R.layout.simple_spinner_item, dimLabels
            ).also { it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
            setSelection(dimTimeouts.indexOf(preferences.getInt("dim_timeout_seconds", 0)).coerceAtLeast(0))
        }
        val lockTaskAvailable = canConfigureLockTask
        val lockTaskSwitch = Switch(this).apply {
            setText(R.string.lock_task)
            isChecked = lockTaskEnabled
            isEnabled = lockTaskAvailable || isChecked
            setPadding(0, dp(16), 0, 0)
        }
        val pinned = activityManager.lockTaskModeState == ActivityManager.LOCK_TASK_MODE_PINNED
        val pinScreenSwitch = Switch(this).apply {
            setText(R.string.pin_screen)
            isChecked = pinned || preferences.getBoolean("pin_screen_enabled", false)
            isEnabled = isChecked || (!devicePolicy.isLockTaskPermitted(packageName) && !lockTaskSwitch.isChecked)
        }
        lockTaskSwitch.setOnCheckedChangeListener { _, checked ->
            if (checked) pinScreenSwitch.isChecked = false
            pinScreenSwitch.isEnabled = !checked && (pinned || !devicePolicy.isLockTaskPermitted(packageName))
        }
        val form = column().apply {
            addView(urlField)
            addView(newPin)
            addView(confirmation)
            addView(TextView(this@MainActivity).apply {
                text = getString(R.string.dim_after)
                labelFor = View.generateViewId().also { dimSelector.id = it }
                setPadding(0, dp(16), 0, 0)
            })
            addView(dimSelector)
            addView(pinScreenSwitch)
            addView(TextView(this@MainActivity).apply { setText(R.string.pin_screen_help) })
            addView(lockTaskSwitch)
            addView(TextView(this@MainActivity).apply {
                setText(if (lockTaskAvailable) R.string.lock_task_description else R.string.lock_task_unavailable)
            })
        }
        showForm(if (firstRun) "Kiosk einrichten" else "Einstellungen", "Speichern", ScrollView(this).apply { addView(form) }) {
            val url = normalizeUrl(urlField.text.toString())
            if (url == null) {
                urlField.error = "Bitte eine gültige HTTP- oder HTTPS-Adresse eingeben."
                return@showForm false
            }
            val pin = newPin.text.toString()
            val changePin = firstRun || pin.isNotEmpty() || confirmation.text.isNotEmpty()
            if (changePin && !isPin(pin)) {
                newPin.error = "Bitte genau vier Ziffern eingeben."
                return@showForm false
            }
            if (changePin && pin != confirmation.text.toString()) {
                confirmation.error = "Die PINs stimmen nicht überein."
                return@showForm false
            }
            val enableLockTask = lockTaskSwitch.isChecked
            if (((!enableLockTask && lockTaskEnabled) || (pinned && !pinScreenSwitch.isChecked)) &&
                !exitLockTask()
            ) return@showForm false
            preferences.edit().apply {
                putBoolean("pin_screen_enabled", pinScreenSwitch.isChecked && !enableLockTask)
                putBoolean("lock_task_enabled", enableLockTask)
                putString("url", url)
                putInt("dim_timeout_seconds", dimTimeouts[dimSelector.selectedItemPosition])
                if (changePin) {
                    val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
                    putString("pin_salt", Base64.encodeToString(salt, Base64.NO_WRAP))
                    putString("pin_hash", Base64.encodeToString(derivePin(pin, salt), Base64.NO_WRAP))
                    remove("pin_failures")
                    remove("pin_retry_at")
                }
            }.apply()
            if (firstRun || url != originalUrl) loadStartPage()
            if (enableLockTask) activateLockTask()
            else {
                pinRequested = false
                root.post { requestPreferredPinning() }
            }
            true
        }
    }

    private fun loadStartPage() {
        setup.visibility = View.GONE
        val url = preferences.getString("url", null) ?: return
        webView.webViewClient = StartPageClient()
        webView.loadUrl(url)
    }

    private class StartPageClient : WebViewClient() {
        private var loadingStartPage = true

        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
            request.url.scheme?.lowercase() !in listOf("http", "https")

        override fun onPageFinished(view: WebView, url: String) {
            if (loadingStartPage && url == view.url) {
                loadingStartPage = false
                view.clearHistory()
            }
        }
    }

    private fun showForm(title: String, action: String, form: View, save: () -> Boolean) {
        val prompt = AlertDialog.Builder(this)
            .setTitle(title)
            .setView(form)
            .setNegativeButton("Abbrechen", null)
            .setPositiveButton(action, null)
            .create()
        dialog = prompt
        resetIdleTimer()
        prompt.setOnDismissListener {
            dialog = null
            resetIdleTimer()
            hideSystemBars()
        }
        prompt.show()
        prompt.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            if (save()) prompt.dismiss()
        }
    }

    private fun pinField(label: String) = EditText(this).apply {
        hint = label
        inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
        filters = arrayOf(InputFilter.LengthFilter(4))
        importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
        setSingleLine()
        transformationMethod = PasswordTransformationMethod.getInstance()
    }

    private fun column() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        val inset = dp(24)
        setPadding(inset, inset, inset, inset)
    }

    private fun button(label: String, action: () -> Unit) = Button(this).apply {
        text = label
        isAllCaps = false
        setOnClickListener { action() }
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density + 0.5f).toInt()

    private fun isPin(value: String) = value.length == 4 && value.all { it in '0'..'9' }

    private fun derivePin(pin: String, salt: ByteArray): ByteArray {
        val key = PBEKeySpec(pin.toCharArray(), salt, 120_000, 256)
        return try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(key).encoded
        } finally {
            key.clearPassword()
        }
    }

    private fun normalizeUrl(value: String): String? {
        val trimmed = value.trim()
        if (trimmed.isEmpty()) return null
        val address = if (trimmed.contains("://")) trimmed else "https://$trimmed"
        val uri = runCatching { URI(address) }.getOrNull() ?: return null
        if (uri.scheme.lowercase() !in listOf("http", "https") ||
            uri.host.isNullOrEmpty() || uri.userInfo != null || uri.port == 0 || uri.port > 65535
        ) return null
        return uri.toASCIIString()
    }
}
