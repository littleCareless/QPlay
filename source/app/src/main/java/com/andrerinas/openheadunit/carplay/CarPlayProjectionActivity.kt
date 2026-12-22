package com.andrerinas.openheadunit.carplay

import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.view.WindowManager
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.andrerinas.openheadunit.R
import com.andrerinas.openheadunit.humax.HumaxNightSource
import com.andrerinas.openheadunit.humax.HumaxWheelKeys
import com.andrerinas.openheadunit.humax.SvmCameraWatcher
import com.andrerinas.openheadunit.utils.AppLog
import com.andrerinas.openheadunit.utils.OwnScreenStart
import com.andrerinas.openheadunit.utils.ScreenOrientationLock
import kotlinx.coroutines.launch

/**
 * CarPlay 投屏页（2026-12-03）。
 *
 * Surface 在 [surfaceCreated] 之后才有真实尺寸，所以运行时是**在回调里**启动的，
 * 不是 onCreate —— 提前启动会拿到 0x0 的 Surface，MediaCodec 配置出来是花屏。
 *
 * 触摸用归一化坐标回传（AirPlay HID 要的就是 0..1），旋转/分辨率变化不用换算像素。
 */
class CarPlayProjectionActivity : AppCompatActivity() {

    private lateinit var surfaceView: SurfaceView
    private var started = false
    private var lastSurface: android.view.Surface? = null

    // M4 SVM/360 让出恢复 + 日夜联动（HUMAX）。
    private val mainHandler = Handler(Looper.getMainLooper())
    private lateinit var svmWatcher: SvmCameraWatcher
    private lateinit var nightSource: HumaxNightSource
    private var svmGeneration = 0
    private var lastSvmRebindMs = 0L
    private var resumed = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 投屏页方向：优先用 Settings.projectionOrientation（默认跟随启动页）。
        ScreenOrientationLock.apply(this, projectionScope = true)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContentView(R.layout.activity_carplay_projection)
        surfaceView = findViewById(R.id.carplay_surface)
        surfaceView.holder.addCallback(surfaceCallback)

        // SVM/360：不主动拆会话，只门控冷启动 + 退出后恢复画面（见 recoverSvmVideo）。
        // 记 PID + 是否有保留会话：回来是新 PID = SVM 期间进程被 LMK 杀过。
        AppLog.i(
            "CarPlayProjection: onCreate pid=${android.os.Process.myPid()} " +
                "retainedSession=${CarPlayRuntime.isRunning()}",
        )
        svmWatcher = SvmCameraWatcher(mainHandler, { AppLog.i(it) }) { active ->
            if (active) {
                // 让出：使之前排队的恢复任务失效；会话不断，投影页被系统 stop 是自然结果。
                svmGeneration++
                AppLog.i("CarPlayProjection: SVM started，会话保持、画面让出")
            } else {
                scheduleSvmRecovery()
            }
        }
        svmWatcher.register(this)
        nightSource = HumaxNightSource(this) { night ->
            CarPlayRuntime.setNightMode(night)
        }

        val overlay = findViewById<View>(R.id.carplay_overlay)
        val statusText = findViewById<android.widget.TextView>(R.id.carplay_status)
        val hintText = findViewById<android.widget.TextView>(R.id.carplay_hint)
        hintText.text = getString(R.string.carplay_hint_wireless)

        // 遮罩可见（没连上）时点一下 = 立即手动重连。
        // 之前失败后只能「按返回再进一次」，界面文案自己都这么提示，很蠢。
        overlay.setOnClickListener {
            if (overlay.visibility != View.VISIBLE) return@setOnClickListener
            if (CarPlayRuntime.state.value.connected) return@setOnClickListener
            AppLog.i("CarPlayProjection: 用户点屏幕手动重连")
            val holder = surfaceView.holder
            val w = holder.surfaceFrame.width().coerceAtLeast(640)
            val h = holder.surfaceFrame.height().coerceAtLeast(480)
            // 重建要过 MFi + 建组，放后台线程，别卡主线程
            Thread({
                CarPlayRuntime.start(applicationContext, holder.surface ?: lastSurface, w, h, manual = true)
            }, "carplay-manual-retry").start()
        }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                CarPlayRuntime.state.collect { s ->
                    statusText.text = s.status
                    if (s.hotspot.isNotEmpty()) hintText.text = getString(R.string.carplay_hotspot, s.hotspot)
                    if (s.connected) {
                        // 信令通了就收遮罩；画面由 MediaCodec 直接画到 Surface。
                        overlay.visibility = View.GONE
                    } else {
                        overlay.visibility = View.VISIBLE
                        statusText.setTextColor(if (s.failed) 0xFFFF8A80.toInt() else 0xB3FFFFFF.toInt())
                    }
                    AppLog.i("CarPlayProjection: running=${s.running} connected=${s.connected} ${s.status}")
                }
            }
        }
    }

    private val surfaceCallback = object : SurfaceHolder.Callback {
        override fun surfaceCreated(holder: SurfaceHolder) {
            val w = holder.surfaceFrame.width()
            val h = holder.surfaceFrame.height()
            AppLog.i("CarPlayProjection: surfaceCreated ${w}x$h")
            lastSurface = holder.surface
            if (svmWatcher.active && !CarPlayRuntime.isRunning()) {
                // 冷启动时全景开着：推迟启动/接管，等 STOPED 恢复逻辑补起。
                // 倒车画面必须正常显示，不能被 CarPlay 顶掉（安全项）。
                AppLog.i("CarPlayProjection: SVM active，推迟 CarPlay 启动")
            } else if (CarPlayRuntime.isRunning()) {
                // 会话还活着（用户从首页又点「打开投屏」）：只把画面热挂回解码器，
                // 不重走 MFi + Wi-Fi 建组 —— 否则每次进来都像重新连接一遍
                // （2026-12-03 用户反馈：「为什么不能够持续镜像」）。
                started = true
                CarPlayRuntime.attachSurface(holder.surface, w, h)
            } else if (!started) {
                started = true
                CarPlayRuntime.start(applicationContext, holder.surface, w, h)
            } else {
                CarPlayRuntime.attachSurface(holder.surface, w, h)
            }
        }

        override fun surfaceChanged(holder: SurfaceHolder, format: Int, w: Int, h: Int) {
            AppLog.i("CarPlayProjection: surfaceChanged ${w}x$h")
        }

        override fun surfaceDestroyed(holder: SurfaceHolder) {
            AppLog.i("CarPlayProjection: surfaceDestroyed")
            if (surfaceView.holder.surface == null) lastSurface = null
            // 只解绑画面，不断会话：旋转 / 切后台回来不该让 iPhone 掉线。
            CarPlayRuntime.attachSurface(null, 0, 0)
        }
    }

    /**
     * 前台注入兜底：固件对部分方控键既广播又注入，Router 去重保证只动作一次。
     * ownsKey 门控在 HumaxWheelKeys 内，Back/音量等表外键不吞。
     */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (HumaxWheelKeys.handleKeyEvent(event, "window")) return true
        return super.dispatchKeyEvent(event)
    }

    /** SVM 退出：延迟 400ms 等 SVM 释放解码器/摄像头（立刻申请必失败），再补起/重挂。 */
    private fun scheduleSvmRecovery() {
        val generation = ++svmGeneration
        mainHandler.postDelayed({
            if (generation != svmGeneration || isFinishing || isDestroyed) return@postDelayed
            maybeStartDeferred()
            recoverSvmVideo(generation, attempt = 0)
        }, SVM_RECOVERY_DELAY_MS)
    }

    /** 冷启动被 SVM 推迟的在此补起。 */
    private fun maybeStartDeferred() {
        if (started || CarPlayRuntime.isRunning()) return
        val holder = surfaceView.holder
        val surface = holder.surface ?: return
        if (!surface.isValid) return
        val w = holder.surfaceFrame.width().coerceAtLeast(640)
        val h = holder.surfaceFrame.height().coerceAtLeast(480)
        started = true
        AppLog.i("CarPlayProjection: SVM 退出，补起 CarPlay ${w}x$h")
        CarPlayRuntime.start(applicationContext, surface, w, h)
    }

    private fun recoverSvmVideo(generation: Int, attempt: Int) {
        if (generation != svmGeneration || svmWatcher.active || isFinishing || isDestroyed) return
        val now = android.os.SystemClock.elapsedRealtime()
        // 去重：STOPED 与 onResume 兜底会重复触发。
        if (now - lastSvmRebindMs < 500) return
        val surface = surfaceView.holder.surface
        if (resumed && surface != null && surface.isValid && CarPlayRuntime.rebindSurface()) {
            lastSvmRebindMs = now
            AppLog.i("CarPlayProjection: SVM 恢复重挂成功 attempt=$attempt")
            return
        }
        if (attempt < 5) {
            val delay = 200L shl attempt // 200/400/800/1600/3200
            AppLog.i("CarPlayProjection: SVM 恢复未就绪 attempt=$attempt，${delay}ms 后重试")
            mainHandler.postDelayed({ recoverSvmVideo(generation, attempt + 1) }, delay)
        } else {
            AppLog.w("CarPlayProjection: SVM 恢复放弃（5 次重试后仍无有效 Surface/会话）")
        }
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        val w = surfaceView.width.toFloat().takeIf { it > 0 } ?: resources.displayMetrics.widthPixels.toFloat()
        val h = surfaceView.height.toFloat().takeIf { it > 0 } ?: resources.displayMetrics.heightPixels.toFloat()
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN ->
                CarPlayRuntime.sendTouch(ev.x / w, ev.y / h, true)
            MotionEvent.ACTION_MOVE ->
                CarPlayRuntime.sendTouch(ev.x / w, ev.y / h, true)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP ->
                CarPlayRuntime.sendTouch(ev.x / w, ev.y / h, false)
            MotionEvent.ACTION_CANCEL ->
                CarPlayRuntime.sendTouch(ev.x / w, ev.y / h, false)
        }
        return super.dispatchTouchEvent(ev)
    }

    override fun onBackPressed() {
        if (com.qplay.app.floating.ProjectionExit.backToDesktop(this)) return
        // 故意不 stop：CarPlay 会话留在进程里，跟 CarLife/CarLink 一样 ——
        // 用户回首页后 iPhone 不掉线，再点「打开投屏」直接回到镜像画面；
        // 只有首页的「断开 CarPlay」才会真正断开会话（2026-12-03 用户要求）。
        val intent = Intent(this, com.andrerinas.openheadunit.main.MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        OwnScreenStart.start(this, intent)
        finish()
    }

    override fun onResume() {
        super.onResume()
        resumed = true
        com.qplay.app.floating.ProjectionRegistry.enter(this)
        // 先读 Global 校准 SVM 状态；广播全漏、靠用户切回时同样走恢复。
        // 无此协议的设备（supported=false）不做额外 resume 恢复，避免影响其他车机。
        svmWatcher.refresh(this)
        if (svmWatcher.supported && !svmWatcher.active) scheduleSvmRecovery()
        nightSource.start()
    }

    override fun onPause() {
        resumed = false
        nightSource.stop()
        super.onPause()
    }

    override fun onDestroy() {
        svmGeneration++
        mainHandler.removeCallbacksAndMessages(null)
        svmWatcher.close(this)
        nightSource.close()
        com.qplay.app.floating.ProjectionRegistry.leave(this)
        super.onDestroy()
        // 不 stop：Activity 销毁（返回首页 / 系统回收界面）不代表要断开 iPhone 的 CarPlay，
        // 会话由 CarPlayRuntime 持有，只有「断开 CarPlay」或切走模式才停（2026-12-03）。
        AppLog.i("CarPlayProjection: onDestroy（会话保持）")
    }

    companion object {
        /** SVM 释放解码器/摄像头需几百 ms，STOPED 后延迟再重建（固件建议 300~500ms）。 */
        private const val SVM_RECOVERY_DELAY_MS = 400L

        fun intent(context: android.app.Activity): Intent =
            Intent(context, CarPlayProjectionActivity::class.java)
    }
}
