package com.example.geminipainter

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.util.Base64
import android.view.Display
import android.view.Gravity
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import kotlinx.coroutines.*
import java.io.ByteArrayOutputStream
import kotlin.coroutines.resume

class PainterService : AccessibilityService() {

    private enum class State { KEY, PROMPT, RUNNING }

    private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private var job: Job? = null
    private lateinit var wm: WindowManager
    private lateinit var prefs: SharedPreferences
    private lateinit var root: LinearLayout
    private lateinit var lp: WindowManager.LayoutParams
    private var lastPrompt = ""

    override fun onServiceConnected() {
        prefs = getSharedPreferences("gp", MODE_PRIVATE)
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val pad = dp(10)
            setPadding(pad, pad, pad, pad)
            background = GradientDrawable().apply {
                setColor(Color.argb(230, 30, 30, 40)); cornerRadius = dp(14).toFloat()
            }
        }
        lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.START; x = dp(8); y = dp(40) }
        wm.addView(root, lp)
        render(if (prefs.getString("key", "").isNullOrBlank()) State.KEY else State.PROMPT)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() { job?.cancel() }

    override fun onDestroy() {
        job?.cancel()
        runCatching { wm.removeView(root) }
        super.onDestroy()
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun label(t: String) = TextView(this).apply { text = t; setTextColor(Color.WHITE); textSize = 13f }

    private fun field(hint: String, init: String = "") = EditText(this).apply {
        setHint(hint); setText(init)
        setTextColor(Color.WHITE); setHintTextColor(Color.LTGRAY); textSize = 14f
        minWidth = (resources.displayMetrics.widthPixels * 0.7).toInt()
    }

    private fun render(s: State, status: String = "") {
        root.removeAllViews()
        if (status.isNotEmpty()) root.addView(label(status))
        when (s) {
            State.KEY -> {
                val f = field("API-ключ Gemini")
                root.addView(f)
                root.addView(Button(this).apply {
                    text = "Сохранить ключ"
                    setOnClickListener {
                        val k = f.text.toString().trim()
                        if (k.isNotEmpty()) { prefs.edit().putString("key", k).apply(); render(State.PROMPT) }
                    }
                })
            }
            State.PROMPT -> {
                val f = field("Что нарисовать? (промт)", lastPrompt)
                root.addView(f)
                val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                row.addView(Button(this).apply {
                    text = "▶ Старт"
                    setOnClickListener {
                        val p = f.text.toString().trim()
                        if (p.isNotEmpty()) { lastPrompt = p; start(p) }
                    }
                })
                row.addView(Button(this).apply {
                    text = "Сменить ключ"
                    setOnClickListener { render(State.KEY) }
                })
                root.addView(row)
            }
            State.RUNNING -> {
                root.addView(Button(this).apply {
                    text = "■ Стоп"
                    setOnClickListener { job?.cancel() }
                })
            }
        }
        lp.width = WindowManager.LayoutParams.WRAP_CONTENT
        runCatching { wm.updateViewLayout(root, lp) }
    }

    private fun start(prompt: String) {
        job?.cancel()
        val key = prefs.getString("key", "") ?: ""
        job = scope.launch {
            render(State.RUNNING)
            var status = "Готово"
            try {
                val notes = StringBuilder()
                var step = 0
                while (isActive && step < MAX_STEPS) {
                    step++
                    if (step > 1) delay(1200) // скриншоты ограничены по частоте
                    val shot = screenshot()
                    if (shot == null) { status = "Не удалось сделать скриншот"; break }
                    val reply = withContext(Dispatchers.IO) { Gemini.ask(key, prompt, shot, notes.toString(), step) }
                    notes.append("[$step] ").append(reply.optString("note")).append(' ')
                    val strokes = reply.optJSONArray("strokes")
                    if (reply.optBoolean("done") || strokes == null || strokes.length() == 0) {
                        status = "Gemini закончил"; break
                    }
                    val b = wm.currentWindowMetrics.bounds
                    for (i in 0 until minOf(strokes.length(), 12)) {
                        if (!isActive) break
                        val st = strokes.getJSONObject(i)
                        val pts = st.optJSONArray("points") ?: continue
                        if (pts.length() == 0) continue
                        val path = Path()
                        for (j in 0 until minOf(pts.length(), 40)) {
                            val p = pts.getJSONArray(j)
                            val x = p.getDouble(0).coerceIn(0.0, 1000.0) / 1000.0 * b.width()
                            val y = p.getDouble(1).coerceIn(0.0, 1000.0) / 1000.0 * b.height()
                            if (j == 0) path.moveTo(x.toFloat(), y.toFloat()) else path.lineTo(x.toFloat(), y.toFloat())
                        }
                        if (pts.length() == 1) path.rLineTo(1f, 0f)
                        gesture(path, st.optLong("ms", 600).coerceIn(150L, 3000L))
                        delay(120)
                    }
                }
                if (step >= MAX_STEPS) status = "Достигнут лимит шагов"
            } catch (e: CancellationException) {
                status = "Остановлено"
            } catch (e: Exception) {
                status = "Ошибка: ${e.message?.take(120)}"
            } finally {
                render(State.PROMPT, status)
            }
        }
    }

    private suspend fun screenshot(): String? = suspendCancellableCoroutine { c ->
        takeScreenshot(Display.DEFAULT_DISPLAY, mainExecutor, object : TakeScreenshotCallback {
            override fun onSuccess(r: ScreenshotResult) {
                val out: String? = try {
                    val hw = Bitmap.wrapHardwareBuffer(r.hardwareBuffer, r.colorSpace)
                    val soft = hw?.copy(Bitmap.Config.ARGB_8888, false)
                    r.hardwareBuffer.close()
                    if (soft == null) null else {
                        val w = 720
                        val h = soft.height * w / soft.width
                        val scaled = Bitmap.createScaledBitmap(soft, w, h, true)
                        val bos = ByteArrayOutputStream()
                        scaled.compress(Bitmap.CompressFormat.JPEG, 70, bos)
                        Base64.encodeToString(bos.toByteArray(), Base64.NO_WRAP)
                    }
                } catch (e: Exception) { null }
                if (c.isActive) c.resume(out)
            }
            override fun onFailure(errorCode: Int) { if (c.isActive) c.resume(null) }
        })
    }

    private suspend fun gesture(path: Path, ms: Long): Boolean = suspendCancellableCoroutine { c ->
        val g = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, ms)).build()
        val ok = dispatchGesture(g, object : GestureResultCallback() {
            override fun onCompleted(d: GestureDescription?) { if (c.isActive) c.resume(true) }
            override fun onCancelled(d: GestureDescription?) { if (c.isActive) c.resume(false) }
        }, null)
        if (!ok && c.isActive) c.resume(false)
    }

    companion object { private const val MAX_STEPS = 30 }
}
