package com.retrivedmods.wclient.overlay.gui.classic

import android.os.Build
import android.view.WindowManager
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.retrivedmods.wclient.BuildConfig
import com.retrivedmods.wclient.game.Module
import com.retrivedmods.wclient.game.ModuleCategory
import com.retrivedmods.wclient.game.ModuleManager
import com.retrivedmods.wclient.overlay.OverlayManager
import com.retrivedmods.wclient.overlay.OverlayWindow

/**
 * ClickGUI v3 (landscape-first, two panes):
 *  - left   : category list
 *  - top    : All / On / Off tabs + search
 *  - middle : module checkboxes (tap name = show settings, tap box = toggle)
 *  - bottom : settings of the selected module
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

    private enum class StateFilter(val label: String) { ALL("All"), ON("On"), OFF("Off") }

    private var selectedCategory by mutableStateOf(ModuleCategory.Combat)
    private var selectedModuleName by mutableStateOf<String?>(null)
    private var filter by mutableStateOf(StateFilter.ALL)
    private var query by mutableStateOf("")

    @Composable
    override fun Content() {
        val snackbarHostState = remember { SnackbarHostState() }
        val panelShape = RoundedCornerShape(14.dp)
        val allModules = ModuleManager.modules.filter { !it.private }

        Box(
            Modifier
                .fillMaxSize()
                .background(Color(0x99000000))
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {
                    OverlayManager.dismissOverlayWindow(this@OverlayClickGUI)
                },
            contentAlignment = Alignment.Center
        ) {
            Column(
                Modifier
                    .fillMaxWidth(0.96f)
                    .fillMaxHeight(0.94f)
                    .clip(panelShape)
                    .background(GuiColors.Panel)
                    .border(1.5.dp, GuiColors.Accent, panelShape)
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}
            ) {
                // title strip
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val version = BuildConfig.VERSION_NAME.ifBlank { "dev" }
                    Text(
                        "WClient v$version  |  ${allModules.size} Modules  |  ${allModules.count { it.isEnabled }} Enabled",
                        color = Color.White,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        "✕",
                        color = GuiColors.TextDim,
                        fontSize = 14.sp,
                        modifier = Modifier
                            .clickable { OverlayManager.dismissOverlayWindow(this@OverlayClickGUI) }
                            .padding(horizontal = 6.dp)
                    )
                }
                Box(Modifier.fillMaxWidth().padding(top = 0.dp).background(GuiColors.Accent).padding(top = 1.dp))

                Row(Modifier.fillMaxSize()) {
                    // sidebar
                    Column(
                        Modifier
                            .width(104.dp)
                            .fillMaxHeight()
                            .verticalScroll(rememberScrollState())
                            .padding(8.dp)
                    ) {
                        ModuleCategory.entries.forEach { category ->
                            SidebarItem(category.displayName, query.isBlank() && selectedCategory == category) {
                                query = ""
                                selectedCategory = category
                                selectedModuleName = null
                            }
                        }
                    }
                    Box(Modifier.width(1.dp).fillMaxHeight().background(GuiColors.Accent))

                    // content
                    Box(Modifier.weight(1f).fillMaxHeight()) {
                        if (query.isBlank() && selectedCategory == ModuleCategory.Config) {
                            ConfigurationScreen(snackbarHostState = snackbarHostState)
                        } else {
                            ModulePane(allModules)
                        }
                        SnackbarHost(
                            hostState = snackbarHostState,
                            modifier = Modifier.align(Alignment.BottomCenter).padding(8.dp)
                        )
                    }
                }
            }
        }
    }

    @Composable
    private fun ModulePane(allModules: List<Module>) {
        val q = query.trim().lowercase().replace('_', ' ')
        val visible = allModules
            .filter { if (q.isNotEmpty()) true else it.category == selectedCategory }
            .filter { q.isEmpty() || it.name.lowercase().replace('_', ' ').contains(q) }
            .filter {
                when (filter) {
                    StateFilter.ALL -> true
                    StateFilter.ON -> it.isEnabled
                    StateFilter.OFF -> !it.isEnabled
                }
            }
        val selected = visible.firstOrNull { it.name == selectedModuleName } ?: visible.firstOrNull()

        Column(Modifier.fillMaxSize().padding(8.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                StateFilter.entries.forEach { f ->
                    TabPill(f.label, filter == f) { filter = f }
                    Spacer(Modifier.width(6.dp))
                }
                Spacer(Modifier.weight(1f))
                SearchField(query, { query = it }, Modifier.width(150.dp))
            }

            Box(Modifier.weight(0.42f).fillMaxWidth().padding(top = 6.dp)) {
                ModuleGrid(visible, selected) { selectedModuleName = it.name }
            }

            Box(Modifier.fillMaxWidth().padding(vertical = 2.dp).background(GuiColors.Accent).padding(top = 1.dp))

            Box(Modifier.weight(0.58f).fillMaxWidth()) {
                SettingsPane(selected)
            }
        }
    }
}
