package com.retrivedmods.wclient.game.module.misc

import com.retrivedmods.wclient.game.InterceptablePacket
import com.retrivedmods.wclient.game.Module
import com.retrivedmods.wclient.game.ModuleCategory
import com.retrivedmods.wclient.overlay.hud.ArrayListOverlay

class ArrayListModule : Module("arraylist", ModuleCategory.Visual) {

    private val sortMode by enumValue("sort", SortMode.LENGTH, SortMode::class.java)
    private val accentTheme by enumValue("theme", AccentTheme.OLIVE, AccentTheme::class.java)
    private val showBar by boolValue("side_bar", true)
    private val showBackground by boolValue("background", true)
    private val scale by floatValue("scale", 1.0f, 0.7f..1.5f)
    private val posX by intValue("x_offset", 10, 0..100)
    private val posY by intValue("y_offset", 14, 0..100)

    override fun onEnabled() {
        super.onEnabled()
        ArrayListOverlay.updateConfig(
            sortLength = sortMode == SortMode.LENGTH,
            theme = accentTheme.name,
            bar = showBar,
            bg = showBackground,
            hudScale = scale,
            x = posX,
            y = posY
        )
        ArrayListOverlay.showOverlay()
    }

    override fun onDisabled() {
        super.onDisabled()
        ArrayListOverlay.dismissOverlay()
    }

    override fun beforePacketBound(interceptablePacket: InterceptablePacket) {
        // Lightweight: no per-packet Compose updates needed
    }

    enum class SortMode { LENGTH, ALPHABET }
    enum class AccentTheme { OLIVE, CYAN, WHITE, PURPLE }
}
