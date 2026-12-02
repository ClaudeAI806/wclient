package com.retrivedmods.wclient.overlay.gui.classic

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.view.WindowManager
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.retrivedmods.wclient.R
import com.retrivedmods.wclient.game.ModuleCategory
import com.retrivedmods.wclient.game.ModuleManager
import com.retrivedmods.wclient.overlay.OverlayManager
import com.retrivedmods.wclient.overlay.OverlayWindow

/**
 * ClickGUI v2: search bar + category pills on top, one scrolling list of module cards below.
 * Search looks through every category at once; with an empty search the selected pill is shown.
 */
class OverlayClickGUI : OverlayWindow() {

    private val _layoutParams by lazy {
        super.layoutParams.apply {
            flags = flags or WindowManager.LayoutParams.FLAG_DIM_BEHIND
            if (Build.VERSION.SDK_INT >= 31) blurBehindRadius = 20
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            dimAmount = 0.6f
            windowAnimations = android.R.style.Animation_Dialog
            width = WindowManager.LayoutParams.MATCH_PARENT
            height = WindowManager.LayoutParams.MATCH_PARENT
        }
    }

    override val layoutParams: WindowManager.LayoutParams
        get() = _layoutParams

    private var selectedCategory by mutableStateOf(ModuleCategory.Combat)
    private var query by mutableStateOf("")

    @Composable
    override fun Content() {
        val context = LocalContext.current
        val snackbarHostState = remember { SnackbarHostState() }
        val noRipple = remember { MutableInteractionSource() }

        Box(
            Modifier
                .fillMaxSize()
                .background(Color(0x99000000))
                .clickable(interactionSource = noRipple, indication = null) {
                    OverlayManager.dismissOverlayWindow(this)
                },
            contentAlignment = Alignment.Center
        ) {
            Box(
                Modifier
                    .fillMaxWidth(0.94f)
                    .fillMaxHeight(0.92f)
                    .clip(RoundedCornerShape(22.dp))
                    .background(GuiColors.Panel)
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}
            ) {
                Column(Modifier.fillMaxSize().padding(14.dp)) {
                    TopBar(
                        onDiscord = {
                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://discord.gg/N2Gejr8Fbp")))
                        },
                        onClose = { OverlayManager.dismissOverlayWindow(this@OverlayClickGUI) }
                    )
                    Box(Modifier.padding(top = 10.dp))
                    CategoryRow()
                    Box(Modifier.padding(top = 10.dp))
                    Box(Modifier.fillMaxSize()) {
                        Body(snackbarHostState)
                    }
                }
                SnackbarHost(
                    hostState = snackbarHostState,
                    modifier = Modifier.align(Alignment.BottomCenter).padding(16.dp)
                )
            }
        }
    }

    @Composable
    private fun TopBar(onDiscord: () -> Unit, onClose: () -> Unit) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                "WClient",
                color = GuiColors.Accent,
                fontSize = 18.sp,
                fontWeight = FontWeight.ExtraBold
            )
            Box(Modifier.padding(start = 12.dp).weight(1f)) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    singleLine = true,
                    placeholder = { Text("Search modules…", color = GuiColors.TextDim, fontSize = 12.sp) },
                    shape = RoundedCornerShape(50),
                    modifier = Modifier.fillMaxWidth(),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = GuiColors.Text,
                        unfocusedTextColor = GuiColors.Text,
                        focusedBorderColor = GuiColors.Accent,
                        unfocusedBorderColor = GuiColors.Border,
                        focusedContainerColor = GuiColors.Card,
                        unfocusedContainerColor = GuiColors.Card
                    )
                )
            }
            IconButton(onClick = onDiscord) {
                Icon(
                    painterResource(R.drawable.ic_discord),
                    contentDescription = "Discord",
                    tint = GuiColors.TextDim,
                    modifier = Modifier.size(20.dp)
                )
            }
            IconButton(onClick = onClose) {
                Icon(Icons.Rounded.Close, contentDescription = "Close", tint = GuiColors.TextDim)
            }
        }
    }

    @Composable
    private fun CategoryRow() {
        Row(
            Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            ModuleCategory.entries.forEach { category ->
                val count = if (category == ModuleCategory.Config) null else
                    ModuleManager.modules.count { !it.private && it.category == category }
                CategoryPill(
                    label = category.displayName,
                    selected = query.isBlank() && selectedCategory == category,
                    count = count
                ) {
                    query = ""
                    selectedCategory = category
                }
            }
        }
    }

    @Composable
    private fun Body(snackbarHostState: SnackbarHostState) {
        if (query.isNotBlank()) {
            val q = query.trim().lowercase()
            val results = ModuleManager.modules.filter {
                !it.private && it.name.lowercase().replace("_", " ").contains(q.replace("_", " "))
            }
            ModuleList(results)
            return
        }

        Crossfade(targetState = selectedCategory, animationSpec = tween(180), label = "gui_category") { category ->
            if (category == ModuleCategory.Config) {
                ConfigurationScreen(snackbarHostState = snackbarHostState)
            } else {
                ModuleList(ModuleManager.modules.filter { !it.private && it.category == category })
            }
        }
    }
}
