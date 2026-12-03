package com.retrivedmods.wclient.overlay.gui.classic

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.retrivedmods.wclient.game.BoolValue
import com.retrivedmods.wclient.game.EnumValue
import com.retrivedmods.wclient.game.FloatValue
import com.retrivedmods.wclient.game.IntValue
import com.retrivedmods.wclient.game.ListValue
import com.retrivedmods.wclient.game.Module
import com.retrivedmods.wclient.game.StringValue
import com.retrivedmods.wclient.game.Value
import com.retrivedmods.wclient.util.translatedSelf
import kotlin.math.roundToInt

internal object GuiColors {
    val Panel = Color(0xF2080810)
    val Card = Color(0xFF15151F)
    val Accent = Color(0xFFA855F7)
    val AccentDim = Color(0x55A855F7)
    val Text = Color(0xFFF1F1F5)
    val TextDim = Color(0xFF9A9AAE)
    val Track = Color(0xFF2B2B38)
}

internal fun prettyName(raw: String): String =
    raw.replace('_', ' ').lowercase().replaceFirstChar { it.uppercase() }

/** Rounded square checkbox with an accent outline (like the reference menu). */
@Composable
internal fun WCheckBox(checked: Boolean, onChange: (Boolean) -> Unit) {
    val shape = RoundedCornerShape(6.dp)
    Box(
        Modifier
            .size(22.dp)
            .clip(shape)
            .border(2.dp, GuiColors.Accent, shape)
            .background(if (checked) GuiColors.AccentDim else Color.Transparent)
            .clickable { onChange(!checked) },
        contentAlignment = Alignment.Center
    ) {
        if (checked) {
            Text("✓", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
internal fun SidebarItem(label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(if (selected) GuiColors.Accent else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp)
    ) {
        Text(
            label,
            color = if (selected) Color.White else GuiColors.Text,
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
        )
    }
}

@Composable
internal fun TabPill(label: String, selected: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(50)
    Box(
        Modifier
            .clip(shape)
            .border(1.5.dp, GuiColors.Accent, shape)
            .background(if (selected) GuiColors.Accent else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 4.dp)
    ) {
        Text(
            label,
            color = if (selected) Color.White else GuiColors.Text,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold
        )
    }
}

@Composable
internal fun SearchField(query: String, onChange: (String) -> Unit, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(50)
    BasicTextField(
        value = query,
        onValueChange = onChange,
        singleLine = true,
        textStyle = TextStyle(color = GuiColors.Text, fontSize = 12.sp),
        cursorBrush = SolidColor(GuiColors.Accent),
        modifier = modifier
            .height(30.dp)
            .clip(shape)
            .border(1.5.dp, GuiColors.Accent, shape)
            .background(GuiColors.Card),
        decorationBox = { inner ->
            Box(Modifier.padding(horizontal = 12.dp), contentAlignment = Alignment.CenterStart) {
                if (query.isEmpty()) {
                    Text("Search…", color = GuiColors.TextDim, fontSize = 12.sp)
                }
                inner()
            }
        }
    )
}

/** Grid of modules: checkbox toggles the module, tapping the name selects it for the settings pane. */
@Composable
internal fun ModuleGrid(modules: List<Module>, selected: Module?, onSelect: (Module) -> Unit) {
    if (modules.isEmpty()) {
        Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
            Text("No modules found", color = GuiColors.TextDim, fontSize = 12.sp)
        }
        return
    }
    LazyVerticalGrid(
        columns = GridCells.Adaptive(150.dp),
        contentPadding = PaddingValues(4.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        items(modules, key = { it.name }) { module ->
            val isSelected = module == selected
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(if (isSelected) GuiColors.Card else Color.Transparent)
                    .clickable { onSelect(module) }
                    .padding(horizontal = 6.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                WCheckBox(module.isEnabled) { module.isEnabled = it }
                Spacer(Modifier.width(10.dp))
                Text(
                    module.name.translatedSelf,
                    color = if (isSelected) GuiColors.Accent else GuiColors.Text,
                    fontSize = 12.sp,
                    fontWeight = if (module.isEnabled) FontWeight.Bold else FontWeight.Medium,
                    maxLines = 1
                )
            }
        }
    }
}

/** Settings of the selected module: dropdowns first, then sliders/text, then checkboxes (3 per row). */
@Composable
internal fun SettingsPane(module: Module?) {
    Column(
        Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (module == null) {
            Text("Select a module", color = GuiColors.TextDim, fontSize = 12.sp)
            return@Column
        }

        Text(
            "${module.name.translatedSelf} Settings",
            color = GuiColors.Text,
            fontSize = 13.sp,
            fontWeight = FontWeight.Bold
        )

        if (module.values.isEmpty()) {
            Text("This module has no settings.", color = GuiColors.TextDim, fontSize = 11.sp)
            return@Column
        }

        module.values.filter { it is EnumValue<*> || it is ListValue }.forEach { ChoiceSetting(it) }
        module.values.filter { it is FloatValue || it is IntValue }.forEach { SliderSetting(it) }
        module.values.filterIsInstance<StringValue>().forEach { TextSetting(it) }

        module.values.filterIsInstance<BoolValue>().chunked(3).forEach { rowItems ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                rowItems.forEach { bool ->
                    Row(
                        Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        WCheckBox(bool.value) { bool.value = it }
                        Spacer(Modifier.width(8.dp))
                        Text(bool.name.translatedSelf, color = GuiColors.Text, fontSize = 11.sp)
                    }
                }
                repeat(3 - rowItems.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun ChoiceSetting(value: Value<*>) {
    when (value) {
        is EnumValue<*> -> EnumSetting(value)
        is ListValue -> ChoiceRow(
            name = value.name,
            options = value.listItems.map { it.name },
            current = value.value.name
        ) { picked -> value.listItems.find { it.name == picked }?.let { value.value = it } }
        else -> Unit
    }
}

@Composable
private fun <T : Enum<T>> EnumSetting(value: EnumValue<T>) {
    val options = value.enumClass.enumConstants?.toList().orEmpty()
    ChoiceRow(
        name = value.name,
        options = options.map { it.name },
        current = value.value.name
    ) { picked -> options.find { it.name == picked }?.let { value.value = it } }
}

@Composable
private fun ChoiceRow(name: String, options: List<String>, current: String, pick: (String) -> Unit) {
    var open by remember(name) { mutableStateOf(false) }
    val shape = RoundedCornerShape(8.dp)

    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .clip(shape)
                    .border(1.5.dp, GuiColors.Accent, shape)
                    .clickable { open = !open }
                    .padding(horizontal = 10.dp, vertical = 5.dp)
            ) {
                Text(
                    prettyName(current) + "  ▾",
                    color = GuiColors.Text,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
            Spacer(Modifier.width(10.dp))
            Text(name.translatedSelf, color = GuiColors.Text, fontSize = 12.sp)
        }
        if (open) {
            Row(
                Modifier
                    .padding(top = 6.dp)
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                options.forEach { option ->
                    TabPill(prettyName(option), option == current) {
                        pick(option)
                        open = false
                    }
                }
            }
        }
    }
}

@Composable
private fun SliderSetting(value: Value<*>) {
    val label: String
    val current: Float
    val range: ClosedFloatingPointRange<Float>
    val onChange: (Float) -> Unit

    when (value) {
        is FloatValue -> {
            label = String.format("%.2f", value.value)
            current = value.value
            range = value.range
            onChange = { value.value = (it * 100f).roundToInt() / 100f }
        }
        is IntValue -> {
            label = value.value.toString()
            current = value.value.toFloat()
            range = value.range.first.toFloat()..value.range.last.toFloat()
            onChange = { value.value = it.roundToInt() }
        }
        else -> return
    }

    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth()) {
            Text(value.name.translatedSelf, color = GuiColors.Text, fontSize = 11.sp, modifier = Modifier.weight(1f))
            Text(label, color = GuiColors.Accent, fontSize = 11.sp, fontWeight = FontWeight.Bold)
        }
        Slider(
            value = current.coerceIn(range.start, range.endInclusive),
            onValueChange = onChange,
            valueRange = range,
            colors = SliderDefaults.colors(
                thumbColor = Color.White,
                activeTrackColor = GuiColors.Accent,
                inactiveTrackColor = GuiColors.Track
            ),
            modifier = Modifier.height(26.dp)
        )
    }
}

@Composable
private fun TextSetting(value: StringValue) {
    val shape = RoundedCornerShape(8.dp)
    Column(Modifier.fillMaxWidth()) {
        Text(value.name.translatedSelf, color = GuiColors.Text, fontSize = 11.sp)
        BasicTextField(
            value = value.value,
            onValueChange = { value.value = it },
            singleLine = true,
            textStyle = TextStyle(color = GuiColors.Text, fontSize = 12.sp),
            cursorBrush = SolidColor(GuiColors.Accent),
            modifier = Modifier
                .padding(top = 4.dp)
                .fillMaxWidth()
                .clip(shape)
                .border(1.5.dp, GuiColors.Accent, shape)
                .background(GuiColors.Card)
                .padding(horizontal = 10.dp, vertical = 6.dp)
        )
    }
}
