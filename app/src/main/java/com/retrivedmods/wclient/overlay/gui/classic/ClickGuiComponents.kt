package com.retrivedmods.wclient.overlay.gui.classic

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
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
    val Panel = Color(0xF2101014)
    val Card = Color(0xFF181820)
    val CardOn = Color(0xFF1F1B2E)
    val Accent = Color(0xFF8B5CF6)
    val AccentAlt = Color(0xFF22D3EE)
    val Text = Color(0xFFF1F1F5)
    val TextDim = Color(0xFF9A9AAE)
    val Track = Color(0xFF2B2B38)
    val Border = Color(0xFF2A2A3A)
}

@Composable
internal fun ModuleList(modules: List<Module>) {
    if (modules.isEmpty()) {
        Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
            Text("No modules found", color = GuiColors.TextDim, fontSize = 13.sp)
        }
        return
    }
    LazyColumn(
        verticalArrangement = Arrangement.spacedBy(8.dp),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 12.dp)
    ) {
        items(modules, key = { it.name }) { ModuleCard(it) }
    }
}

@Composable
private fun ModuleCard(module: Module) {
    val on = module.isEnabled
    val bg by animateColorAsState(if (on) GuiColors.CardOn else GuiColors.Card, tween(200), label = "bg")
    val arrow by animateFloatAsState(if (module.isExpanded) 90f else 0f, tween(200), label = "arrow")
    val hasSettings = module.values.isNotEmpty()

    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(bg)
            .animateContentSize(tween(200))
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null
                ) { if (hasSettings) module.isExpanded = !module.isExpanded else module.isEnabled = !module.isEnabled }
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(if (on) Brush.linearGradient(listOf(GuiColors.Accent, GuiColors.AccentAlt)) else Brush.linearGradient(listOf(GuiColors.Track, GuiColors.Track)))
            )
            Spacer(Modifier.width(10.dp))
            Text(
                module.name.translatedSelf,
                color = if (on) GuiColors.Text else GuiColors.TextDim,
                fontSize = 14.sp,
                fontWeight = if (on) FontWeight.SemiBold else FontWeight.Medium,
                modifier = Modifier.weight(1f)
            )
            if (hasSettings) {
                Text(
                    "›",
                    color = GuiColors.TextDim,
                    fontSize = 20.sp,
                    modifier = Modifier.padding(end = 10.dp).rotate(arrow)
                )
            }
            Switch(
                checked = on,
                onCheckedChange = { module.isEnabled = it },
                colors = SwitchDefaults.colors(
                    checkedThumbColor = Color.White,
                    checkedTrackColor = GuiColors.Accent,
                    checkedBorderColor = Color.Transparent,
                    uncheckedThumbColor = Color(0xFF6B6B80),
                    uncheckedTrackColor = GuiColors.Track,
                    uncheckedBorderColor = Color.Transparent
                ),
                modifier = Modifier.height(28.dp)
            )
        }

        if (module.isExpanded && hasSettings) {
            Column(
                Modifier.padding(start = 14.dp, end = 14.dp, bottom = 12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                module.values.forEach { SettingRow(it) }
            }
        }
    }
}

@Composable
private fun SettingRow(value: Value<*>) {
    when (value) {
        is BoolValue -> Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(value.name.translatedSelf, color = GuiColors.TextDim, fontSize = 12.sp, modifier = Modifier.weight(1f))
            Switch(
                checked = value.value,
                onCheckedChange = { value.value = it },
                colors = SwitchDefaults.colors(
                    checkedThumbColor = Color.White,
                    checkedTrackColor = GuiColors.AccentAlt,
                    checkedBorderColor = Color.Transparent,
                    uncheckedThumbColor = Color(0xFF6B6B80),
                    uncheckedTrackColor = GuiColors.Track,
                    uncheckedBorderColor = Color.Transparent
                ),
                modifier = Modifier.height(24.dp)
            )
        }

        is FloatValue -> SliderRow(
            name = value.name,
            label = String.format("%.2f", value.value),
            current = value.value,
            range = value.range
        ) { value.value = ((it * 100f).roundToInt() / 100f) }

        is IntValue -> SliderRow(
            name = value.name,
            label = value.value.toString(),
            current = value.value.toFloat(),
            range = value.range.first.toFloat()..value.range.last.toFloat()
        ) { value.value = it.roundToInt() }

        is EnumValue<*> -> EnumRow(value)

        is ListValue -> ChipRow(
            name = value.name,
            options = value.listItems.map { it.name },
            selected = value.value.name
        ) { picked -> value.listItems.find { it.name == picked }?.let { value.value = it } }

        is StringValue -> Column(Modifier.fillMaxWidth()) {
            Text(value.name.translatedSelf, color = GuiColors.TextDim, fontSize = 12.sp)
            OutlinedTextField(
                value = value.value,
                onValueChange = { value.value = it },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = GuiColors.Text,
                    unfocusedTextColor = GuiColors.Text,
                    focusedBorderColor = GuiColors.Accent,
                    unfocusedBorderColor = GuiColors.Border
                )
            )
        }
    }
}

@Composable
private fun SliderRow(
    name: String,
    label: String,
    current: Float,
    range: ClosedFloatingPointRange<Float>,
    onChange: (Float) -> Unit
) {
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth()) {
            Text(name.translatedSelf, color = GuiColors.TextDim, fontSize = 12.sp, modifier = Modifier.weight(1f))
            Text(label, color = GuiColors.AccentAlt, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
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
            modifier = Modifier.height(28.dp)
        )
    }
}

@Composable
private fun <T : Enum<T>> EnumRow(value: EnumValue<T>) {
    val options = value.enumClass.enumConstants?.toList().orEmpty()
    ChipRow(
        name = value.name,
        options = options.map { it.name },
        selected = value.value.name
    ) { picked -> options.find { it.name == picked }?.let { value.value = it } }
}

@Composable
private fun ChipRow(name: String, options: List<String>, selected: String, onPick: (String) -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        Text(name.translatedSelf, color = GuiColors.TextDim, fontSize = 12.sp)
        Spacer(Modifier.height(4.dp))
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            options.forEach { option ->
                val sel = option == selected
                Box(
                    Modifier
                        .clip(RoundedCornerShape(50))
                        .background(if (sel) GuiColors.Accent else GuiColors.Track)
                        .clickable { onPick(option) }
                        .padding(horizontal = 12.dp, vertical = 5.dp)
                ) {
                    Text(
                        option.translatedSelf,
                        color = if (sel) Color.White else GuiColors.TextDim,
                        fontSize = 11.sp,
                        fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Normal
                    )
                }
            }
        }
    }
}

@Composable
internal fun CategoryPill(label: String, selected: Boolean, count: Int?, onClick: () -> Unit) {
    val bg by animateColorAsState(if (selected) GuiColors.Accent else GuiColors.Card, tween(180), label = "pill")
    Row(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(bg)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            label,
            color = if (selected) Color.White else GuiColors.TextDim,
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
        )
        if (count != null) {
            Spacer(Modifier.width(6.dp))
            Text(
                count.toString(),
                color = if (selected) Color.White.copy(alpha = 0.8f) else GuiColors.TextDim.copy(alpha = 0.6f),
                fontSize = 10.sp
            )
        }
    }
}
