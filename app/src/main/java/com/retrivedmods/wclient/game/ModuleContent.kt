package com.retrivedmods.wclient.game

import androidx.compose.animation.Crossfade
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.ElevatedFilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.retrivedmods.wclient.R
import com.retrivedmods.wclient.overlay.OverlayManager
import com.retrivedmods.wclient.ui.theme.GuiPalette
import com.retrivedmods.wclient.util.translatedSelf
import kotlin.math.roundToInt

private val moduleCache = HashMap<ModuleCategory, List<Module>>()

private fun fetchCachedModules(category: ModuleCategory): List<Module> =
    moduleCache.getOrPut(category) {
        ModuleManager.modules.filter { !it.private && it.category === category }
    }

/* ------------------------------------------------------------------ */
/*  Middle pane: list of modules (dot + name)                          */
/* ------------------------------------------------------------------ */

/**
 * Tap = open the module in the detail pane.
 * Long-press = quickly toggle the module on/off.
 * The dot is filled with the accent colour while the module is enabled.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ModuleListPane(
    category: ModuleCategory,
    selected: Module?,
    onSelect: (Module) -> Unit,
    modifier: Modifier = Modifier
) {
    val modules = remember(category) { fetchCachedModules(category) }

    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        items(modules, key = { it.name }) { module ->
            val isSelected = module === selected
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(if (isSelected) GuiPalette.SelectedRow else Color.Transparent)
                    .combinedClickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = { onSelect(module) },
                        onLongClick = { module.isEnabled = !module.isEnabled }
                    )
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    Modifier
                        .size(8.dp)
                        .background(
                            if (module.isEnabled) GuiPalette.Primary else GuiPalette.Dot,
                            CircleShape
                        )
                )
                Spacer(Modifier.width(14.dp))
                Text(
                    text = module.name.translatedSelf,
                    color = if (isSelected) GuiPalette.Primary else GuiPalette.Text,
                    fontSize = 16.sp,
                    fontWeight = if (isSelected) FontWeight.Medium else FontWeight.Normal,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

/* ------------------------------------------------------------------ */
/*  Right pane: module settings or empty state                         */
/* ------------------------------------------------------------------ */

@Composable
fun ModuleDetailPane(module: Module?, modifier: Modifier = Modifier) {
    Crossfade(targetState = module, modifier = modifier, label = "moduleDetail") { m ->
        if (m == null) EmptyDetail() else ModuleDetail(m)
    }
}

@Composable
private fun EmptyDetail() {
    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(
            imageVector = Icons.Outlined.Explore,
            contentDescription = null,
            tint = GuiPalette.EmptyIcon,
            modifier = Modifier.size(52.dp)
        )
        Spacer(Modifier.height(12.dp))
        Text("Select a module", color = GuiPalette.TextMuted, fontSize = 16.sp)
    }
}

@Composable
private fun ModuleDetail(module: Module) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    module.name.translatedSelf,
                    color = GuiPalette.TextStrong,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Switch(
                    checked = module.isEnabled,
                    onCheckedChange = { module.isEnabled = it },
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = GuiPalette.OnPrimary,
                        checkedTrackColor = GuiPalette.Primary,
                        checkedBorderColor = Color.Transparent,
                        uncheckedThumbColor = GuiPalette.TextMuted,
                        uncheckedTrackColor = GuiPalette.Surface,
                        uncheckedBorderColor = GuiPalette.TextMuted
                    )
                )
            }
        }
        items(module.values) { value ->
            when (value) {
                is BoolValue -> BoolValueContent(value)
                is FloatValue -> FloatValueContent(value)
                is IntValue -> IntValueContent(value)
                is ListValue -> ChoiceValueContent(value)
                is EnumValue<*> -> EnumValueContent(value)
                is StringValue -> StringValueContent(value)
            }
        }
        item { ShortcutContent(module) }
    }
}

/* ------------------------------------------------------------------ */
/*  Value editors                                                      */
/* ------------------------------------------------------------------ */

@Composable
private fun chipColors() = FilterChipDefaults.filterChipColors(
    containerColor = GuiPalette.SelectedRow,
    selectedContainerColor = GuiPalette.Primary,
    labelColor = GuiPalette.Text,
    selectedLabelColor = GuiPalette.OnPrimary
)

@Composable
private fun sliderColors() = SliderDefaults.colors(
    thumbColor = GuiPalette.Primary,
    activeTrackColor = GuiPalette.Primary,
    activeTickColor = GuiPalette.Primary,
    inactiveTrackColor = GuiPalette.Track,
    inactiveTickColor = GuiPalette.Track
)

@Composable
private fun checkboxColors() = CheckboxDefaults.colors(
    checkedColor = GuiPalette.Primary,
    uncheckedColor = GuiPalette.TextMuted,
    checkmarkColor = GuiPalette.OnPrimary
)

@Composable
private fun ChoiceValueContent(value: ListValue) {
    Column(Modifier.padding(bottom = 8.dp)) {
        Text(
            value.name.translatedSelf,
            fontSize = 14.sp,
            color = GuiPalette.TextMuted,
            modifier = Modifier.padding(bottom = 8.dp)
        )
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            value.listItems.forEach { item ->
                ElevatedFilterChip(
                    selected = value.value == item,
                    onClick = { if (value.value != item) value.value = item },
                    label = { Text(item.name.translatedSelf) },
                    modifier = Modifier.height(32.dp),
                    colors = chipColors()
                )
                Spacer(Modifier.width(8.dp))
            }
        }
    }
}

@Composable
private fun <T : Enum<T>> EnumValueContent(value: EnumValue<T>) {
    Column(Modifier.padding(bottom = 8.dp)) {
        Text(
            value.name.translatedSelf,
            fontSize = 14.sp,
            color = GuiPalette.TextMuted,
            modifier = Modifier.padding(bottom = 8.dp)
        )
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            value.enumClass.enumConstants?.forEach { option ->
                ElevatedFilterChip(
                    selected = value.value == option,
                    onClick = { if (value.value != option) value.value = option },
                    label = { Text(option.name.translatedSelf) },
                    modifier = Modifier.height(32.dp),
                    colors = chipColors()
                )
                Spacer(Modifier.width(8.dp))
            }
        }
    }
}

@Composable
private fun FloatValueContent(value: FloatValue) {
    Column(Modifier.padding(bottom = 4.dp)) {
        Row {
            Text(value.name.translatedSelf, fontSize = 14.sp, color = GuiPalette.TextMuted)
            Spacer(Modifier.weight(1f))
            Text(String.format("%.2f", value.value), fontSize = 14.sp, color = GuiPalette.Primary)
        }
        Slider(
            value = value.value,
            onValueChange = {
                val rounded = ((it * 100.0).roundToInt() / 100.0).toFloat()
                if (value.value != rounded) value.value = rounded
            },
            valueRange = value.range,
            colors = sliderColors()
        )
    }
}

@Composable
private fun IntValueContent(value: IntValue) {
    Column(Modifier.padding(bottom = 4.dp)) {
        Row {
            Text(value.name.translatedSelf, fontSize = 14.sp, color = GuiPalette.TextMuted)
            Spacer(Modifier.weight(1f))
            Text(value.value.toString(), fontSize = 14.sp, color = GuiPalette.Primary)
        }
        Slider(
            value = value.value.toFloat(),
            onValueChange = {
                val next = it.roundToInt()
                if (value.value != next) value.value = next
            },
            valueRange = value.range.first.toFloat()..value.range.last.toFloat(),
            colors = sliderColors()
        )
    }
}

@Composable
private fun BoolValueContent(value: BoolValue) {
    Row(
        Modifier
            .fillMaxWidth()
            .toggleable(
                value = value.value,
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) { value.value = it },
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(value.name.translatedSelf, fontSize = 15.sp, color = GuiPalette.Text)
        Spacer(Modifier.weight(1f))
        Checkbox(checked = value.value, onCheckedChange = null, colors = checkboxColors())
    }
}

@Composable
private fun ShortcutContent(module: Module) {
    Row(
        Modifier
            .fillMaxWidth()
            .toggleable(
                value = module.isShortcutDisplayed,
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) {
                module.isShortcutDisplayed = it
                if (it) OverlayManager.showOverlayWindow(module.overlayShortcutButton)
                else OverlayManager.dismissOverlayWindow(module.overlayShortcutButton)
            },
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(stringResource(R.string.shortcut), fontSize = 15.sp, color = GuiPalette.Text)
        Spacer(Modifier.weight(1f))
        Checkbox(
            checked = module.isShortcutDisplayed,
            onCheckedChange = null,
            colors = checkboxColors()
        )
    }
}

@Composable
private fun StringValueContent(value: StringValue) {
    Column(Modifier.padding(bottom = 8.dp)) {
        Text(
            value.name.translatedSelf,
            fontSize = 14.sp,
            color = GuiPalette.TextMuted,
            modifier = Modifier.padding(bottom = 8.dp)
        )
        OutlinedTextField(
            value = value.value,
            onValueChange = { value.value = it },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = GuiPalette.Primary,
                unfocusedBorderColor = GuiPalette.Outline,
                focusedTextColor = GuiPalette.TextStrong,
                unfocusedTextColor = GuiPalette.TextStrong,
                cursorColor = GuiPalette.Primary,
                errorBorderColor = GuiPalette.Error
            ),
            shape = RoundedCornerShape(12.dp)
        )
    }
}
