package com.johun.rummiassist

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.view.Display
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityWindowInfo
import android.widget.Toast
import androidx.core.content.ContextCompat
import com.johun.rummiassist.core.GameButton
import com.johun.rummiassist.core.Guide
import com.johun.rummiassist.core.Recognizer
import com.johun.rummiassist.core.TimerReader
import java.util.concurrent.Executors

/**
 * 접근성 서비스 하나로 게임 감지, 화면 캡처, 화면 위 안내, 자동으로 내기를 모두 한다.
 * 무엇을 할지는 전부 [Guide] 가 정하고, 여기서는 캡처를 넘겨주고 결과를 그리거나 손가락 대신 끈다.
 *
 * Android 14+ 는 게임 창만 캡처하므로 우리 표시가 섞이지 않는다. 그보다 낮거나 창 캡처가 안 되면
 * 전체 화면을 캡처하는 순간에만 표시를 숨긴다.
 */
class AssistService : AccessibilityService() {
    private lateinit var wm: WindowManager
    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    private val prefs by lazy { prefs(this) }

    // worker 스레드 전용
    private val recognizer = Recognizer()
    private val guide = Guide().apply { onMeldDone = { main.post { prefs.edit().putBoolean(KEY_MELD, true).apply() } } }
    private var lastHash = 0L
    private var lastRead: Read? = null
    private class Read(val rec: Recognizer.Result, val ring: Boolean, val digits: Int?, val button: GameButton?)

    // 메인 스레드 전용
    private var arrows: ArrowView? = null
    private var bar: Bar? = null
    private var live = false
    private var gesturing = false
    private var touchedAt = 0L
    private var fastFails = 0
    private var wasFast = false
    private var downs = 0 // 자동으로 끄는 동안 화면에 닿은 횟수(우리 것 포함)
    private var message = ""
    private var paused = false
    private var emptyStreak = 0
    private var windowCapture = Build.VERSION.SDK_INT >= 34

    private val prefListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        when (key) {
            KEY_ENABLED -> applyEnabled()
            KEY_AUTO, KEY_MELD, KEY_TURN_SECONDS -> { if (key == KEY_AUTO) paused = false; syncGuide(); showBar() }
        }
    }

    private fun syncGuide() {
        val auto = prefs.getBoolean(KEY_AUTO, false); val meld = prefs.getBoolean(KEY_MELD, true); val sec = prefs.getInt(KEY_TURN_SECONDS, TURN_SECONDS)
        worker.execute {
            if (guide.auto != auto) guide.auto = auto
            if (guide.meldDone != meld) guide.meldDone = meld
            guide.clock.turnSeconds = sec
        }
    }

    // ------------------------------------------------------------ 켜고 끄기, 게임 감지

    private var gameFg = false
    /** 「켜기」를 눌렀는지. 게임을 나갔다 10분 안에 돌아오면 다시 묻지 않는다. */
    private var activated = false
    private var leftAt = 0L
    private val gamePkg get() = prefs.getString(KEY_GAME_PKG, GAME_PKG) ?: GAME_PKG

    private val actionReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) = when (i.action) {
            ACTION_ACTIVATE -> showAssistant()
            else -> { activated = false; cancelAsk() }
        }
    }

    override fun onServiceConnected() {
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel(CHANNEL, "루미큐브 실행 알림", NotificationManager.IMPORTANCE_HIGH))
        ContextCompat.registerReceiver(
            this, actionReceiver, IntentFilter().apply { addAction(ACTION_ACTIVATE); addAction(ACTION_DISMISS) }, ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        prefs.registerOnSharedPreferenceChangeListener(prefListener)
        syncGuide()
        applyEnabled()
    }

    /** 스위치가 꺼지면 앱 전환 이벤트도, 주기 확인도 하지 않는다(배터리 0). */
    private fun applyEnabled() {
        val on = prefs.getBoolean(KEY_ENABLED, true)
        serviceInfo = serviceInfo.apply { eventTypes = if (on) AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED else 0 }
        main.removeCallbacks(fgPoll)
        if (on) main.post(fgPoll) else { activated = false; gameFg = false; hideAssistant(); cancelAsk() }
    }

    /**
     * 앞 화면 앱 판단: 창 전환 직후 두 번 + 1.5초마다(이미 열려 있던 앱으로 돌아갈 땐 이벤트가 오지 않기도 한다).
     * 같은 앱이 두 번 연속 보일 때만 반영해, 전환 애니메이션 중에 켜졌다 꺼졌다 하지 않는다. 화면 캡처는 하지 않는다.
     */
    private val fgCheck = Runnable { checkForeground() }
    private val fgPoll = object : Runnable {
        override fun run() { checkForeground(); main.postDelayed(this, 1500) }
    }
    private var candidate: String? = null
    private var candidateCount = 0

    /** 창 번호 → 앱 패키지(전환 이벤트에서 기억). 창 내용을 못 읽는 앱(게임 등)도 이걸로 알아본다. */
    private val windowPkg = HashMap<Int, String>()

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event?.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val p = event.packageName?.toString()
        if (p != null && event.windowId >= 0) { windowPkg[event.windowId] = p; if (windowPkg.size > 64) windowPkg.remove(windowPkg.keys.first()) }
        main.removeCallbacks(fgCheck)
        main.postDelayed(fgCheck, 300)
        main.postDelayed(fgCheck, 800)
    }

    /** 포커스된 일반 앱 창. 알림창·키보드·우리 표시는 앱 창이 아니라서 제외된다. */
    private fun appWindow(): AccessibilityWindowInfo? = windows.filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
        .let { l -> l.firstOrNull { it.isFocused } ?: l.firstOrNull { it.isActive } }

    private fun foregroundPackage(): String? {
        val w = appWindow() ?: return null
        val pkg = w.root?.packageName?.toString()?.also { windowPkg[w.id] = it } ?: windowPkg[w.id]
        val title = w.title?.toString()
        // 게임 창 제목을 기억해 두면, 서비스가 게임보다 늦게 켜져 창을 못 알아볼 때도 제목으로 찾는다
        if (pkg == gamePkg && !title.isNullOrEmpty() && prefs.getString("gameTitle", null) != title) prefs.edit().putString("gameTitle", title).apply()
        if (pkg == null && title != null && title == prefs.getString("gameTitle", null)) return gamePkg
        return pkg
    }

    private fun checkForeground() {
        if (!prefs.getBoolean(KEY_ENABLED, true)) return
        val pkg = foregroundPackage() ?: return
        if (pkg == candidate) candidateCount++ else { candidate = pkg; candidateCount = 1 }
        if (candidateCount < 2) return
        if (pkg == gamePkg) {
            if (gameFg) return
            gameFg = true
            if (activated && System.currentTimeMillis() - leftAt < 10 * 60_000) showAssistant() else askToActivate()
        } else if (gameFg) {
            gameFg = false
            leftAt = System.currentTimeMillis()
            hideAssistant()
            cancelAsk()
        }
    }

    /** 「루미큐브가 실행됐어요 — 어시스턴트를 켤까요?」 알림. 알림이 꺼져 있으면 버튼만 띄운다. */
    private fun askToActivate() {
        val nm = getSystemService(NotificationManager::class.java)
        if (!nm.areNotificationsEnabled()) return showBar()
        fun pi(action: String, code: Int) = PendingIntent.getBroadcast(
            this, code, Intent(action).setPackage(packageName), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        nm.notify(NOTIF_ID, Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle("루미큐브가 실행됐어요")
            .setContentText("어시스턴트를 켤까요? 누르면 바로 실시간 분석을 시작합니다.")
            .setContentIntent(pi(ACTION_ACTIVATE, 1))
            .addAction(Notification.Action.Builder(null, "켜기", pi(ACTION_ACTIVATE, 1)).build())
            .addAction(Notification.Action.Builder(null, "이번엔 안 함", pi(ACTION_DISMISS, 2)).build())
            .setAutoCancel(true)
            .setCategory(Notification.CATEGORY_RECOMMENDATION)
            .build())
    }

    private fun cancelAsk() = getSystemService(NotificationManager::class.java).cancel(NOTIF_ID)

    private fun showAssistant() { activated = true; cancelAsk(); startLive() }

    private fun hideAssistant() { stopLive(); bar?.remove(); bar = null }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        main.postDelayed({ bar?.clamp() }, 300) // 회전·펼침으로 화면 크기가 바뀌면 창을 화면 안으로
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        prefs.unregisterOnSharedPreferenceChangeListener(prefListener)
        main.removeCallbacksAndMessages(null)
        runCatching { unregisterReceiver(actionReceiver) }
        cancelAsk()
        hideAssistant()
        worker.shutdownNow()
        super.onDestroy()
    }

    // ------------------------------------------------------------ 화면 표시

    private fun showBar() {
        if (bar == null && !gameFg) return
        val b = bar ?: Bar(
            this, wm, onTouchOutside = ::userTouched,
            onLive = { if (live) stopLive() else startLive() },
            onMeld = { prefs.edit().putBoolean(KEY_MELD, !prefs.getBoolean(KEY_MELD, true)).apply() },
            onAuto = {
                val on = !prefs.getBoolean(KEY_AUTO, false)
                if (on) warnAuto(this)
                prefs.edit().putBoolean(KEY_AUTO, on).apply()
            },
        ).also { bar = it }
        b.show(live, message, prefs.getBoolean(KEY_MELD, true), prefs.getBoolean(KEY_AUTO, false), paused)
    }

    private fun showArrows(v: Guide.View?, x: Int, y: Int) {
        val a = arrows ?: ArrowView(this).also {
            wm.addView(it, overlayParams(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT, touchable = false))
            arrows = it
        }
        a.show(v, x, y)
    }

    private fun startLive() {
        live = true; message = "분석 중…"; emptyStreak = 0
        showBar(); schedule(0)
    }

    private fun stopLive() {
        live = false
        main.removeCallbacks(tick)
        arrows?.let { wm.removeView(it) }; arrows = null
        if (bar != null) showBar()
    }

    // ------------------------------------------------------------ 캡처 → 인식 → 안내

    private val tick = Runnable { if (live && !gesturing) capture() }

    private fun schedule(ms: Long) {
        main.removeCallbacks(tick)
        if (live) main.postDelayed(tick, ms)
    }

    private fun capture() {
        if (!(getSystemService(POWER_SERVICE) as PowerManager).isInteractive) return schedule(3000)
        val w = if (windowCapture) appWindow() else null
        if (w != null && Build.VERSION.SDK_INT >= 34) {
            val b = Rect().also { w.getBoundsInScreen(it) }
            return takeScreenshotOfWindow(w.id, worker, callback(b.left, b.top, fullScreen = false))
        }
        overlaysVisible(false) // 전체 화면 캡처: 우리 표시가 섞이지 않게 잠깐 숨긴다
        main.postDelayed({ takeScreenshot(Display.DEFAULT_DISPLAY, worker, callback(0, 0, fullScreen = true)) }, 120)
    }

    private fun overlaysVisible(v: Boolean) { arrows?.visibility = if (v) View.VISIBLE else View.INVISIBLE; bar?.visible(v) }

    /** empty: 타일이 하나도 없는 화면(메뉴 등), act: 지금 자동으로 할 일 */
    private class Result(val empty: Boolean, val view: Guide.View, val act: Guide.Act?, val pause: String?)

    private fun callback(ox: Int, oy: Int, fullScreen: Boolean) = object : TakeScreenshotCallback {
        override fun onSuccess(result: ScreenshotResult) {
            val now = SystemClock.elapsedRealtime()
            val hw = Bitmap.wrapHardwareBuffer(result.hardwareBuffer, result.colorSpace)
            val copy = hw?.copy(Bitmap.Config.ARGB_8888, false)
            hw?.recycle()
            result.hardwareBuffer.close()
            if (fullScreen) main.post { overlaysVisible(true) }
            val out = runCatching {
                val r = read(if (fullScreen) upright(copy!!) else copy!!)
                val v = guide.frame(r.rec, r.ring, r.digits, now, r.button)
                Result(r.rec.tiles.isEmpty(), v, guide.takeAuto(), guide.pause)
            }.getOrNull()
            main.post {
                if (!live) return@post
                if (out == null) schedule(LIVE_MS) else onResult(out, ox, oy)
            }
        }

        override fun onFailure(errorCode: Int) {
            main.post {
                if (fullScreen) overlaysVisible(true)
                when (errorCode) {
                    ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT -> schedule(60)
                    ERROR_TAKE_SCREENSHOT_SECURE_WINDOW -> { message = "게임이 화면 캡처를 막고 있어요"; showBar(); schedule(2000) }
                    else -> { if (!fullScreen) windowCapture = false; schedule(LIVE_MS) } // 창 캡처가 안 되는 기기면 전체 화면으로
                }
            }
        }
    }

    /** 이전과 픽셀이 같으면 인식을 건너뛴다. */
    private fun read(bmp: Bitmap): Read {
        val w = bmp.width; val h = bmp.height
        val px = IntArray(w * h)
        bmp.getPixels(px, 0, w, 0, 0, w, h)
        var hash = (w.toLong() shl 32) xor h.toLong()
        var i = 0
        while (i < px.size) { hash = hash * 31 + px[i]; i += 97 }
        lastRead?.let { if (hash == lastHash) return it }
        return Read(recognizer.recognize(px, w, h), TimerReader.myTurn(px, w, h), TimerReader.read(px, w, h), GameButton.read(px, w, h)).also { lastHash = hash; lastRead = it }
    }

    /** 캡처가 현재 화면 방향과 가로/세로가 다르면 화면 방향으로 돌린다. */
    private fun upright(bmp: Bitmap): Bitmap {
        val b = wm.currentWindowMetrics.bounds
        if ((bmp.width > bmp.height) == (b.width() > b.height())) return bmp
        @Suppress("DEPRECATION")
        val m = Matrix().apply { postRotate(360f - wm.defaultDisplay.rotation * 90f) }
        return Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, false)
    }

    private fun onResult(r: Result, ox: Int, oy: Int) {
        // 게임판이 아닌 화면: 표시를 치우고 천천히 확인
        if (r.empty) { if (++emptyStreak >= 2) { message = "게임판을 기다리는 중"; showBar(); showArrows(null, 0, 0) }; return schedule(1500) }
        emptyStreak = 0
        val v = r.view
        paused = r.pause != null
        message = listOfNotNull(v.seconds?.let { "⏱$it" }, v.text, r.pause?.takeIf { v.seconds != null }).joinToString(" · ")
        showBar(); showArrows(v, ox, oy)
        // 이 화면을 계산하는 사이에 자동을 껐거나 화면을 만졌으면 움직이지 않는다
        val auto = prefs.getBoolean(KEY_AUTO, false)
        if (r.act != null && auto && SystemClock.uptimeMillis() - touchedAt > 2000) perform(r.act, ox, oy)
        else schedule(if (!windowCapture) 1000 else if (auto && v.seconds != null) AUTO_LIVE_MS else LIVE_MS)
    }

    // ------------------------------------------------------------ 자동으로 내기

    /**
     * 손가락 대신 한 장을 끌거나 버튼(✓, +)을 누른다. 도중에 사용자가 만지면 시스템이 끌던 것을 취소한다.
     * 빠르게 끌어 보고, 안 옮겨져서 다시 할 때는 천천히 끈다. 빠른 끌기가 연달아 두 번 실패하면 그 뒤로는 계속 천천히.
     */
    private fun perform(a: Guide.Act, ox: Int, oy: Int) {
        if (foregroundPackage() != gamePkg) return schedule(LIVE_MS)
        val x0 = (a.from.cx + ox).toFloat(); val y0 = (a.from.cy + oy).toFloat()
        fun path(x: Float, y: Float, tx: Float, ty: Float) = Path().apply { moveTo(x, y); lineTo(tx, ty) }
        val to = a.to
        val strokes = if (to == null) listOf(GestureDescription.StrokeDescription(path(x0, y0, x0, y0 + 1), 0, TAP_MS)) else {
            if (a.retry) fastFails++ else if (wasFast) fastFails = 0 // 앞의 빠른 끌기가 됐으므로 다음으로 넘어온 것
            wasFast = !a.retry && fastFails < 2
            val (pressMs, dragMs, holdMs) = if (wasFast) FAST else SLOW
            val x1 = (to.cx + ox).toFloat(); val y1 = (to.cy + oy).toFloat()
            val press = GestureDescription.StrokeDescription(path(x0, y0, x0, y0 + 1), 0, pressMs, true)
            val move = press.continueStroke(path(x0, y0 + 1, x1, y1), 0, dragMs, true)
            listOf(press, move, move.continueStroke(path(x1, y1, x1, y1 + 1), 0, holdMs, false))
        }
        gesturing = true; downs = 0
        val covered = bar?.covers(x0, y0) == true
        if (covered) bar?.touchable(false)
        fun end(cancelled: Boolean) {
            gesturing = false
            if (covered) bar?.touchable(true)
            if (cancelled) worker.execute { guide.pauseAuto("화면을 만짐") }
            schedule(SETTLE_MS)
        }
        fun send(i: Int) {
            if (i == strokes.size) return end(false)
            val ok = dispatchGesture(GestureDescription.Builder().addStroke(strokes[i]).build(), object : GestureResultCallback() {
                override fun onCompleted(g: GestureDescription?) = send(i + 1)
                override fun onCancelled(g: GestureDescription?) = end(true)
            }, main)
            if (!ok) end(true)
        }
        // 우리 창이 그 자리를 덮고 있으면 터치를 통과시키도록 바뀔 시간을 준다
        main.postDelayed({ if (live) send(0) else end(false) }, if (covered) 60 else 0)
    }

    /**
     * 우리 창 밖에 손가락이 닿음. 우리가 끄는 것도 한 번 들어오므로, 끄는 중에는 두 번째부터가 사용자의 손이다
     * (안드로이드 17 에서는 사용자가 만져도 끌기가 onCancelled 로 끝나지 않는다). 이번 턴에는 자동으로 움직이지 않는다.
     */
    private fun userTouched() {
        if (gesturing && ++downs < 2) return
        touchedAt = SystemClock.uptimeMillis()
        worker.execute { guide.pauseAuto("화면을 만짐") }
    }

    companion object {
        const val KEY_ENABLED = "enabled"
        const val KEY_AUTO = "auto"
        const val KEY_MELD = "meldDone"
        const val KEY_TURN_SECONDS = "turnSeconds"
        /** 감지할 게임 패키지(디버그 빌드에서만 바꿀 수 있음) */
        const val KEY_GAME_PKG = "gamePackage"
        const val GAME_PKG = "com.rummikubfree"
        const val TURN_SECONDS = 30
        private const val CHANNEL = "game_detected"
        private const val NOTIF_ID = 1
        private const val ACTION_ACTIVATE = "com.johun.rummiassist.ACTIVATE"
        private const val ACTION_DISMISS = "com.johun.rummiassist.DISMISS"

        /** 실시간 캡처 간격(시스템 제한 약 0.33초) */
        private const val LIVE_MS = 400L

        /** 자동으로 내는 동안의 캡처 간격 */
        private const val AUTO_LIVE_MS = 340L

        // 자동 끌기(ms): 누르기, 옮기기, 놓기 전 멈추기. SLOW 는 실제 게임에서 옮겨지는 것을 확인한 속도
        private val FAST = Triple(40L, 150L, 60L)
        private val SLOW = Triple(80L, 450L, 120L)
        private const val TAP_MS = 60L
        /** 놓은 뒤 게임이 타일을 제자리에 붙일 시간 */
        private const val SETTLE_MS = 120L

        /** 설정. 처음 열 때 예전 버전의 값을 정리한다(잘못된 기본값이던 15초 → 30초). */
        fun prefs(c: Context): SharedPreferences = c.getSharedPreferences("settings", Context.MODE_PRIVATE).also { p ->
            if (!p.contains("v20")) p.edit().apply {
                if (p.getInt(KEY_TURN_SECONDS, TURN_SECONDS) == 15) remove(KEY_TURN_SECONDS)
                for (k in listOf("useJoker", "showLabels", "panelMin", "defaults_v8", "bx", "by")) remove(k)
                putBoolean("v20", true)
            }.commit()
        }

        fun warnAuto(c: Context) = Toast.makeText(c, "자동으로 내기: 온라인 대전에서는 계정 제재 위험이 있을 수 있어요", Toast.LENGTH_LONG).show()

        fun overlayParams(w: Int, h: Int, touchable: Boolean) = WindowManager.LayoutParams(
            w, h, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or (if (touchable) 0 else WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE),
            PixelFormat.TRANSLUCENT,
        ).apply {
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            gravity = Gravity.TOP or Gravity.START
        }
    }
}
