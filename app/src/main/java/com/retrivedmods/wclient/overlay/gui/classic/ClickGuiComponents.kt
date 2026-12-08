package com.retrivedmods.wclient.overlay.gui.classic

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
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
    val Panel = Color(0xE60C0C14)
    val Header = Color(0xFF14141F)
    val RowOn = Color(0x33A855F7)
    val Settings = Color(0xFF0F0F18)
    val Accent = Color(0xFFA855F7)
    val AccentAlt = Color(0xFF22D3EE)
    val Text = Color(0xFFEDEDF5)
    val TextDim = Color(0xFF8E8EA3)
    val Track = Color(0xFF26263A)
}

internal fun prettyName(raw: String): String =
    raw.replace('_', ' ').lowercase().replaceFirstChar { it.uppercase() }

/** A draggable category window like in a PC client: tap a module to toggle it, "+" opens its settings. */
@Composable
internal fun CategoryPanel(
    title: String,
    modules: List<Module>,
    startOffset: IntOffset,
    width: Dp,
    maxBodyHeight: Dp
) {
    var offset by remember { mutableStateOf(startOffset) }

    Column(
        Modifier
            .offset { offset }
            .width(width)
            .clip(RoundedCornerShape(8.dp))
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}
            .background(GuiColors.Panel)
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(32.dp)
                .background(GuiColors.Header)
                .pointerInput(Unit) {
                    detectDragGestures { change, drag ->
                        change.consume()
                        offset = IntOffset(offset.x + drag.x.roundToInt(), offset.y + drag.y.roundToInt())
                    }
                },
            contentAlignment = Alignment.Center
        ) {
            Text(
                title.uppercase(),
                color = GuiColors.Text,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 1.5.sp
            )
            Box(
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(2.dp)
                    .background(Brush.horizontalGradient(listOf(GuiColors.Accent, GuiColors.AccentAlt)))
            )
        }

        Column(
            Modifier
                .heightIn(max = maxBodyHeight)
                .verticalScroll(rememberScrollState())
        ) {
            modules.forEach { ModuleRow(it) }
        }
    }
}

@Composable
private fun ModuleRow(module: Module) {
    val on = module.isEnabled
    val expanded = module.isExpanded
    val hasSettings = module.values.isNotEmpty()

    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier
                .fillMaxWidth()
                .background(if (on) GuiColors.RowOn else Color.Transparent)
                .clickable { module.isEnabled = !module.isEnabled },
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                Modifier
                    .width(3.dp)
                    .height(28.dp)
                    .background(if (on) GuiColors.Accent else Color.Transparent)
            )
            Text(
                module.name.translatedSelf,
                color = if (on) GuiColors.Text else GuiColors.TextDim,
                fontSize = 12.sp,
                fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 1,
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 8.dp)
            )
            if (hasSettings) {
                Text(
                    if (expanded) "−" else "+",
                    color = GuiColors.TextDim,
                    fontSize = 16.sp,
                    modifier = Modifier
                        .clickable { module.isExpanded = !module.isExpanded }
                        .padding(horizontal = 12.dp, vertical = 4.dp)
                )
            }
        }
        if (expanded && hasSettings) {
            SettingsBlock(module)
        }
    }
}

@Composable
private fun SettingsBlock(module: Module) {
    Column(
        Modifier
            .fillMaxWidth()
            .background(GuiColors.Settings)
            .padding(start = 10.dp, end = 8.dp, top = 4.dp, bottom = 6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        module.values.forEach { value ->
            when (value) {
                is BoolValue -> BoolSetting(value)
                is FloatValue -> SliderSetting(value)
                is IntValue -> SliderSetting(value)
                is EnumValue<*> -> EnumCycle(value)
                is ListValue -> ListCycle(value)
                is StringValue -> TextSetting(value)
            }
        }
    }
}

@Composable
private fun BoolSetting(value: BoolValue) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable { value.value = !value.value },
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            value.name.translatedSelf,
            color = GuiColors.TextDim,
            fontSize = 11.sp,
            modifier = Modifier.weight(1f)
        )
        val shape = RoundedCornerShape(4.dp)
        Box(
            Modifier
                .size(14.dp)
                .clip(shape)
                .border(1.5.dp, GuiColors.Accent, shape)
                .background(if (value.value) GuiColors.Accent else Color.Transparent)
        )
    }
}

@Composable
private fun CycleRow(name: String, current: String, onNext: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onNext),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(name, color = GuiColors.TextDim, fontSize = 11.sp, modifier = Modifier.weight(1f))
        Text(
            "‹ ${prettyName(current)} ›",
            color = GuiColors.Accent,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold
        )
    }
}

@Composable
private fun <T : Enum<T>> EnumCycle(value: EnumValue<T>) {
    val options = value.enumClass.enumConstants?.toList().orEmpty()
    CycleRow(value.name.translatedSelf, value.value.name) {
        if (options.isNotEmpty()) {
            val index = options.indexOf(value.value)
            value.value = options[(index + 1) % options.size]
        }
    }
}

@Composable
private fun ListCycle(value: ListValue) {
    CycleRow(value.name.translatedSelf, value.value.name) {
        val items = value.listItems.toList()
        if (items.isNotEmpty()) {
            val index = items.indexOf(value.value)
            value.value = items[(index + 1) % items.size]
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
            Text(value.name.translatedSelf, color = GuiColors.TextDim, fontSize = 11.sp, modifier = Modifier.weight(1f))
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
            modifier = Modifier.height(22.dp)
        )
    }
}

@Composable
private fun TextSetting(value: StringValue) {
    val shape = RoundedCornerShape(6.dp)
    Column(Modifier.fillMaxWidth()) {
        Text(value.name.translatedSelf, color = GuiColors.TextDim, fontSize = 11.sp)
        BasicTextField(
            value = value.value,
            onValueChange = { value.value = it },
            singleLine = true,
            textStyle = TextStyle(color = GuiColors.Text, fontSize = 12.sp),
            cursorBrush = SolidColor(GuiColors.Accent),
            modifier = Modifier
                .padding(top = 3.dp)
                .fillMaxWidth()
                .clip(shape)
                .border(1.dp, GuiColors.Accent, shape)
                .padding(horizontal = 8.dp, vertical = 5.dp)
        )
    }
}

/** Small outlined button used in the top bar (Config / Log / close). */
@Composable
internal fun HeaderButton(label: String, active: Boolean = false, onClick: () -> Unit) {
    val shape = RoundedCornerShape(50)
    Box(
        Modifier
            .clip(shape)
            .border(1.5.dp, GuiColors.Accent, shape)
            .background(if (active) GuiColors.Accent else Color(0xCC0C0C14))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 5.dp)
    ) {
        Text(
            label,
            color = if (active) Color.White else GuiColors.Text,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold
        )
    }
}
