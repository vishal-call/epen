package com.epen.tracker.overlay

import android.content.Context
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings
import android.util.Log
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import java.lang.ref.WeakReference
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.epen.tracker.data.db.CategoryEntity
import com.epen.tracker.pipeline.OverlayRequest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.NumberFormat
import java.util.Locale
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

object AccessibilityOverlayBridge {
    @Volatile
    private var serviceRef: WeakReference<Context>? = null

    fun register(serviceContext: Context) {
        serviceRef = WeakReference(serviceContext)
    }

    fun unregister(serviceContext: Context) {
        if (serviceRef?.get() === serviceContext) {
            serviceRef = null
        }
    }

    fun getServiceContext(): Context? = serviceRef?.get()
}

class OverlayController(private val context: Context) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val appWindowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private var currentView: View? = null
    private var currentWindowManager: WindowManager? = null
    private var currentParams: WindowManager.LayoutParams? = null
    private var currentLifecycleOwner: OverlayLifecycleOwner? = null
    private var autoDismissJob: Job? = null

    companion object {
        private const val AUTO_DISMISS_MS = 12_000L
    }

    fun dismiss() {
        mainHandler.post { dismissInternal() }
    }

    fun show(
        request: OverlayRequest,
        onSelectCategory: suspend (txId: Long, categoryId: String, normalizedKey: String?, displayPayee: String) -> Unit,
        onCreateCategoryAndTag: suspend (txId: Long, categoryName: String, normalizedKey: String?, displayPayee: String) -> Unit
    ) {
        // Always post a high-priority quick-tag heads-up notification so 1-tap tagging works even if
        // PhonePe / GPay / OEM Payment Protection hides floating overlay windows.
        QuickTagNotifier.showQuickTag(context, request)

        val accContext = AccessibilityOverlayBridge.getServiceContext()
        val canDrawAppOverlay = Settings.canDrawOverlays(context)
        if (accContext == null && !canDrawAppOverlay) {
            Log.w("EpenOverlay", "Overlay skipped: no accessibility or overlay permission; notification posted")
            return
        }

        mainHandler.post {
            runCatching {
                dismissInternal()

                val useAccessibilityOverlay = accContext != null
                val hostContext = accContext ?: context
                val targetWm = if (accContext != null) {
                    (accContext.getSystemService(Context.WINDOW_SERVICE) as? WindowManager) ?: appWindowManager
                } else {
                    appWindowManager
                }
                val windowType = if (useAccessibilityOverlay) {
                    WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
                } else {
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                }

                val lifecycleOwner = OverlayLifecycleOwner()
                lifecycleOwner.performRestore()
                lifecycleOwner.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
                lifecycleOwner.handleLifecycleEvent(Lifecycle.Event.ON_START)
                lifecycleOwner.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)

                val params = WindowManager.LayoutParams(
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    windowType,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                        WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                        WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH or
                        WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                    PixelFormat.TRANSLUCENT
                ).apply {
                    gravity = Gravity.BOTTOM or Gravity.END
                }

                val composeView = ComposeView(hostContext).apply {
                    setViewTreeLifecycleOwner(lifecycleOwner)
                    setViewTreeSavedStateRegistryOwner(lifecycleOwner)
                    setContent {
                        SemicircleOverlayContent(
                            request = request,
                            onChipClick = { category ->
                                triggerHaptic()
                                scope.launch {
                                    onSelectCategory(
                                        request.transactionId,
                                        category.id,
                                        request.normalizedKey,
                                        request.displayPayee
                                    )
                                }
                                mainHandler.post { dismissInternal() }
                            },
                            onOpenNewCategory = {
                                autoDismissJob?.cancel()
                                expandOverlayForDialog()
                            },
                            onSaveNewCategory = { name ->
                                triggerHaptic()
                                scope.launch {
                                    onCreateCategoryAndTag(
                                        request.transactionId,
                                        name,
                                        request.normalizedKey,
                                        request.displayPayee
                                    )
                                }
                                mainHandler.post { dismissInternal() }
                            },
                            onDismiss = { dismissInternal() }
                        )
                    }
                }

                val hostContainer = object : FrameLayout(hostContext) {
                    override fun onTouchEvent(event: MotionEvent): Boolean {
                        if (event.action == MotionEvent.ACTION_OUTSIDE) {
                            dismissInternal()
                            return true
                        }
                        return super.onTouchEvent(event)
                    }

                    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
                        if (event.keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP) {
                            dismissInternal()
                            return true
                        }
                        return super.dispatchKeyEvent(event)
                    }
                }.apply {
                    setViewTreeLifecycleOwner(lifecycleOwner)
                    setViewTreeSavedStateRegistryOwner(lifecycleOwner)
                    addView(composeView)
                }

                val added = runCatching {
                    targetWm.addView(hostContainer, params)
                    currentWindowManager = targetWm
                }.recoverCatching { accErr ->
                    if (useAccessibilityOverlay && canDrawAppOverlay) {
                        Log.w("EpenOverlay", "Accessibility overlay failed, falling back to TYPE_APPLICATION_OVERLAY", accErr)
                        params.type = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                        appWindowManager.addView(hostContainer, params)
                        currentWindowManager = appWindowManager
                    } else {
                        throw accErr
                    }
                }

                if (added.isFailure) {
                    throw added.exceptionOrNull()!!
                }

                currentView = hostContainer
                currentParams = params
                currentLifecycleOwner = lifecycleOwner

                autoDismissJob = CoroutineScope(Dispatchers.Main).launch {
                    delay(AUTO_DISMISS_MS)
                    dismissInternal()
                }
            }.onFailure { err ->
                Log.e("EpenOverlay", "Failed to show overlay", err)
            }
        }
    }

    private fun expandOverlayForDialog() {
        val view = currentView ?: return
        val params = currentParams ?: return
        val wm = currentWindowManager ?: appWindowManager
        params.width = WindowManager.LayoutParams.MATCH_PARENT
        params.height = WindowManager.LayoutParams.MATCH_PARENT
        params.flags = WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
        runCatching { wm.updateViewLayout(view, params) }
    }

    private fun dismissInternal() {
        autoDismissJob?.cancel()
        autoDismissJob = null
        currentView?.let { view ->
            runCatching { (currentWindowManager ?: appWindowManager).removeView(view) }
        }
        currentLifecycleOwner?.apply {
            handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
            handleLifecycleEvent(Lifecycle.Event.ON_STOP)
            handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
        }
        currentView = null
        currentWindowManager = null
        currentParams = null
        currentLifecycleOwner = null
    }

    private fun triggerHaptic() {
        val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            (context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        } ?: return

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            vibrator.vibrate(VibrationEffect.createOneShot(25, VibrationEffect.DEFAULT_AMPLITUDE))
        } else {
            @Suppress("DEPRECATION")
            vibrator.vibrate(25)
        }
    }

    private class OverlayLifecycleOwner : LifecycleOwner, SavedStateRegistryOwner {
        private val lifecycleRegistry = LifecycleRegistry(this)
        private val savedStateController = SavedStateRegistryController.create(this)

        override val lifecycle: Lifecycle get() = lifecycleRegistry
        override val savedStateRegistry: SavedStateRegistry get() = savedStateController.savedStateRegistry

        fun performRestore() = savedStateController.performRestore(null)
        fun handleLifecycleEvent(event: Lifecycle.Event) = lifecycleRegistry.handleLifecycleEvent(event)
    }
}

@Composable
private fun SemicircleOverlayContent(
    request: OverlayRequest,
    onChipClick: (CategoryEntity) -> Unit,
    onOpenNewCategory: () -> Unit,
    onSaveNewCategory: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var secondsLeft by remember { mutableIntStateOf(12) }
    var showNewDialog by remember { mutableStateOf(false) }
    var newCategoryName by remember { mutableStateOf("") }
    val inrFormat = remember { NumberFormat.getCurrencyInstance(Locale("en", "IN")) }
    val formattedAmount = remember(request.signal.amountPaise) {
        inrFormat.format(request.signal.amountPaise / 100.0).replace(".00", "")
    }

    LaunchedEffect(request.transactionId, showNewDialog) {
        if (showNewDialog) return@LaunchedEffect
        for (s in 12 downTo 1) {
            secondsLeft = s
            delay(1000L)
        }
    }

    val shortLabels = remember {
        mapOf(
            "food" to "Food",
            "shopping" to "Shop",
            "groceries" to "Groc",
            "travel" to "Travel",
            "bills" to "Bills",
            "health" to "Health",
            "entertainment" to "Fun",
            "other" to "Other"
        )
    }

    if (showNewDialog) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onDismiss
                )
                .background(Color(0x88061433))
                .padding(24.dp),
            contentAlignment = Alignment.Center
        ) {
            Surface(
                    shape = RoundedCornerShape(22.dp),
                    color = Color(0xFF0F172A),
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.5.dp, Color(0xFF38BDF8), RoundedCornerShape(22.dp))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = {}
                        )
                ) {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text(
                            "New Category",
                            color = Color.White,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.Bold
                        )
                        OutlinedTextField(
                            value = newCategoryName,
                            onValueChange = { newCategoryName = it },
                            label = { Text("e.g. Subscriptions, Gym, Gifts") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = onDismiss,
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("Cancel", color = Color.White)
                            }
                            Button(
                                onClick = {
                                    if (newCategoryName.isNotBlank()) {
                                        onSaveNewCategory(newCategoryName.trim())
                                    }
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2563EB)),
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("Save & Tag", color = Color.White)
                            }
                        }
                    }
                }
        }
    } else {
        AnimatedVisibility(
            visible = true,
            enter = fadeIn() + slideInHorizontally(initialOffsetX = { it / 2 }),
            modifier = Modifier
                .navigationBarsPadding()
                .padding(bottom = 96.dp)
        ) {
                Box(
                    modifier = Modifier
                        .width(240.dp)
                        .height(300.dp)
                ) {
                    // Radial nodes along the semicircle arc
                    val anglesDeg = listOf(-72.0, -43.0, -14.0, 15.0, 44.0, 72.0)
                    val density = androidx.compose.ui.platform.LocalDensity.current
                    val radiusPx = with(density) { 148.dp.toPx() }
                    val cxPx = with(density) { 236.dp.toPx() }
                    val cyPx = with(density) { 150.dp.toPx() }
                    val nodeHalfPx = with(density) { 27.dp.toPx() }

                    request.rankedCategories.take(5).forEachIndexed { idx, cat ->
                        val rad = Math.toRadians(anglesDeg[idx])
                        val nx = (cxPx - radiusPx * cos(rad) - nodeHalfPx).roundToInt()
                        val ny = (cyPx + radiusPx * sin(rad) - nodeHalfPx).roundToInt()

                        Box(
                            modifier = Modifier
                                .offset { IntOffset(nx, ny) }
                                .size(54.dp)
                                .clip(CircleShape)
                                .background(Color(cat.colorHex))
                                .border(1.5.dp, Color.White.copy(alpha = 0.35f), CircleShape)
                                .clickable { onChipClick(cat) },
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = shortLabels[cat.id] ?: cat.name.take(6),
                                color = Color.White,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                textAlign = TextAlign.Center
                            )
                        }
                    }

                    // Bottom "+ New" node
                    val newRad = Math.toRadians(anglesDeg[5])
                    val newNx = (cxPx - radiusPx * cos(newRad) - nodeHalfPx).roundToInt()
                    val newNy = (cyPx + radiusPx * sin(newRad) - nodeHalfPx).roundToInt()
                    Box(
                        modifier = Modifier
                            .offset { IntOffset(newNx, newNy) }
                            .size(54.dp)
                            .clip(CircleShape)
                            .background(Color(0xFF0F3B82))
                            .border(1.5.dp, Color(0xFF38BDF8), CircleShape)
                            .clickable {
                                showNewDialog = true
                                onOpenNewCategory()
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "+ New",
                            color = Color.White,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }

                    // Right-edge Glassy Blue Semicircle Hub
                    Box(
                        modifier = Modifier
                            .align(Alignment.CenterEnd)
                            .width(108.dp)
                            .height(124.dp)
                            .clip(RoundedCornerShape(topStart = 62.dp, bottomStart = 62.dp))
                            .background(
                                Brush.linearGradient(
                                    listOf(Color(0xFF091533), Color(0xFF1D4ED8), Color(0xFF3B82F6))
                                )
                            )
                            .border(
                                1.5.dp,
                                Color(0xFF93C5FD),
                                RoundedCornerShape(topStart = 62.dp, bottomStart = 62.dp)
                            )
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = {}
                            )
                            .padding(start = 16.dp, end = 12.dp),
                        contentAlignment = Alignment.CenterEnd
                    ) {
                        Column(horizontalAlignment = Alignment.End) {
                            Text(
                                text = request.signal.sourceApp.uppercase(),
                                color = Color(0xFF93C5FD),
                                fontSize = 9.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1
                            )
                            Text(
                                text = formattedAmount,
                                color = Color.White,
                                fontSize = 18.sp,
                                fontWeight = FontWeight.ExtraBold
                            )
                            Text(
                                text = request.displayPayee,
                                color = Color.White.copy(alpha = 0.85f),
                                fontSize = 10.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Spacer(modifier = Modifier.height(3.dp))
                            Text(
                                text = "${secondsLeft}s",
                                color = Color(0xFF7DD3FC),
                                fontSize = 9.sp
                            )
                            Text(
                                text = "Later",
                                color = Color(0xFF93C5FD),
                                fontSize = 10.sp,
                                textDecoration = TextDecoration.Underline,
                                modifier = Modifier
                                    .clickable(onClick = onDismiss)
                                    .padding(top = 2.dp)
                            )
                        }
                    }
                }
            }
        }
}
