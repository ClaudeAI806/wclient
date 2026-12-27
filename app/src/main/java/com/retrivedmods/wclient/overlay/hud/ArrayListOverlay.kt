package com.retrivedmods.wclient.overlay.hud

import android.view.Gravity
import android.view.WindowManager
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.retrivedmods.wclient.game.ModuleManager
import com.retrivedmods.wclient.overlay.OverlayManager
import com.retrivedmods.wclient.overlay.OverlayWindow

/**
 * Clean, low-battery ProtoHax-style ArrayList overlay.
 */
class ArrayListOverlay : OverlayWindow() {

    private val _layoutParams by lazy {
        super.layoutParams.apply {
            flags = flags or
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
            width = WindowManager.LayoutParams.WRAP_CONTENT
            height = WindowManager.LayoutParams.WRAP_CONTENT
            gravity = Gravity.TOP or Gravity.END
            x = offsetX
            y = offsetY
        }
    }

    override val layoutParams: WindowManager.LayoutParams
        get() = _layoutParams

    companion object {
        private val instance by lazy { ArrayListOverlay() }
        private var visible by mutableStateOf(false)
        private var sortByLength by mutableStateOf(true)
        private var themeName by mutableStateOf("OLIVE")
        private var showSideBar by mutableStateOf(true)
        private var showBg by mutableStateOf(true)
        private var overlayScale by mutableStateOf(1.0f)
        private var offsetX = 10
        private var offsetY = 14

        fun updateConfig(
            sortLength: Boolean,
            theme: String,
            bar: Boolean,
            bg: Boolean,
            hudScale: Float,
            x: Int,
            y: Int
        ) {
            sortByLength = sortLength
            themeName = theme
            showSideBar = bar
            showBg = bg
            overlayScale = hudScale.coerceIn(0.7f, 1.5f)
            offsetX = x
            offsetY = y
            instance._layoutParams.x = x
            instance._layoutParams.y = y
        }

        fun showOverlay() {
            if (!visible) {
                visible = true
                try {
                    OverlayManager.showOverlayWindow(instance)
                } catch (_: Exception) {
                }
            }
        }

        fun dismissOverlay() {
            if (!visible) return
            visible = false
            try {
                OverlayManager.dismissOverlayWindow(instance)
            } catch (_: Exception) {
            }
        }
    }

    @Composable
    override fun Content() {
        if (!visible) return

        val accent = when (themeName) {
            "CYAN" -> Color(0xFF38BDF8)
            "WHITE" -> Color(0xFFF8FAFC)
            "PURPLE" -> Color(0xFFC084FC)
            else -> Color(0xFFA9CF6B) // ProtoHax Olive
        }

        val activeModules = ModuleManager.modules
            .filter { it.isEnabled && it.name != "arraylist" }
            .let { list ->
                if (sortByLength) list.sortedByDescending { it.name.length }
                else list.sortedBy { it.name.lowercase() }
            }

        Column(
            modifier = Modifier
                .scale(overlayScale)
                .padding(top = 6.dp, end = 6.dp),
            horizontalAlignment = Alignment.End,
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            activeModules.forEach { mod ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .background(if (showBg) Color(0x9911160E) else Color.Transparent)
                ) {
                    Text(
                        text = mod.name,
                        color = accent,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                    )
                    if (showSideBar) {
                        Box(
                            modifier = Modifier
                                .width(2.5.dp)
                                .height(18.dp)
                                .background(accent)
                        )
                    }
                }
            }
        }
    }
}
