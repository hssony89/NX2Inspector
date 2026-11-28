package app.nxinspector

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Typeface
import android.hardware.input.InputManager
import android.os.Build
import android.os.Bundle
import android.os.VibrationEffect
import android.os.Vibrator
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.util.Locale

/**
 * NX Inspector - المرحلة 1
 * يكشف أجهزة الإدخال (جويستك / ماوس / لوحة لمس) ويعرض معلوماتها ومدخلاتها الحية
 * ويجرّب الاهتزاز، ثم ينسخ تقريراً كاملاً لإرساله.
 */
class MainActivity : Activity(), InputManager.InputDeviceListener {

    private lateinit var inputManager: InputManager
    private lateinit var devicesView: TextView
    private lateinit var axesView: TextView
    private lateinit var logView: TextView
    private lateinit var captureBtn: Button

    private val logLines = ArrayDeque<String>()
    private var moveCounter = 0

    companion object {
        private val PAD_KEYS = intArrayOf(
            KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_BUTTON_B,
            KeyEvent.KEYCODE_BUTTON_X, KeyEvent.KEYCODE_BUTTON_Y,
            KeyEvent.KEYCODE_BUTTON_L1, KeyEvent.KEYCODE_BUTTON_R1,
            KeyEvent.KEYCODE_BUTTON_L2, KeyEvent.KEYCODE_BUTTON_R2,
            KeyEvent.KEYCODE_BUTTON_THUMBL, KeyEvent.KEYCODE_BUTTON_THUMBR,
            KeyEvent.KEYCODE_BUTTON_START, KeyEvent.KEYCODE_BUTTON_SELECT,
            KeyEvent.KEYCODE_BUTTON_MODE,
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN,
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT
        )
    }

    // ───────────────────────── دورة الحياة ─────────────────────────

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        inputManager = getSystemService(Context.INPUT_SERVICE) as InputManager
        buildUi()
        refreshDevices()
    }

    override fun onResume() {
        super.onResume()
        inputManager.registerInputDeviceListener(this, null)
        refreshDevices()
    }

    override fun onPause() {
        super.onPause()
        inputManager.unregisterInputDeviceListener(this)
    }

    override fun onInputDeviceAdded(deviceId: Int) {
        refreshDevices()
        addLog("＋ added: " + nameOf(deviceId) + " (id=" + deviceId + ")")
    }

    override fun onInputDeviceRemoved(deviceId: Int) {
        refreshDevices()
        addLog("－ removed: id=$deviceId")
    }

    override fun onInputDeviceChanged(deviceId: Int) {
        refreshDevices()
    }

    // ───────────────────────── الواجهة ─────────────────────────

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun heading(label: String) = TextView(this).apply {
        text = label
        textSize = 16f
        typeface = Typeface.DEFAULT_BOLD
        setPadding(0, dp(16), 0, dp(4))
    }

    private fun mono() = TextView(this).apply {
        typeface = Typeface.MONOSPACE
        textSize = 11f
        textDirection = View.TEXT_DIRECTION_LTR
        textAlignment = View.TEXT_ALIGNMENT_VIEW_START
    }

    private fun button(label: String, onClick: () -> Unit) = Button(this).apply {
        text = label
        setAllCaps(false)
        setOnClickListener { onClick() }
        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
    }

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(28), dp(16), dp(24))
        }

        root.addView(TextView(this).apply {
            text = "NX Inspector"
            textSize = 22f
            typeface = Typeface.DEFAULT_BOLD
        })
        root.addView(TextView(this).apply {
            text = "وصّل الجويستك بالبلوتوث، اضغط أزراره وحرّك العصي ولوحة اللمس، ثم اضغط «نسخ التقرير» وأرسله."
            setPadding(0, dp(4), 0, dp(8))
        })

        val row1 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row1.addView(button("تحديث") { refreshDevices() })
        row1.addView(button("نسخ التقرير") { copyReport() })
        root.addView(row1)

        captureBtn = button("التقاط لوحة اللمس") { toggleCapture() }
        val row2 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row2.addView(captureBtn)
        row2.addView(button("اختبار الاهتزاز") { vibrateTest() })
        root.addView(row2)

        root.addView(heading("الأجهزة المتصلة"))
        devicesView = mono().apply { setTextIsSelectable(true) }
        root.addView(devicesView)

        root.addView(heading("العصي والمحاور (مباشر)"))
        axesView = mono().apply { text = "حرّك العصي لعرض القيم هنا" }
        root.addView(axesView)

        root.addView(heading("سجل الأحداث"))
        logView = mono().apply {
            isFocusable = true
            isFocusableInTouchMode = true
        }
        if (Build.VERSION.SDK_INT >= 26) {
            logView.setOnCapturedPointerListener { _, ev ->
                handleMotion(ev, true)
                true
            }
        }
        root.addView(logView)

        setContentView(ScrollView(this).apply { addView(root) })
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    // ───────────────────────── الأجهزة ─────────────────────────

    private fun nameOf(id: Int): String = InputDevice.getDevice(id)?.name ?: "?"

    private fun has(s: Int, mask: Int) = (s and mask) == mask

    private fun isInteresting(d: InputDevice): Boolean {
        val s = d.sources
        return has(s, InputDevice.SOURCE_GAMEPAD) ||
            has(s, InputDevice.SOURCE_JOYSTICK) ||
            has(s, InputDevice.SOURCE_TOUCHPAD) ||
            has(s, InputDevice.SOURCE_MOUSE) ||
            has(s, InputDevice.SOURCE_MOUSE_RELATIVE)
    }

    private fun sourceNames(s: Int): String {
        val names = mutableListOf<String>()
        if (has(s, InputDevice.SOURCE_GAMEPAD)) names.add("GAMEPAD")
        if (has(s, InputDevice.SOURCE_JOYSTICK)) names.add("JOYSTICK")
        if (has(s, InputDevice.SOURCE_DPAD)) names.add("DPAD")
        if (has(s, InputDevice.SOURCE_KEYBOARD)) names.add("KEYBOARD")
        if (has(s, InputDevice.SOURCE_MOUSE)) names.add("MOUSE")
        if (has(s, InputDevice.SOURCE_MOUSE_RELATIVE)) names.add("MOUSE_REL")
        if (has(s, InputDevice.SOURCE_TOUCHPAD)) names.add("TOUCHPAD")
        if (has(s, InputDevice.SOURCE_TOUCHSCREEN)) names.add("TOUCHSCREEN")
        if (has(s, InputDevice.SOURCE_TOUCH_NAVIGATION)) names.add("TOUCH_NAV")
        if (has(s, InputDevice.SOURCE_TRACKBALL)) names.add("TRACKBALL")
        if (has(s, InputDevice.SOURCE_STYLUS)) names.add("STYLUS")
        return if (names.isEmpty()) "UNKNOWN" else names.joinToString("|")
    }

    @Suppress("DEPRECATION")
    private fun vibratorOf(d: InputDevice): Vibrator =
        if (Build.VERSION.SDK_INT >= 31) d.vibratorManager.defaultVibrator else d.vibrator

    private fun describe(d: InputDevice): String {
        val sb = StringBuilder()
        sb.append("▶ ").append(d.name).append('\n')
        sb.append(String.format(Locale.US, "  id=%d  VID=0x%04X  PID=0x%04X\n", d.id, d.vendorId, d.productId))
        sb.append("  sources: ").append(sourceNames(d.sources))
            .append(String.format(Locale.US, " (0x%08x)\n", d.sources))
        sb.append("  descriptor: ").append(d.descriptor).append('\n')

        val vib = vibratorOf(d)
        val vibText = when {
            !vib.hasVibrator() -> "no"
            Build.VERSION.SDK_INT >= 26 && vib.hasAmplitudeControl() -> "yes (amplitude control)"
            else -> "yes"
        }
        sb.append("  vibrator: ").append(vibText).append('\n')

        val present = d.hasKeys(*PAD_KEYS)
        val keyNames = PAD_KEYS.indices.filter { present[it] }.joinToString(" ") {
            KeyEvent.keyCodeToString(PAD_KEYS[it]).removePrefix("KEYCODE_BUTTON_").removePrefix("KEYCODE_")
        }
        sb.append("  keys: ").append(if (keyNames.isEmpty()) "-" else keyNames).append('\n')

        sb.append("  axes:\n")
        for (r in d.motionRanges) {
            sb.append(
                String.format(
                    Locale.US, "    %-16s [%.2f .. %.2f] flat=%.2f src=%s\n",
                    MotionEvent.axisToString(r.axis), r.min, r.max, r.flat, sourceNames(r.source)
                )
            )
        }
        return sb.toString()
    }

    private fun devicesSection(): String {
        val all = InputDevice.getDeviceIds().toList()
            .mapNotNull { InputDevice.getDevice(it) }
            .filter { !it.isVirtual }
        if (all.isEmpty()) return "لا توجد أجهزة إدخال."
        val (main, other) = all.partition { isInteresting(it) }
        val sb = StringBuilder()
        if (main.isEmpty()) {
            sb.append("لم يظهر أي جويستك/ماوس/لوحة لمس. تأكد من اقتران البلوتوث.\n\n")
        }
        main.forEach { sb.append(describe(it)).append('\n') }
        if (other.isNotEmpty()) {
            sb.append("— أجهزة أخرى —\n")
            other.forEach {
                sb.append(String.format(Locale.US, "• %s (id=%d VID=0x%04X PID=0x%04X)\n", it.name, it.id, it.vendorId, it.productId))
            }
        }
        return sb.toString()
    }

    private fun refreshDevices() {
        if (::devicesView.isInitialized) devicesView.text = devicesSection()
    }

    private fun buildReport(): String {
        val sb = StringBuilder()
        sb.append("NX Inspector report\n")
        sb.append("Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}) - ${Build.MANUFACTURER} ${Build.MODEL}\n\n")
        sb.append(devicesSection())
        sb.append("\n--- LOG ---\n")
        sb.append(logLines.joinToString("\n"))
        return sb.toString()
    }

    private fun copyReport() {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("NX report", buildReport()))
        toast("تم نسخ التقرير")
    }

    // ───────────────────────── الأحداث ─────────────────────────

    private fun addLog(line: String) {
        logLines.addLast(line)
        while (logLines.size > 60) logLines.removeFirst()
        if (::logView.isInitialized) logView.text = logLines.joinToString("\n")
    }

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        val s = e.source
        val padLike = has(s, InputDevice.SOURCE_GAMEPAD) ||
            has(s, InputDevice.SOURCE_JOYSTICK) ||
            has(s, InputDevice.SOURCE_DPAD)
        if (e.repeatCount == 0) {
            addLog(
                String.format(
                    Locale.US, "KEY %s %s (%d) dev=%s src=%s",
                    if (e.action == KeyEvent.ACTION_DOWN) "↓" else "↑",
                    KeyEvent.keyCodeToString(e.keyCode), e.keyCode,
                    e.device?.name ?: e.deviceId.toString(), sourceNames(s)
                )
            )
        }
        // نستهلك أحداث الجويستك حتى لا يخرج التطبيق عند ضغط زر B
        return if (padLike) true else super.dispatchKeyEvent(e)
    }

    override fun dispatchGenericMotionEvent(e: MotionEvent): Boolean {
        handleMotion(e, false)
        return super.dispatchGenericMotionEvent(e)
    }

    private fun handleMotion(e: MotionEvent, fromCapture: Boolean) {
        val s = e.source
        val dev = e.device
        val devName = dev?.name ?: ("id=" + e.deviceId)

        // العصي: نحدّث لوحة المحاور بدل ملء السجل
        if (has(s, InputDevice.SOURCE_JOYSTICK) && e.actionMasked == MotionEvent.ACTION_MOVE) {
            val sb = StringBuilder(devName).append('\n')
            dev?.motionRanges
                ?.filter { has(it.source, InputDevice.SOURCE_JOYSTICK) }
                ?.forEach { r ->
                    sb.append(
                        String.format(
                            Locale.US, "%-18s % .2f\n",
                            MotionEvent.axisToString(r.axis), e.getAxisValue(r.axis)
                        )
                    )
                }
            axesView.text = sb.toString()
            return
        }

        // الماوس/لوحة اللمس: نقلل ازدحام السجل في أحداث الحركة
        if (e.actionMasked == MotionEvent.ACTION_MOVE || e.actionMasked == MotionEvent.ACTION_HOVER_MOVE) {
            moveCounter++
            if (moveCounter % 15 != 0) return
        }

        addLog(
            String.format(
                Locale.US,
                "%s%s src=%s x=%.1f y=%.1f rel=(%.1f,%.1f) btn=0x%x ptrs=%d dev=%s",
                if (fromCapture) "[CAP] " else "",
                MotionEvent.actionToString(e.action),
                sourceNames(s),
                e.x, e.y,
                e.getAxisValue(MotionEvent.AXIS_RELATIVE_X), e.getAxisValue(MotionEvent.AXIS_RELATIVE_Y),
                e.buttonState, e.pointerCount, devName
            )
        )
    }

    // ───────────────────────── التقاط المؤشر ─────────────────────────

    private fun toggleCapture() {
        if (Build.VERSION.SDK_INT < 26) {
            toast("هذه الميزة تحتاج أندرويد 8 أو أحدث")
            return
        }
        if (logView.hasPointerCapture()) {
            logView.releasePointerCapture()
        } else {
            logView.requestFocus()
            logView.requestPointerCapture()
            toast("حرّك لوحة اللمس. اضغط الزر مرة ثانية للإيقاف")
        }
    }

    override fun onPointerCaptureChanged(hasCapture: Boolean) {
        super.onPointerCaptureChanged(hasCapture)
        if (::captureBtn.isInitialized) {
            captureBtn.text = if (hasCapture) "إيقاف الالتقاط" else "التقاط لوحة اللمس"
        }
    }

    // ───────────────────────── الاهتزاز ─────────────────────────

    @Suppress("DEPRECATION")
    private fun vibrateOnce(v: Vibrator, amp: Int) {
        if (Build.VERSION.SDK_INT >= 26) {
            val a = if (v.hasAmplitudeControl()) amp else VibrationEffect.DEFAULT_AMPLITUDE
            v.vibrate(VibrationEffect.createOneShot(350, a))
        } else {
            v.vibrate(350)
        }
    }

    private fun vibrateTest() {
        val targets = InputDevice.getDeviceIds().toList()
            .mapNotNull { InputDevice.getDevice(it) }
            .filter { !it.isVirtual && vibratorOf(it).hasVibrator() }
        if (targets.isEmpty()) {
            toast("لا يوجد جهاز إدخال يعلن دعم الاهتزاز")
            addLog("VIBRATE: no input device reports a vibrator")
            return
        }
        Thread {
            for (d in targets) {
                val v = vibratorOf(d)
                for (amp in intArrayOf(40, 130, 255)) {
                    runOnUiThread { addLog("VIBRATE: " + d.name + " amp=" + amp) }
                    vibrateOnce(v, amp)
                    Thread.sleep(800)
                }
            }
        }.start()
    }
}
