package com.retrivedmods.wclient.game.module.misc

import com.retrivedmods.wclient.game.InterceptablePacket
import com.retrivedmods.wclient.game.InterceptablePacket
import com.retrivedmods.wclient.game.Module
import com.retrivedmods.wclient.game.ModuleCategory
import com.retrivedmods.wclient.game.ModuleManager
import com.retrivedmods.wclient.overlay.hud.ArrayListOverlay
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class ArrayListModule : Module("arraylist", ModuleCategory.Misc) {

    private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private var updateJob: Job? = null

    private val position by enumValue("Position", Position.TOP_RIGHT, Position::class.java)
    private val sortMode by enumValue("Sort", SortMode.LENGTH, SortMode::class.java)
    private val animationSpeed by intValue("Animation Speed", 250, 100..1000)
    private val showBackground by boolValue("Background", true)
    private val backgroundAlpha by floatValue("Background Alpha", 0.55f, 0.0f..1.0f)
    private val showBorder by boolValue("Border", true)
    private val borderStyle by enumValue("Border Style", BorderStyle.RIGHT, BorderStyle::class.java)
    private val borderWidth by intValue("Border Width", 2, 1..5)
    private val colorMode by enumValue("Color Mode", ColorMode.ASTOLFO, ColorMode::class.java)
    private val rainbowSpeed by floatValue("Rainbow Speed", 1.0f, 0.1f..5.0f)
    private val fontSize by intValue("Font Size", 13, 8..24)
    private val spacing by intValue("Spacing", 1, 0..10)
    private val cornerRadius by intValue("Corner Radius", 3, 0..12)
    private val paddingX by intValue("Padding X", 8, 4..16)
    private val paddingY by intValue("Padding Y", 3, 1..8)
    private val lowercase by boolValue("Lowercase", false)
    private val showCategory by boolValue("Show Category", false)
    private val fadeAnimation by boolValue("Fade Animation", true)
    private val slideAnimation by boolValue("Slide Animation", true)
    private val fontStyle by enumValue("Font Style", FontStyle.NORMAL, FontStyle::class.java)
    private val gradientIntensity by floatValue("Gradient Intensity", 1.0f, 0.5f..3.0f)
    private val glowEffect by boolValue("Glow Effect", true)
    private val textShadow by boolValue("Text Shadow", true)
    private val smoothGradient by boolValue("Smooth Gradient", false)

    private val updateInterval = 60L
    private var lastModules: List<ArrayListOverlay.ModuleInfo> = emptyList()
    private var lastSettingsSnapshot: SettingsSnapshot? = null

    private data class SettingsSnapshot(
        val position: Position,
        val sortMode: SortMode,
        val animationSpeed: Int,
        val showBackground: Boolean,
        val backgroundAlpha: Float,
        val showBorder: Boolean,
        val borderStyle: BorderStyle,
        val borderWidth: Int,
        val colorMode: ColorMode,
        val rainbowSpeed: Float,
        val fontSize: Int,
        val spacing: Int,
        val cornerRadius: Int,
        val paddingX: Int,
        val paddingY: Int,
        val lowercase: Boolean,
        val showCategory: Boolean,
        val fadeAnimation: Boolean,
        val slideAnimation: Boolean,
        val fontStyle: FontStyle,
        val gradientIntensity: Float,
        val glowEffect: Boolean,
        val textShadow: Boolean,
        val smoothGradient: Boolean
    )

    override fun onEnabled() {
        super.onEnabled()
        try {
            if (isSessionCreated) {
                lastModules = emptyList()
                lastSettingsSnapshot = null
                updateSettings(force = true)
                updateModuleList(force = true)
                ArrayListOverlay.setOverlayEnabled(true)
                startUpdateLoop()
            }
        } catch (e: Exception) {
            println("Error enabling ArrayList: ${e.message}")
        }
    }

    override fun onDisabled() {
        super.onDisabled()
        stopUpdateLoop()
        if (isSessionCreated) {
            ArrayListOverlay.setOverlayEnabled(false)
        }
    }

    override fun onDisconnect(reason: String) {
        stopUpdateLoop()
        if (isSessionCreated) {
            ArrayListOverlay.setOverlayEnabled(false)
        }
    }

    private fun stopUpdateLoop() {
        updateJob?.cancel()
        updateJob = null
    }

    private fun startUpdateLoop() {
        stopUpdateLoop()
        updateJob = scope.launch {
            while (isEnabled && isSessionCreated) {
                updateSettings(force = false)
                updateModuleList(force = false)
                delay(updateInterval)
            }
        }
    }

    private fun updateSettings(force: Boolean) {
        val snapshot = SettingsSnapshot(
            position = position,
            sortMode = sortMode,
            animationSpeed = animationSpeed,
            showBackground = showBackground,
            backgroundAlpha = backgroundAlpha,
            showBorder = showBorder,
            borderStyle = borderStyle,
            borderWidth = borderWidth,
            colorMode = colorMode,
            rainbowSpeed = rainbowSpeed,
            fontSize = fontSize,
            spacing = spacing,
            cornerRadius = cornerRadius,
            paddingX = paddingX,
            paddingY = paddingY,
            lowercase = lowercase,
            showCategory = showCategory,
            fadeAnimation = fadeAnimation,
            slideAnimation = slideAnimation,
            fontStyle = fontStyle,
            gradientIntensity = gradientIntensity,
            glowEffect = glowEffect,
            textShadow = textShadow,
            smoothGradient = smoothGradient
        )

        if (!force && snapshot == lastSettingsSnapshot) return
        lastSettingsSnapshot = snapshot

        ArrayListOverlay.setPosition(snapshot.position)
        ArrayListOverlay.setSortMode(snapshot.sortMode)
        ArrayListOverlay.setAnimationSpeed(snapshot.animationSpeed)
        ArrayListOverlay.setShowBackground(snapshot.showBackground)
        ArrayListOverlay.setBackgroundAlpha(snapshot.backgroundAlpha)
        ArrayListOverlay.setShowBorder(snapshot.showBorder)
        ArrayListOverlay.setBorderStyle(snapshot.borderStyle)
        ArrayListOverlay.setBorderWidth(snapshot.borderWidth)
        ArrayListOverlay.setColorMode(snapshot.colorMode)
        ArrayListOverlay.setRainbowSpeed(snapshot.rainbowSpeed)
        ArrayListOverlay.setFontSize(snapshot.fontSize)
        ArrayListOverlay.setSpacing(snapshot.spacing)
        ArrayListOverlay.setCornerRadius(snapshot.cornerRadius)
        ArrayListOverlay.setPaddingX(snapshot.paddingX)
        ArrayListOverlay.setPaddingY(snapshot.paddingY)
        ArrayListOverlay.setLowercase(snapshot.lowercase)
        ArrayListOverlay.setShowCategory(snapshot.showCategory)
        ArrayListOverlay.setFadeAnimation(snapshot.fadeAnimation)
        ArrayListOverlay.setSlideAnimation(snapshot.slideAnimation)
        ArrayListOverlay.setFontStyle(snapshot.fontStyle)
        ArrayListOverlay.setGradientIntensity(snapshot.gradientIntensity)
        ArrayListOverlay.setGlowEffect(snapshot.glowEffect)
        ArrayListOverlay.setTextShadow(snapshot.textShadow)
        ArrayListOverlay.setSmoothGradient(snapshot.smoothGradient)
    }

    private fun updateModuleList(force: Boolean) {
        val enabledModules = ModuleManager.modules
            .filter { module ->
                module.isEnabled &&
                        module.name.isNotEmpty() &&
                        module != this
            }
            .map { module ->
                ArrayListOverlay.ModuleInfo(
                    name = module.name,
                    category = module.category.name,
                    isEnabled = module.isEnabled,
                    priority = calculatePriority(module)
                )
            }

        if (!force && enabledModules == lastModules) return
        lastModules = enabledModules
        ArrayListOverlay.setModules(enabledModules)
    }

    private fun calculatePriority(module: Module): Int {
        return when (sortMode) {
            SortMode.LENGTH -> module.name.length
            SortMode.ALPHABETICAL -> -(module.name.firstOrNull()?.code ?: 0)
            SortMode.CATEGORY -> module.category.ordinal
            SortMode.CUSTOM -> when (module.category) {
                ModuleCategory.Combat -> 1000
                ModuleCategory.Motion -> 900
                ModuleCategory.Visual -> 800
                ModuleCategory.Misc -> 700
                else -> 500
            }
        }
    }

    override fun beforePacketBound(interceptablePacket: InterceptablePacket) {}

    override fun beforePacketBound(interceptablePacket: InterceptablePacket) {}

    enum class Position {
        TOP_RIGHT,
        TOP_LEFT
    }

    enum class SortMode {
        LENGTH, ALPHABETICAL, CATEGORY, CUSTOM
    }

    enum class BorderStyle {
        LEFT, RIGHT, TOP, BOTTOM, FULL, NONE
    }

    enum class ColorMode {
        ASTOLFO,
        SMOOTH_GRADIENT,
        RAINBOW,
        GRADIENT,
        WAVE,
        PULSE,
        SUNSET,
        OCEAN,
        STATIC,
        CATEGORY_BASED,
        RANDOM
    }

    enum class FontStyle {
        NORMAL,
        MINECRAFT
    }
}
