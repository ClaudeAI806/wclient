package com.retrivedmods.wclient.overlay.gui.classic

import android.os.Build
import android.view.WindowManager
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.retrivedmods.wclient.BuildConfig
import com.retrivedmods.wclient.game.ModuleCategory
import com.retrivedmods.wclient.game.ModuleManager
import com.retrivedmods.wclient.overlay.OverlayManager
import com.retrivedmods.wclient.overlay.OverlayWindow
import com.retrivedmods.wclient.util.DebugLog
import kotlin.math.max

/**
 * ClickGUI v4, PC-client style: one draggable window per category. Tap a module to toggle it,
 * use "+" for its settings (tap a setting to change it, tap a mode to cycle through its options).
 */
class OverlayClickGUI : OverlayWindow() {

    private val _layoutParams by lazy {
        super.layoutParams.apply {
            flags = flags or WindowManager.LayoutParams.FLAG_DIM_BEHIND
            if (Build.VERSION.SDK_INT >= 31) blurBehindRadius = 20
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            dimAmount = 0.5f
            windowAnimations = android.R.style.Animation_Dialog
            width = WindowManager.LayoutParams.MATCH_PARENT
            height = WindowManager.LayoutParams.MATCH_PARENT
        }
    }

    override val layoutParams: WindowManager.LayoutParams
        get() = _layoutParams

    private var showConfig by mutableStateOf(false)

    @Composable
    override fun Content() {
        val context = LocalContext.current
        val density = LocalDensity.current
        val snackbarHostState = remember { SnackbarHostState() }
        var logOn by remember { mutableStateOf(DebugLog.isEnabled(context)) }

        val modules = ModuleManager.modules.filter { !it.private }
        val categories = ModuleCategory.entries.filter { it != ModuleCategory.Config }

        BoxWithConstraints(
            Modifier
                .fillMaxSize()
                .background(Color(0x99000000))
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {
                    OverlayManager.dismissOverlayWindow(this@OverlayClickGUI)
                }
        ) {
            val panelWidth = 150.dp
            val gap = 10.dp
            val columns = max(1, ((maxWidth - 16.dp) / (panelWidth + gap)).toInt())
            val bodyMax = maxHeight - 100.dp

            categories.forEachIndexed { index, category ->
                val column = index % columns
                val row = index / columns
                val startX = with(density) { (8.dp + (panelWidth + gap) * column).roundToPx() }
                val startY = with(density) { (48.dp + 28.dp * row).roundToPx() }
                CategoryPanel(
                    title = category.displayName,
                    modules = modules.filter { it.category == category },
                    startOffset = IntOffset(startX, startY),
                    width = panelWidth,
                    maxBodyHeight = bodyMax
                )
            }

            // top bar
            Row(
                Modifier
                    .align(Alignment.TopStart)
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                val version = BuildConfig.VERSION_NAME.ifBlank { "dev" }
                Text(
                    "WClient v$version  |  ${modules.count { it.isEnabled }}/${modules.size}",
                    color = GuiColors.Accent,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.ExtraBold,
                    modifier = Modifier.weight(1f)
                )
                HeaderButton("Config", showConfig) { showConfig = !showConfig }
                HeaderButton(if (logOn) "Log: ON" else "Log: OFF", logOn) {
                    logOn = !logOn
                    DebugLog.setEnabled(context, logOn)
                }
                HeaderButton("✕") { OverlayManager.dismissOverlayWindow(this@OverlayClickGUI) }
            }

            if (showConfig) {
                Box(
                    Modifier
                        .align(Alignment.Center)
                        .fillMaxWidth(0.8f)
                        .fillMaxHeight(0.8f)
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color(0xF20C0C14))
                        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}
                ) {
                    ConfigurationScreen(snackbarHostState = snackbarHostState)
                    SnackbarHost(
                        hostState = snackbarHostState,
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(8.dp)
                    )
                }
            }
        }
    }
}
