package com.retrivedmods.wclient.overlay.hud

import android.view.Gravity
import android.view.WindowManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.retrivedmods.wclient.R
import com.retrivedmods.wclient.game.module.misc.ArrayListModule
import com.retrivedmods.wclient.overlay.OverlayManager
import com.retrivedmods.wclient.overlay.OverlayWindow
import com.retrivedmods.wclient.ui.theme.WColors
import com.retrivedmods.wclient.util.translatedSelf
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.sin

class ArrayListOverlay : OverlayWindow() {

    private val _layoutParams by lazy {
        super.layoutParams.apply {
            flags =
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                        WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                        WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                        WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN

            width = WindowManager.LayoutParams.WRAP_CONTENT
            height = WindowManager.LayoutParams.WRAP_CONTENT
            gravity = Gravity.TOP or Gravity.END
            x = 16
            y = 16
        }
    }

    override val layoutParams: WindowManager.LayoutParams
        get() = _layoutParams

    private var position by mutableStateOf(ArrayListModule.Position.TOP_RIGHT)
    private var modules by mutableStateOf(listOf<ModuleInfo>())
    private var sortMode by mutableStateOf(ArrayListModule.SortMode.LENGTH)
    private var animationSpeed by mutableStateOf(250)
    private var showBackground by mutableStateOf(true)
    private var backgroundAlpha by mutableStateOf(0.55f)
    private var showBorder by mutableStateOf(true)
    private var borderStyle by mutableStateOf(ArrayListModule.BorderStyle.RIGHT)
    private var borderWidth by mutableStateOf(2)
    private var colorMode by mutableStateOf(ArrayListModule.ColorMode.ASTOLFO)
    private var rainbowSpeed by mutableStateOf(1.0f)
    private var fontSize by mutableStateOf(13)
    private var spacing by mutableStateOf(1)
    private var cornerRadius by mutableStateOf(3)
    private var paddingX by mutableStateOf(8)
    private var paddingY by mutableStateOf(3)
    private var lowercase by mutableStateOf(false)
    private var showCategory by mutableStateOf(false)
    private var fadeAnimation by mutableStateOf(true)
    private var slideAnimation by mutableStateOf(true)
    private var fontStyle by mutableStateOf(ArrayListModule.FontStyle.NORMAL)
    private var gradientIntensity by mutableStateOf(1.0f)
    private var glowEffect by mutableStateOf(true)
    private var textShadow by mutableStateOf(true)
    private var smoothGradient by mutableStateOf(false)

    data class ModuleInfo(
        val name: String,
        val category: String,
        val isEnabled: Boolean,
        val priority: Int
    )

    private data class AnimatedEntry(
        val info: ModuleInfo,
        val visible: Boolean
    )

    companion object {
        val overlayInstance by lazy { ArrayListOverlay() }
        private var shouldShowOverlay = false

        fun showOverlay() {
            if (shouldShowOverlay) {
                try {
                    OverlayManager.showOverlayWindow(overlayInstance)
                } catch (_: Exception) {}
            }
        }

        fun dismissOverlay() {
            try {
                OverlayManager.dismissOverlayWindow(overlayInstance)
            } catch (_: Exception) {}
        }

        fun setOverlayEnabled(enabled: Boolean) {
            shouldShowOverlay = enabled
            if (enabled) showOverlay() else dismissOverlay()
        }

        fun isOverlayEnabled(): Boolean = shouldShowOverlay

        fun setPosition(pos: ArrayListModule.Position) {
            val changed = overlayInstance.position != pos
            overlayInstance.position = pos
            val targetGravity = when (pos) {
                ArrayListModule.Position.TOP_RIGHT -> Gravity.TOP or Gravity.END
                ArrayListModule.Position.TOP_LEFT -> Gravity.TOP or Gravity.START
            }
            overlayInstance._layoutParams.gravity = targetGravity
            if (changed && shouldShowOverlay) {
                try {
                    OverlayManager.dismissOverlayWindow(overlayInstance)
                    OverlayManager.showOverlayWindow(overlayInstance)
                } catch (_: Exception) {}
            }
        }

        fun setModules(moduleList: List<ModuleInfo>) {
            overlayInstance.modules = moduleList
        }

        fun setSortMode(mode: ArrayListModule.SortMode) {
            overlayInstance.sortMode = mode
        }

        fun setAnimationSpeed(speed: Int) {
            overlayInstance.animationSpeed = speed
        }

        fun setShowBackground(show: Boolean) {
            overlayInstance.showBackground = show
        }

        fun setBackgroundAlpha(alpha: Float) {
            overlayInstance.backgroundAlpha = alpha.coerceIn(0f, 1f)
        }

        fun setShowBorder(show: Boolean) {
            overlayInstance.showBorder = show
        }

        fun setBorderStyle(style: ArrayListModule.BorderStyle) {
            overlayInstance.borderStyle = style
        }

        fun setBorderWidth(width: Int) {
            overlayInstance.borderWidth = width.coerceIn(1, 5)
        }

        fun setColorMode(mode: ArrayListModule.ColorMode) {
            overlayInstance.colorMode = mode
        }

        fun setRainbowSpeed(speed: Float) {
            overlayInstance.rainbowSpeed = speed.coerceAtLeast(0.1f)
        }

        fun setFontSize(size: Int) {
            overlayInstance.fontSize = size
        }

        fun setSpacing(space: Int) {
            overlayInstance.spacing = space
        }

        fun setCornerRadius(radius: Int) {
            overlayInstance.cornerRadius = radius.coerceIn(0, 12)
        }

        fun setPaddingX(px: Int) {
            overlayInstance.paddingX = px.coerceIn(2, 20)
        }

        fun setPaddingY(py: Int) {
            overlayInstance.paddingY = py.coerceIn(1, 12)
        }

        fun setLowercase(lower: Boolean) {
            overlayInstance.lowercase = lower
        }

        fun setShowCategory(show: Boolean) {
            overlayInstance.showCategory = show
        }

        fun setFadeAnimation(fade: Boolean) {
            overlayInstance.fadeAnimation = fade
        }

        fun setSlideAnimation(slide: Boolean) {
            overlayInstance.slideAnimation = slide
        }

        fun setFontStyle(style: ArrayListModule.FontStyle) {
            overlayInstance.fontStyle = style
        }

        fun setGradientIntensity(intensity: Float) {
            overlayInstance.gradientIntensity = intensity
        }

        fun setGlowEffect(glow: Boolean) {
            overlayInstance.glowEffect = glow
        }

        fun setTextShadow(shadow: Boolean) {
            overlayInstance.textShadow = shadow
        }

        fun setSmoothGradient(smooth: Boolean) {
            overlayInstance.smoothGradient = smooth
        }
    }

    @Composable
    override fun Content() {
        if (!isOverlayEnabled()) return

        val cycleDuration = (3000f / rainbowSpeed.coerceAtLeast(0.1f)).toInt().coerceIn(250, 30000)
        val infiniteTransition = rememberInfiniteTransition(label = "arraylist_color")
        val colorOffset by infiniteTransition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = cycleDuration, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "offset"
        )

        var entries by remember { mutableStateOf(listOf<AnimatedEntry>()) }

        LaunchedEffect(modules, sortMode, lowercase, showCategory) {
            val activeMap = modules.associateBy { it.name }

            val updatedActive = modules.map { info ->
                AnimatedEntry(info = info, visible = true)
            }
            val exiting = entries
                .filter { it.info.name !in activeMap }
                .map { it.copy(visible = false) }

            val combined = sortEntries(updatedActive + exiting)
            entries = combined

            if (exiting.isNotEmpty()) {
                delay(animationSpeed.toLong() + 80L)
                entries = entries.filter { it.visible }
            }
        }

        val isRight = position == ArrayListModule.Position.TOP_RIGHT
        val slideOffset: (Int) -> Int = { fullWidth -> if (isRight) fullWidth else -fullWidth }
        val duration = animationSpeed.coerceIn(50, 1500)

        val enterTransition: EnterTransition =
            expandVertically(
                animationSpec = tween(duration, easing = FastOutSlowInEasing),
                expandFrom = Alignment.Top
            ) +
                    (if (fadeAnimation) fadeIn(tween(duration, easing = FastOutSlowInEasing)) else EnterTransition.None) +
                    (if (slideAnimation) slideInHorizontally(
                        animationSpec = tween(duration, easing = FastOutSlowInEasing),
                        initialOffsetX = slideOffset
                    ) else EnterTransition.None)

        val exitTransition: ExitTransition =
            shrinkVertically(
                animationSpec = tween(duration, easing = FastOutSlowInEasing),
                shrinkTowards = Alignment.Top
            ) +
                    (if (fadeAnimation) fadeOut(tween(duration, easing = FastOutSlowInEasing)) else ExitTransition.None) +
                    (if (slideAnimation) slideOutHorizontally(
                        animationSpec = tween(duration, easing = FastOutSlowInEasing),
                        targetOffsetX = slideOffset
                    ) else ExitTransition.None)

        val visibleCount = entries.count { it.visible }.coerceAtLeast(1)

        Column(
            horizontalAlignment = if (isRight) Alignment.End else Alignment.Start
        ) {
            var visibleIndex = 0
            entries.forEach { entry ->
                val currentIndex = if (entry.visible) visibleIndex++ else visibleIndex
                key(entry.info.name) {
                    AnimatedVisibility(
                        visible = entry.visible,
                        enter = enterTransition,
                        exit = exitTransition
                    ) {
                        ModuleItem(
                            module = entry.info,
                            index = currentIndex,
                            colorOffset = colorOffset,
                            totalModules = visibleCount,
                            isLast = currentIndex == visibleCount - 1,
                            isRight = isRight
                        )
                    }
                }
            }
        }
    }

    private fun formatDisplayText(info: ModuleInfo): String {
        val base = info.name.translatedSelf
        val text = if (lowercase) base.lowercase() else base
        return if (showCategory) "$text ${info.category}" else text
    }

    private fun sortEntries(list: List<AnimatedEntry>): List<AnimatedEntry> {
        return when (sortMode) {
            ArrayListModule.SortMode.LENGTH ->
                list.sortedByDescending { formatDisplayText(it.info).length }
            ArrayListModule.SortMode.ALPHABETICAL ->
                list.sortedBy { formatDisplayText(it.info).lowercase() }
            ArrayListModule.SortMode.CATEGORY ->
                list.sortedWith(compareBy({ it.info.category }, { formatDisplayText(it.info).lowercase() }))
            ArrayListModule.SortMode.CUSTOM ->
                list.sortedWith(compareByDescending<AnimatedEntry> { it.info.priority }.thenByDescending { formatDisplayText(it.info).length })
        }
    }

    private fun buildItemShape(isRight: Boolean): Shape {
        val r = cornerRadius.dp
        if (!showBorder || borderStyle == ArrayListModule.BorderStyle.NONE || borderStyle == ArrayListModule.BorderStyle.FULL) {
            return RoundedCornerShape(r)
        }
        return when (borderStyle) {
            ArrayListModule.BorderStyle.RIGHT -> RoundedCornerShape(topStart = r, bottomStart = r)
            ArrayListModule.BorderStyle.LEFT -> RoundedCornerShape(topEnd = r, bottomEnd = r)
            ArrayListModule.BorderStyle.TOP -> RoundedCornerShape(bottomStart = r, bottomEnd = r)
            ArrayListModule.BorderStyle.BOTTOM -> RoundedCornerShape(topStart = r, topEnd = r)
            else -> if (isRight) RoundedCornerShape(topStart = r, bottomStart = r) else RoundedCornerShape(topEnd = r, bottomEnd = r)
        }
    }

    @Composable
    private fun ModuleItem(
        module: ModuleInfo,
        index: Int,
        colorOffset: Float,
        totalModules: Int,
        isLast: Boolean,
        isRight: Boolean
    ) {
        val moduleColor = getModuleColor(index, colorOffset, totalModules, module.category)
        val nextColor = getModuleColor(index + 1, colorOffset, totalModules, module.category)
        val shape = buildItemShape(isRight)
        val borderPxWidth = if (showBorder && borderStyle != ArrayListModule.BorderStyle.NONE) borderWidth.dp else 0.dp

        val minecraftFont = remember {
            try {
                FontFamily(Font(R.font.minecraft))
            } catch (_: Exception) {
                FontFamily.Monospace
            }
        }
        val fontFamily = when (fontStyle) {
            ArrayListModule.FontStyle.MINECRAFT -> minecraftFont
            ArrayListModule.FontStyle.NORMAL -> FontFamily.SansSerif
        }

        val shadow = when {
            glowEffect -> Shadow(
                color = moduleColor.copy(alpha = 0.7f),
                offset = Offset.Zero,
                blurRadius = 10f
            )
            textShadow -> Shadow(
                color = Color.Black.copy(alpha = 0.75f),
                offset = Offset(1.5f, 1.5f),
                blurRadius = 2f
            )
            else -> Shadow.None
        }

        val displayName = module.name.translatedSelf.let { if (lowercase) it.lowercase() else it }
        val categoryTag = if (lowercase) module.category.lowercase() else module.category

        Box(
            modifier = Modifier
                .padding(bottom = if (!isLast) spacing.dp else 0.dp)
                .clip(shape)
                .let { mod ->
                    if (!showBackground) {
                        mod
                    } else if (smoothGradient) {
                        val tintColors = listOf(
                            moduleColor.copy(alpha = (backgroundAlpha * 0.55f).coerceIn(0f, 1f)),
                            WColors.Surface.copy(alpha = backgroundAlpha)
                        )
                        mod.background(
                            brush = if (isRight) Brush.horizontalGradient(tintColors.reversed())
                            else Brush.horizontalGradient(tintColors),
                            shape = shape
                        )
                    } else {
                        mod.background(
                            color = Color(0xFF0E0C12).copy(alpha = backgroundAlpha),
                            shape = shape
                        )
                    }
                }
                .let { mod ->
                    if (!showBorder || borderStyle == ArrayListModule.BorderStyle.NONE) {
                        mod
                    } else if (borderStyle == ArrayListModule.BorderStyle.FULL) {
                        mod.border(
                            width = borderPxWidth,
                            brush = Brush.linearGradient(listOf(moduleColor, nextColor)),
                            shape = shape
                        )
                    } else {
                        mod.drawBehind {
                            val stroke = borderPxWidth.toPx()
                            val brush = Brush.verticalGradient(listOf(moduleColor, nextColor))
                            when (borderStyle) {
                                ArrayListModule.BorderStyle.LEFT -> drawRect(
                                    brush = brush,
                                    topLeft = Offset.Zero,
                                    size = Size(stroke, size.height)
                                )
                                ArrayListModule.BorderStyle.RIGHT -> drawRect(
                                    brush = brush,
                                    topLeft = Offset(size.width - stroke, 0f),
                                    size = Size(stroke, size.height)
                                )
                                ArrayListModule.BorderStyle.TOP -> drawRect(
                                    brush = Brush.horizontalGradient(listOf(moduleColor, nextColor)),
                                    topLeft = Offset.Zero,
                                    size = Size(size.width, stroke)
                                )
                                ArrayListModule.BorderStyle.BOTTOM -> drawRect(
                                    brush = Brush.horizontalGradient(listOf(moduleColor, nextColor)),
                                    topLeft = Offset(0f, size.height - stroke),
                                    size = Size(size.width, stroke)
                                )
                                else -> {}
                            }
                        }
                    }
                }
                .padding(horizontal = paddingX.dp, vertical = paddingY.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center
            ) {
                if (showCategory && !isRight) {
                    Text(
                        text = categoryTag,
                        color = Color(0xFFB0B7C3),
                        fontSize = (fontSize - 2).coerceAtLeast(7).sp,
                        fontWeight = FontWeight.Normal,
                        fontFamily = fontFamily
                    )
                    Spacer(modifier = Modifier.width(5.dp))
                }

                Text(
                    text = displayName,
                    color = moduleColor,
                    fontSize = fontSize.sp,
                    fontWeight = FontWeight.SemiBold,
                    fontFamily = fontFamily,
                    style = TextStyle(shadow = shadow)
                )

                if (showCategory && isRight) {
                    Spacer(modifier = Modifier.width(5.dp))
                    Text(
                        text = categoryTag,
                        color = Color(0xFFB0B7C3),
                        fontSize = (fontSize - 2).coerceAtLeast(7).sp,
                        fontWeight = FontWeight.Normal,
                        fontFamily = fontFamily
                    )
                }
            }
        }
    }

    private fun getModuleColor(
        index: Int,
        offset: Float,
        totalModules: Int,
        category: String
    ): Color {
        val count = totalModules.coerceAtLeast(1)
        val wavePos = ((offset + (index.toFloat() / count) * gradientIntensity) % 1f + 1f) % 1f

        return when (colorMode) {
            ArrayListModule.ColorMode.ASTOLFO -> {
                val hue = (sin(wavePos * Math.PI * 2).toFloat() * 0.5f + 0.5f) * 0.35f + 0.55f
                hsvToRgb(hue % 1f, 0.55f, 1f)
            }
            ArrayListModule.ColorMode.SMOOTH_GRADIENT -> {
                val palette = listOf(
                    Color(0xFFFF4D8D),
                    Color(0xFFA855F7),
                    Color(0xFF3B82F6),
                    Color(0xFF06B6D4),
                    Color(0xFFFF4D8D)
                )
                samplePalette(palette, wavePos)
            }
            ArrayListModule.ColorMode.RAINBOW -> {
                hsvToRgb(wavePos, 0.78f, 1f)
            }
            ArrayListModule.ColorMode.GRADIENT -> {
                val progress = index.toFloat() / maxOf(count - 1, 1)
                lerpColor(Color(0xFFEF4444), Color(0xFFF43F5E), progress)
            }
            ArrayListModule.ColorMode.WAVE -> {
                val wave = sin((offset * 2 * Math.PI + index * 0.35).toFloat()) * 0.5f + 0.5f
                lerpColor(WColors.Primary, Color(0xFF38BDF8), wave)
            }
            ArrayListModule.ColorMode.PULSE -> {
                val pulse = abs(sin((offset * Math.PI + index * 0.15).toFloat()))
                lerpColor(WColors.PrimaryDark, Color.White, 0.25f + pulse * 0.65f)
            }
            ArrayListModule.ColorMode.SUNSET -> {
                val palette = listOf(
                    Color(0xFFFF5F6D),
                    Color(0xFFFF9A44),
                    Color(0xFFFFC371),
                    Color(0xFFFF5F6D)
                )
                samplePalette(palette, wavePos)
            }
            ArrayListModule.ColorMode.OCEAN -> {
                val palette = listOf(
                    Color(0xFF00C6FF),
                    Color(0xFF0072FF),
                    Color(0xFF00F5D4),
                    Color(0xFF00C6FF)
                )
                samplePalette(palette, wavePos)
            }
            ArrayListModule.ColorMode.STATIC -> WColors.AccentLight
            ArrayListModule.ColorMode.CATEGORY_BASED -> when (category) {
                "Combat" -> Color(0xFFFF4D4F)
                "Motion" -> Color(0xFF38BDF8)
                "Visual" -> Color(0xFF4ADE80)
                "Misc" -> Color(0xFFFACC15)
                "World" -> Color(0xFF22D3EE)
                else -> WColors.AccentLight
            }
            ArrayListModule.ColorMode.RANDOM -> {
                val colors = listOf(
                    Color(0xFFFF4D8D),
                    Color(0xFF38BDF8),
                    Color(0xFF4ADE80),
                    Color(0xFFFB923C),
                    Color(0xFFA78BFA),
                    Color(0xFFFACC15)
                )
                colors[index % colors.size]
            }
        }
    }

    private fun samplePalette(palette: List<Color>, progress: Float): Color {
        if (palette.size < 2) return palette.firstOrNull() ?: Color.White
        val scaled = progress.coerceIn(0f, 1f) * (palette.size - 1)
        val idx = scaled.toInt().coerceAtMost(palette.size - 2)
        val local = scaled - idx
        return lerpColor(palette[idx], palette[idx + 1], local)
    }

    private fun hsvToRgb(h: Float, s: Float, v: Float): Color {
        val hDegrees = (h % 1f + 1f) % 1f * 360f
        val c = v * s
        val x = c * (1 - abs((hDegrees / 60f) % 2 - 1))
        val m = v - c

        val (r, g, b) = when {
            hDegrees < 60 -> Triple(c, x, 0f)
            hDegrees < 120 -> Triple(x, c, 0f)
            hDegrees < 180 -> Triple(0f, c, x)
            hDegrees < 240 -> Triple(0f, x, c)
            hDegrees < 300 -> Triple(x, 0f, c)
            else -> Triple(c, 0f, x)
        }

        return Color(
            red = (r + m).coerceIn(0f, 1f),
            green = (g + m).coerceIn(0f, 1f),
            blue = (b + m).coerceIn(0f, 1f)
        )
    }

    private fun lerpColor(start: Color, stop: Color, fraction: Float): Color {
        val f = fraction.coerceIn(0f, 1f)
        return Color(
            red = start.red + f * (stop.red - start.red),
            green = start.green + f * (stop.green - start.green),
            blue = start.blue + f * (stop.blue - start.blue),
            alpha = start.alpha + f * (stop.alpha - start.alpha)
        )
    }
}