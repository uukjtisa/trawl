package com.junkfood.seal.ui.bubble

// NEW FILE (Trawl project, 2026-08-25). Not inherited from upstream.
//
// The floating download bubble: WindowManager overlays hosting ComposeViews.
//
// THE TRAP THAT MAKES THIS NON-OBVIOUS. A ComposeView only works inside a window that provides
// three owners through the view tree -- a LifecycleOwner, a ViewModelStoreOwner and a
// SavedStateRegistryOwner. An Activity supplies all three; a Service supplies none, so a
// ComposeView added straight to an overlay window crashes on its FIRST COMPOSITION with a
// ViewTreeLifecycleOwner error. This service therefore implements all three itself and attaches
// them with setViewTreeOwners before any view is added.
//
// THREE WINDOWS, NOT ONE. The bubble, its panel and the drop-X are separate overlay windows.
// The tempting alternative -- one full-screen overlay laying all three out inside it -- does not
// work: an AndroidComposeView consumes the touches that reach it, so a full-screen one makes
// every app underneath untouchable. Keeping each piece in a window the size of the piece means
// the rest of the screen is simply not ours, which is the correct default for an overlay.
//
// IT DEGRADES TO NOTHING DANGEROUS. SYSTEM_ALERT_WINDOW is a special permission the user grants
// by hand in Settings and can revoke silently at any time, and on this Huawei ROM background
// services are killed aggressively. So the bubble is an ENHANCEMENT, never the only way to see
// progress: the existing download notification is untouched and remains the guaranteed
// surface. If the permission is missing or revoked the service stops itself immediately rather
// than throwing, and the user simply has the notification they always had.

import android.content.res.Configuration
import android.graphics.PointF
import android.os.Handler
import android.os.Looper
import android.view.HapticFeedbackConstants
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.view.Gravity
import android.view.WindowManager
import androidx.compose.ui.platform.ComposeView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.junkfood.seal.MainActivity
import com.junkfood.seal.R
import com.junkfood.seal.download.DownloaderV2
import com.junkfood.seal.util.PreferenceUtil
import com.junkfood.seal.util.TrawlLog
import kotlin.math.hypot
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import com.junkfood.seal.util.matchUrlFromSharedText
import com.junkfood.seal.QuickDownloadActivity
import android.view.MotionEvent
import android.view.KeyEvent
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.setValue
import com.junkfood.seal.download.Task
import com.junkfood.seal.util.BUBBLE_MODE
import com.junkfood.seal.util.BUBBLE_MODE_AUDIO
import com.junkfood.seal.util.BUBBLE_MODE_VIDEO
import com.junkfood.seal.util.BUBBLE_PANEL_H
import com.junkfood.seal.util.BUBBLE_PANEL_W
import com.junkfood.seal.util.PreferenceUtil.updateInt
import com.junkfood.seal.util.DownloadUtil
import com.junkfood.seal.util.Duplicates
import com.junkfood.seal.util.PreferenceUtil.getInt
import com.junkfood.seal.util.makeToast
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue

class BubbleService :
    Service(), LifecycleOwner, ViewModelStoreOwner, SavedStateRegistryOwner, KoinComponent {

    private val lifecycleRegistry = LifecycleRegistry(this)
    private val store = ViewModelStore()
    private val savedStateController = SavedStateRegistryController.create(this)

    // Injected here rather than routed through the Activity. DownloaderV2 is a process-scoped
    // Koin singleton, and the whole point of the bubble is that it works while the app's UI is
    // gone -- an action posted to a composition that may not exist is an action that silently
    // does nothing.
    private val downloader: DownloaderV2 by inject()

    override val lifecycle: Lifecycle
        get() = lifecycleRegistry

    override val viewModelStore: ViewModelStore
        get() = store

    override val savedStateRegistry: SavedStateRegistry
        get() = savedStateController.savedStateRegistry

    private var windowManager: WindowManager? = null

    private var bubbleView: BubbleTouch? = null
    private var bubbleContent: ComposeView? = null
    private var noticeView: ComposeView? = null
    private var panelView: ComposeView? = null
    private var dropView: ComposeView? = null

    private lateinit var bubbleParams: WindowManager.LayoutParams
    private lateinit var panelParams: WindowManager.LayoutParams

    private val ui = BubbleUi()
    private lateinit var motion: BubbleMotion
    private val main = Handler(Looper.getMainLooper())
    private val scope = MainScope()

    /** Where the bubble lives when no window is open: it goes back there. */
    private var homeX = 0f
    private var homeY = 0f

    /** From window coordinates to the screen's. They differ by the status bar on some phones. */
    private var originX = 0
    private var originY = 0

    /** Downloads started from here on Video or Audio. Nobody is looking at a sheet for these. */
    private val fastIds = HashSet<String>()

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private val screenW: Int
        get() = resources.displayMetrics.widthPixels

    private val screenH: Int
        get() = resources.displayMetrics.heightPixels

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        savedStateController.performAttach()
        savedStateController.performRestore(null)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)

        // Checked here rather than trusted from the caller: the user can revoke this in Settings
        // while the app is running, and the first we would otherwise hear about it is a crash.
        if (!canDrawOverlays(this)) {
            TrawlLog.w("Bubble: overlay permission missing, falling back to the notification")
            stopSelf()
            return
        }

        isRunning = true
        startForeground(NOTIFICATION_ID, buildNotification())
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_START)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        addBubble()
        followTasks()
    }

    /** Every overlay in here shares these flags; only size, gravity and touchability differ. */
    private fun overlayParams(extraFlags: Int = 0): WindowManager.LayoutParams =
        WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            else @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE,
            // NOT_FOCUSABLE keeps the keyboard and the back button working in whatever app is
            // underneath -- an overlay that steals focus makes every other app feel broken. It
            // also implies NOT_TOUCH_MODAL, so touches outside our windows are not ours either.
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or extraFlags,
            PixelFormat.TRANSLUCENT,
        )

    private fun compose(content: @androidx.compose.runtime.Composable () -> Unit): ComposeView =
        ComposeView(this).apply {
            // Without these three the first composition throws. See the file header.
            setViewTreeLifecycleOwner(this@BubbleService)
            setViewTreeViewModelStoreOwner(this@BubbleService)
            setViewTreeSavedStateRegistryOwner(this@BubbleService)
            setContent(content)
        }

    private fun addBubble() {
        val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        windowManager = wm

        bubbleParams =
            overlayParams(WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS).apply {
                gravity = Gravity.TOP or Gravity.START
                // Places the visible circle 16dp from the edge, not the window.
                x = screenW - dp(BUBBLE_SIZE_DP + 16 + BUBBLE_PAD_DP)
                y = screenH / 2
            }
        homeX = bubbleParams.x.toFloat()
        homeY = bubbleParams.y.toFloat()
        motion = BubbleMotion(homeX, homeY, ::animationsOn, ::place)

        val content = compose { BubbleOverlay(ui) }
        val view = BubbleTouch(this, touch)
        // The window's root is what Compose asks for these, so the wrapper needs them too.
        view.setViewTreeLifecycleOwner(this)
        view.setViewTreeViewModelStoreOwner(this)
        view.setViewTreeSavedStateRegistryOwner(this)
        view.addView(content)

        bubbleContent = content
        bubbleView = view
        runCatching { wm.addView(view, bubbleParams) }
            .onFailure {
                // A revoked permission surfaces here as a BadTokenException. Stopping is the
                // correct response: the notification is still doing its job.
                TrawlLog.e("Bubble: could not add overlay", it)
                stopSelf()
            }
    }

    // ── moving ───────────────────────────────────────────────────────────────────────────────

    private fun animationsOn(): Boolean =
        Settings.Global.getFloat(contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0f

    private fun place(x: Float, y: Float) {
        val view = bubbleView ?: return
        bubbleParams.x = x.roundToInt()
        bubbleParams.y = y.roundToInt()
        runCatching { windowManager?.updateViewLayout(view, bubbleParams) }
    }

    private val touch =
        object : BubbleTouch.Listener {
            private var fromX = 0f
            private var fromY = 0f

            override fun onPress(down: Boolean) {
                ui.pressed = down
            }

            override fun onTap() = togglePanel()

            override fun onDragStart() {
                fromX = motion.currentX
                fromY = motion.currentY
                bubbleView?.let {
                    val at = IntArray(2)
                    it.getLocationOnScreen(at)
                    originX = at[0] - bubbleParams.x
                    originY = at[1] - bubbleParams.y
                }
                ui.dragging = true
                // A panel anchored to a bubble that is moving would have to chase it.
                closePanel()
                dismissNotice()
                showDropTarget()
            }

            override fun onDrag(dx: Float, dy: Float) = drag(fromX + dx, fromY + dy)

            override fun onDragEnd(speedX: Float, speedY: Float) = release(speedX, speedY)
        }

    /** Follows the finger, unless the X has hold of it. */
    private fun drag(x: Float, y: Float) {
        val drain = drainAt()
        val away = drain?.let { hypot(x - it.x, y - it.y) } ?: Float.MAX_VALUE
        // Lets go later than it grabs, or a finger on the line would make it flicker.
        val held = away < dp(if (ui.hot) PULL_OUT_DP else PULL_IN_DP)
        if (held != ui.hot) {
            ui.hot = held
            bubbleView?.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
        }
        if (held && drain != null) motion.to(drain.x, drain.y, Feel.MAGNET)
        else
            motion.to(
                x.coerceIn(-dp(8).toFloat(), (screenW - dp(52)).toFloat()),
                y.coerceIn(topmost(), lowest()),
                Feel.FOLLOW,
            )
    }

    private fun release(speedX: Float, speedY: Float) {
        ui.dragging = false
        hideDropTarget()
        if (ui.hot) {
            // Dismissed for THIS run only. The bubble is a per-download surface; killing it for
            // good is a decision that belongs to the panel's "Turn off" and to Settings, not to
            // a drag someone made to get it out of the way of one video.
            TrawlLog.i("Bubble: dismissed by drop")
            ui.leaving = true
            main.postDelayed({ stopSelf() }, DRAIN_MS)
            return
        }
        settle(speedX, speedY)
    }

    /** Where the bubble's window has to be to sit exactly on the X. Null until the X is drawn. */
    private fun drainAt(): PointF? {
        val drop = dropView?.takeIf { it.width > 0 } ?: return null
        val at = IntArray(2)
        drop.getLocationOnScreen(at)
        val half = dp(BUBBLE_WINDOW_DP) / 2f
        return PointF(
            at[0] + drop.width / 2f - originX - half,
            at[1] + drop.height / 2f - originY - half,
        )
    }

    private fun topmost() = dp(24).toFloat()

    private fun lowest() = (screenH - dp(BUBBLE_WINDOW_DP)).toFloat().coerceAtLeast(topmost())

    private fun edge(left: Boolean): Float =
        (if (left) dp(8) - dp(BUBBLE_PAD_DP) else screenW - dp(BUBBLE_SIZE_DP + 8 + BUBBLE_PAD_DP))
            .toFloat()

    /**
     * Lands at a side, keeping the speed it was let go with.
     *
     * A throw counts from where it would have ended up, so a flick crosses the screen without
     * being dragged past the middle. Left free-floating, a bubble ends up parked over whatever
     * is being read.
     */
    private fun settle(speedX: Float = 0f, speedY: Float = 0f) {
        val middle = motion.currentX + speedX * GLIDE_SECONDS + dp(BUBBLE_WINDOW_DP) / 2f
        homeX = edge(left = middle < screenW / 2f)
        homeY = (motion.currentY + speedY * GLIDE_SECONDS).coerceIn(topmost(), lowest())
        val most = dp(FASTEST_DP).toFloat()
        motion.to(
            homeX, homeY, Feel.LAND, speedX.coerceIn(-most, most), speedY.coerceIn(-most, most),
        )
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        // Turned sideways, its old place may be off the screen.
        if (!::motion.isInitialized || ui.dragging || ui.leaving) return
        closePanel()
        dismissNotice()
        settle()
    }

    private fun showDropTarget() {
        val wm = windowManager ?: return
        if (dropView != null) return
        val params =
            overlayParams(WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE).apply {
                gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
                // The composable centres a 58dp circle inside a 90dp box, so half the difference
                // comes back off the bottom inset to land the circle where the contract puts it.
                y = dp(DROP_BOTTOM_DP - (DROP_BOX_DP - DROP_SIZE_DP) / 2)
            }
        val view = compose { BubbleDropTarget(ui) }
        dropView = view
        runCatching { wm.addView(view, params) }.onFailure { dropView = null }
    }

    private fun hideDropTarget(now: Boolean = false) {
        val gone = dropView ?: return
        dropView = null
        // It fades by itself once nothing is being dragged; the window only has to wait for that.
        takeAway(gone, if (now) 0L else FADE_MS)
    }

    /** Windows still playing their way out, so the service can end without leaving one behind. */
    private val leavingViews = HashSet<ComposeView>()

    private fun takeAway(view: ComposeView, afterMs: Long) {
        leavingViews += view
        val remove = Runnable {
            if (!leavingViews.remove(view)) return@Runnable
            runCatching { windowManager?.removeView(view) }
            view.disposeComposition()
        }
        if (afterMs == 0L) remove.run() else main.postDelayed(remove, afterMs)
    }

    // ── the panel ────────────────────────────────────────────────────────────────────────────

    /**
     * Tapping the bubble opens the panel, and taps it shut again.
     *
     * The debounce is not a nicety. The panel window watches for outside touches, and a tap on
     * the BUBBLE is outside the panel -- so it has already closed by the time this runs, and
     * without the guard the tap would immediately open a fresh one. Two correct behaviours
     * cancelling out into "tapping it while expanded does nothing".
     */
    private fun togglePanel() {
        if (System.currentTimeMillis() - closedByOutsideTouchAt < REOPEN_GUARD_MS) return
        if (panelView != null) closePanel() else openPanel()
    }

    /** When an outside touch last closed the panel. See [togglePanel]. */
    private var closedByOutsideTouchAt = 0L

    private fun openPanel() {
        val wm = windowManager ?: return
        if (panelView != null) return
        dismissNotice(keep = true)
        // Beside where it already is. Messenger sends its bubble to the top first, because its
        // window fills the screen; this one is small enough to open in place.
        val wide = screenW > screenH
        val left = homeX + dp(BUBBLE_WINDOW_DP) / 2f < screenW / 2f
        val place =
            PanelPlace(
                bubbleTop = homeY.toInt(),
                bubbleSize = dp(BUBBLE_WINDOW_DP),
                top = topmost().toInt(),
                bottom = screenH - dp(8),
                wanted = dp(PANEL_REST_DP + PANEL_LIST_DP),
            )
        panelParams =
            // NOT overlayParams(): this one must be FOCUSABLE, because it hosts a text field and
            // an unfocusable window gets no keyboard. That is also what makes the clipboard
            // readable here -- since Android 10 only the focused app may read it, which is why
            // the first version had to bounce the paste to MainActivity instead.
            WindowManager.LayoutParams(
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                    else @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE,
                    // NOT_TOUCH_MODAL so the rest of the screen still belongs to the app
                    // underneath; WATCH_OUTSIDE_TOUCH so a tap out there closes the panel
                    // instead of leaving a focus-stealing window stranded on someone's screen.
                    WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                        WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
                    PixelFormat.TRANSLUCENT,
                )
                .apply {
                    softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                gravity = Gravity.TOP or Gravity.START
                // Under or over the bubble, or beside it when the screen is lying down.
                panelX = { width ->
                    val beside = dp(BUBBLE_WINDOW_DP)
                    if (!wide) (if (left) dp(10) else screenW - dp(10) - width)
                    else if (left) edge(true).toInt() + beside
                    else edge(false).toInt() - width
                }
                panelRoom = if (wide) screenH - dp(8) - topmost().toInt() else place.room
                val savedW = BUBBLE_PANEL_W.getInt()
                val savedH = BUBBLE_PANEL_H.getInt()
                ui.sized = savedW > 0 && savedH > 0
                if (ui.sized) {
                    // Saved on another screen, or with the bubble somewhere roomier.
                    width = resized(dp(savedW), 0, dp(PANEL_LEAST_W_DP), widestPanel())
                    height = resized(dp(savedH), 0, dp(PANEL_LEAST_H_DP), panelRoom)
                }
                x = panelX(if (ui.sized) width else dp(BUBBLE_PANEL_WIDTH_DP))
                y = place.y(if (ui.sized) height else dp(PANEL_REST_DP))
            }
        val shown = mutableStateOf(true)
        panelShown = shown
        val originInPanel =
            ((edge(left) + dp(BUBBLE_WINDOW_DP) / 2f - panelParams.x) /
                    (if (ui.sized) panelParams.width else dp(BUBBLE_PANEL_WIDTH_DP)))
                .coerceIn(0f, 1f)
        // Made once, out here: the first drag redraws the window, and one made in there would be
        // swapped for a new one that never saw the finger go down.
        val resize = resizer(fromLeft = !left, fromTop = place.above && !wide)
        val view =
            compose {
                GrowFromBubble(shown.value, originInPanel, if (place.above && !wide) 1f else 0f) { BubblePanel(
                    listMaxDp =
                        if (wide) PANEL_LIST_DP
                        else
                            ((place.room / resources.displayMetrics.density).toInt() - PANEL_REST_DP)
                                .coerceIn(PANEL_LIST_MIN_DP, PANEL_LIST_DP),
                    sized = ui.sized,
                    gripLeft = !left,
                    gripTop = place.above && !wide,
                    resize = resize,
                    onInputFocus = {
                        typing = it
                        placePanel()
                    },
                    onAction = ::runAction,
                    onRetryFailed = { downloader.retryAllFailed() },
                    onClear = BubbleTasks::forgetSettled,
                    onDownload = ::startDownload,
                    onReadClipboard = ::readClipboard,
                    notice = ui.notice,
                    onNoticeDismiss = { dismissNotice() },
                    onClose = { closePanel() },
                    onHide = {
                        closePanel()
                        stopSelf()
                    },
                    onTurnOff = {
                        closePanel()
                        // Off means off: the preference is what the next download consults, so
                        // turning it off here without writing it would bring the bubble straight
                        // back on the next link.
                        PreferenceUtil.switchFloatingBubble(false)
                        stopSelf()
                    },
                ) }
            }
        // A focusable overlay receives the BACK key. Unhandled, it would reach whatever app is
        // underneath -- so the user's "close this" would navigate someone else's app instead.
        view.isFocusableInTouchMode = true
        view.setOnKeyListener { _, code, event ->
            if (code == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP) {
                closePanel()
                true
            } else false
        }
        // ACTION_OUTSIDE arrives because of FLAG_WATCH_OUTSIDE_TOUCH. The touch itself still goes
        // to the app below; we only learn that it happened, which is all that is needed to close.
        view.setOnTouchListener { _, event ->
            if (event.action == MotionEvent.ACTION_OUTSIDE) {
                closedByOutsideTouchAt = System.currentTimeMillis()
                closePanel()
                true
            } else false
        }
        typing = false
        panelY = { height ->
            if (wide) homeY.toInt().coerceAtMost(screenH - dp(8) - height).coerceAtLeast(topmost().toInt())
            else place.y(height)
        }
        // Its height is only known once it is drawn, and changes as rows come and go. Posted: a
        // window cannot be moved from inside its own layout pass.
        view.addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ -> v.post(::placePanel) }
        panelView = view
        runCatching {
                wm.addView(view, panelParams)
                view.requestFocus()
            }
            .onFailure { panelView = null }
    }

    private var panelShown: MutableState<Boolean>? = null
    private var panelY: (Int) -> Int = { 0 }
    private var panelX: (Int) -> Int = { 0 }

    /** The tallest it may get where it is now. */
    private var panelRoom = 0

    private fun widestPanel() = screenW - dp(if (screenW > screenH) 20 + BUBBLE_WINDOW_DP else 20)

    /** The corner away from the bubble moves; the edges beside the bubble stay where they are. */
    private fun resizer(fromLeft: Boolean, fromTop: Boolean) =
        object : PanelResize {
            private var startW = 0
            private var startH = 0
            private var moved = false

            override fun start() {
                val view = panelView ?: return
                startW = view.width
                startH = view.height
                moved = false
            }

            override fun by(dx: Float, dy: Float) {
                val view = panelView ?: return
                if (startW == 0 || !moved && hypot(dx, dy) < dp(6)) return
                moved = true
                val w = (if (fromLeft) -dx else dx).roundToInt()
                val h = (if (fromTop) -dy else dy).roundToInt()
                panelParams.width = resized(startW, w, dp(PANEL_LEAST_W_DP), widestPanel())
                panelParams.height = resized(startH, h, dp(PANEL_LEAST_H_DP), panelRoom)
                ui.sized = true
                panelParams.x = panelX(panelParams.width)
                panelParams.y =
                    panelY(panelParams.height).let { if (typing) minOf(it, dp(TYPING_Y_DP)) else it }
                // Place and size in one call, or the still edges would shake.
                runCatching { windowManager?.updateViewLayout(view, panelParams) }
            }

            override fun end() {
                if (!moved) return
                val density = resources.displayMetrics.density
                BUBBLE_PANEL_W.updateInt((panelParams.width / density).roundToInt())
                BUBBLE_PANEL_H.updateInt((panelParams.height / density).roundToInt())
            }

            override fun reset() {
                val view = panelView ?: return
                BUBBLE_PANEL_W.updateInt(0)
                BUBBLE_PANEL_H.updateInt(0)
                ui.sized = false
                panelParams.width = WindowManager.LayoutParams.WRAP_CONTENT
                panelParams.height = WindowManager.LayoutParams.WRAP_CONTENT
                panelParams.x = panelX(dp(BUBBLE_PANEL_WIDTH_DP))
                runCatching { windowManager?.updateViewLayout(view, panelParams) }
            }
        }

    /** The field has the keyboard, which would cover a window opened low on the screen. */
    private var typing = false

    private fun placePanel() {
        val view = panelView?.takeIf { it.height > 0 } ?: return
        // A chosen size is known before it is drawn; going by what is drawn would trail behind.
        val height = panelParams.height.takeIf { it > 0 } ?: view.height
        val y = panelY(height).let { if (typing) minOf(it, dp(TYPING_Y_DP)) else it }
        if (y == panelParams.y) return
        panelParams.y = y
        runCatching { windowManager?.updateViewLayout(view, panelParams) }
    }

    private fun readClipboard(): String {
        val clip = getSystemService(Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
        val text =
            clip?.primaryClip?.getItemAt(0)?.coerceToText(this)?.toString().orEmpty()
        // Links only, deliberately. The raw-text fallback that used to be here meant copying a
        // paragraph put a paragraph in the field -- and with the watcher on, it would have tried
        // to download one.
        return matchUrlFromSharedText(text).orEmpty().takeIf {
            it.startsWith("http://") || it.startsWith("https://")
        } ?: ""
    }

    /**
     * On "Ask first" the link goes to QuickDownloadActivity, the app's own share entry point:
     * choosing a format is a whole screen's worth of decisions. On Video or Audio there is nothing
     * to choose, so it is queued right here with the saved preset.
     */
    private fun startDownload(url: String) {
        val link = url.trim()
        if (link.isBlank()) return
        when (BUBBLE_MODE.getInt()) {
            BUBBLE_MODE_VIDEO -> queueNow(link, audio = false)
            BUBBLE_MODE_AUDIO -> queueNow(link, audio = true)
            else -> openSheet(link)
        }
    }

    private fun openSheet(link: String, pickFor: String? = null) {
        closePanel()
        val intent =
            Intent(this, QuickDownloadActivity::class.java).apply {
                action = Intent.ACTION_SEND
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, link)
                pickFor?.let { putExtra(QuickDownloadActivity.EXTRA_PICK_FOR, it) }
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        runCatching { startActivity(intent) }
            .onFailure { TrawlLog.e("Bubble: could not open the download sheet", it) }
    }

    private fun queueNow(text: String, audio: Boolean, again: Boolean = false) {
        val link = matchUrlFromSharedText(text).orEmpty()
        if (!link.startsWith("http")) {
            makeToast(R.string.url_empty)
            return
        }
        if (!PreferenceUtil.isNetworkAvailableForDownload()) {
            makeToast(PreferenceUtil.getNetworkErrorMessage())
            return
        }
        scope.launch {
            val here =
                if (again) null
                else withContext(Dispatchers.IO) { Duplicates.of(listOf(link)).firstOrNull() }
            if (here != null) {
                say(
                    BubbleNotice(
                        title = here.videoTitle,
                        reason = getString(R.string.bubble_already_here),
                        failed = false,
                        action = getString(R.string.download_again),
                    ) {
                        dismissNotice()
                        queueNow(link, audio, again = true)
                    }
                )
                return@launch
            }
            val preferences =
                DownloadUtil.DownloadPreferences.createFromPreferences().copy(extractAudio = audio)
            val task = Task(url = link, preferences = preferences, fast = true)
            fastIds += task.id
            downloader.enqueue(task)
        }
    }

    // ── saying what happened ─────────────────────────────────────────────────────────────────

    /** Hops when a download lands, and says why when a fast one does not. */
    private fun followTasks() {
        scope.launch {
            var before = BubbleTasks.tasks.value.associate { it.id to it.state }
            BubbleTasks.tasks.collect { rows ->
                for (row in rows) {
                    if (before[row.id] == row.state) continue
                    if (row.finished) ui.cheers++
                    if (row.error && row.id in fastIds) sayFailed(row)
                }
                before = rows.associate { it.id to it.state }
            }
        }
    }

    private fun sayFailed(row: BubbleTask) =
        say(
            BubbleNotice(
                title = row.title,
                reason = row.reason.ifBlank { getString(R.string.download_error_msg) },
                failed = true,
                action = getString(if (row.pick) R.string.pick_items else R.string.retry),
            ) {
                dismissNotice()
                runAction(row.id, if (row.pick) BubbleAction.PICK else BubbleAction.RETRY)
            }
        )

    private val noticeTimeout = Runnable { dismissNotice() }

    /** In the open window when there is one, otherwise on a card beside the bubble. */
    private fun say(notice: BubbleNotice) {
        dismissNotice()
        ui.notice = notice
        main.postDelayed(noticeTimeout, NOTICE_MS)
        if (panelView != null || ui.dragging) return
        val wm = windowManager ?: return
        val left = homeX + dp(BUBBLE_WINDOW_DP) / 2f < screenW / 2f
        val params =
            overlayParams().apply {
                gravity = Gravity.TOP or Gravity.START
                x =
                    if (left) homeX.toInt() + dp(BUBBLE_WINDOW_DP)
                    else homeX.toInt() - dp(BUBBLE_NOTICE_WIDTH_DP)
                y = homeY.toInt()
            }
        val view = compose { BubbleNoticeWindow(notice, left) { dismissNotice() } }
        noticeView = view
        runCatching { wm.addView(view, params) }.onFailure { noticeView = null }
    }

    /** @param keep only the card beside the bubble goes: the opening window shows it instead. */
    private fun dismissNotice(keep: Boolean = false) {
        if (!keep) {
            main.removeCallbacks(noticeTimeout)
            ui.notice = null
        }
        noticeView?.let { takeAway(it, 0L) }
        noticeView = null
    }

    private fun closePanel() {
        val gone = panelView ?: return
        panelView = null
        panelShown?.value = false
        // On its way out it must not hold the keyboard or catch a touch.
        panelParams.flags =
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        runCatching { windowManager?.updateViewLayout(gone, panelParams) }
        takeAway(gone, FADE_MS)
    }

    private fun runAction(taskId: String, action: BubbleAction) {
        when (action) {
            BubbleAction.PAUSE -> downloader.pause(taskId)
            BubbleAction.RESUME -> downloader.resume(taskId)
            BubbleAction.CANCEL -> downloader.cancel(taskId)
            BubbleAction.PICK ->
                downloader.getTaskStateMap().keys.firstOrNull { it.id == taskId }?.let {
                    openSheet(it.url, pickFor = it.id)
                }
            // restart() wants the Task itself, and the id is all the overlay has -- it is
            // deliberately holding a flat snapshot, not live domain objects.
            BubbleAction.RETRY ->
                downloader.getTaskStateMap().keys.firstOrNull { it.id == taskId }?.let {
                    downloader.restart(it)
                }
        }
    }

    private fun buildNotification(): Notification {
        val manager = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel =
                NotificationChannel(
                    CHANNEL_ID,
                    getString(R.string.bubble_channel_name),
                    // LOW: this notification exists because a foreground service is required to
                    // have one, not because it has anything to say. It should never make a sound.
                    NotificationManager.IMPORTANCE_LOW,
                )
            manager.createNotificationChannel(channel)
        }
        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_trawl)
            .setContentTitle(getString(R.string.bubble_running))
            .setOngoing(true)
            .build()
    }

    override fun onDestroy() {
        isRunning = false
        // Settled rows do not outlive the window that showed them. Anything still in flight
        // does -- running, queued or paused -- so closing the window mid-download and reopening it
        // shows the download still going.
        BubbleTasks.forgetSettled()
        scope.cancel()
        if (::motion.isInitialized) motion.stop()
        closePanel()
        hideDropTarget(now = true)
        dismissNotice()
        main.removeCallbacksAndMessages(null)
        leavingViews.toList().forEach { takeAway(it, 0L) }
        bubbleView?.let { view -> runCatching { windowManager?.removeView(view) } }
        bubbleContent?.disposeComposition()
        bubbleView = null
        bubbleContent = null
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
        store.clear()
        super.onDestroy()
    }

    companion object {
        /** Whether the overlay is up, so the home screen's control can say so. */
        var isRunning by mutableStateOf(false)
            private set

        private const val CHANNEL_ID = "trawl_bubble"
        private const val NOTIFICATION_ID = 4210

        /**
         * How long after an outside-touch close a bubble tap is treated as part of that same
         * gesture rather than as a fresh "open".
         */
        private const val REOPEN_GUARD_MS = 350L

        /** `.dropx{bottom:26px}` and its 58px circle, inside the composable's 90dp box. */
        private const val DROP_BOTTOM_DP = 26
        private const val DROP_SIZE_DP = 58
        private const val DROP_BOX_DP = 90

        /** How near the X catches the bubble, and how far it takes to pull it loose. */
        private const val PULL_IN_DP = 84
        private const val PULL_OUT_DP = 124

        /** How far ahead a throw is judged, and the fastest one that still reads as a move. */
        private const val GLIDE_SECONDS = 0.18f
        private const val FASTEST_DP = 4200

        /** The window's height without its list, the list's most, and the least worth scrolling. */
        private const val PANEL_REST_DP = 314
        private const val PANEL_LIST_DP = 208
        private const val PANEL_LIST_MIN_DP = 72

        /** The smallest it can be dragged to with every button still on it. */
        private const val PANEL_LEAST_W_DP = 260
        private const val PANEL_LEAST_H_DP = 340

        /** High enough that the field stays clear of any keyboard. */
        private const val TYPING_Y_DP = 96

        private const val DRAIN_MS = 220L
        private const val FADE_MS = 200L
        private const val NOTICE_MS = 9_000L

        fun canDrawOverlays(context: Context): Boolean =
            Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(context)

        /**
         * True when the user turned the bubble on themselves rather than a download raising it.
         *
         * The distinction is the whole difference between an indicator and a tool: an indicator
         * may disappear when there is nothing to indicate, a tool may not.
         */
        var summoned by mutableStateOf(false)
            private set

        /** Starts the bubble if it is allowed to exist. Silently does nothing if it is not. */
        fun start(context: Context, summoned: Boolean = false) {
            if (!canDrawOverlays(context)) {
                TrawlLog.i("Bubble: not started, no overlay permission")
                return
            }
            // Sticky: a bubble raised by a download and then kept open by the user stays a
            // tool. It is only cleared by an explicit stop.
            if (summoned) Companion.summoned = true
            val intent = Intent(context, BubbleService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            summoned = false
            context.stopService(Intent(context, BubbleService::class.java))
        }
    }
}
