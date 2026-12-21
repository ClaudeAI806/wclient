package com.retrivedmods.wclient.overlay.gui.classic

import android.os.Build
import android.view.WindowManager
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.retrivedmods.wclient.game.Module
import com.retrivedmods.wclient.game.ModuleCategory
import com.retrivedmods.wclient.game.ModuleDetailPane
import com.retrivedmods.wclient.game.ModuleListPane
import com.retrivedmods.wclient.overlay.OverlayManager
import com.retrivedmods.wclient.overlay.OverlayWindow
import com.retrivedmods.wclient.ui.theme.GuiPalette

/**
 * Three-pane ClickGUI:
 *   [ category rail ] | [ module list ] | [ module settings ]
 */
class OverlayClickGUI : OverlayWindow() {

    private val _layoutParams by lazy {
        super.layoutParams.apply {
            layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            windowAnimations = android.R.style.Animation_Dialog
            width = WindowManager.LayoutParams.MATCH_PARENT
            height = WindowManager.LayoutParams.MATCH_PARENT
        }
    }

    override val layoutParams: WindowManager.LayoutParams
        get() = _layoutParams

    private var selectedCategory by mutableStateOf(ModuleCategory.Combat)
    private var selectedModule by mutableStateOf<Module?>(null)

    @Composable
    override fun Content() {
        val snackbarHostState = remember { SnackbarHostState() }
        val noRipple = remember { MutableInteractionSource() }

        // Transparent scrim: tap outside the card to close.
        Box(
            Modifier
                .fillMaxSize()
                .clickable(indication = null, interactionSource = noRipple) {
                    OverlayManager.dismissOverlayWindow(this@OverlayClickGUI)
                },
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(0.8f)
                    .fillMaxHeight(0.9f)
                    .clip(RoundedCornerShape(28.dp))
                    .background(GuiPalette.Surface)
                    .clickable(indication = null, interactionSource = remember { MutableInteractionSource() }) {}
            ) {
                Row(Modifier.fillMaxSize()) {
                    CategoryRail()

                    if (selectedCategory == ModuleCategory.Config) {
                        Box(
                            Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .padding(20.dp)
                        ) {
                            ConfigurationScreen(snackbarHostState = snackbarHostState)
                        }
                    } else {
                        ModuleListPane(
                            category = selectedCategory,
                            selected = selectedModule,
                            onSelect = { selectedModule = it },
                            modifier = Modifier
                                .weight(0.38f)
                                .fillMaxHeight()
                        )
                        Box(
                            Modifier
                                .width(1.dp)
                                .fillMaxHeight()
                                .background(GuiPalette.Divider)
                        )
                        ModuleDetailPane(
                            module = selectedModule,
                            modifier = Modifier
                                .weight(0.62f)
                                .fillMaxHeight()
                        )
                    }
                }

                SnackbarHost(
                    hostState = snackbarHostState,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(16.dp)
                )
            }
        }
    }

    @Composable
    private fun CategoryRail() {
        Column(
            modifier = Modifier
                .width(52.dp)
                .fillMaxHeight()
                .background(GuiPalette.Rail)
                .verticalScroll(rememberScrollState())
                .padding(vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            ModuleCategory.entries.forEach { category ->
                val isSelected = selectedCategory == category
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .size(width = 52.dp, height = 44.dp)
                        .clickable(indication = null, interactionSource = remember { MutableInteractionSource() }) {
                            if (selectedCategory != category) {
                                selectedCategory = category
                                selectedModule = null
                            }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        painter = painterResource(category.iconResId),
                        contentDescription = category.displayName,
                        tint = if (isSelected) GuiPalette.Primary else GuiPalette.RailIcon,
                        modifier = Modifier.size(24.dp)
                    )
                }
            }
        }
    }
}
