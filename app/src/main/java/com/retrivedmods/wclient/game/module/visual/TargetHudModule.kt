package com.retrivedmods.wclient.game.module.visual

import com.retrivedmods.wclient.game.InterceptablePacket
import com.retrivedmods.wclient.game.Module
import com.retrivedmods.wclient.game.ModuleCategory
import com.retrivedmods.wclient.game.entity.Entity
import com.retrivedmods.wclient.game.entity.EntityUnknown
import com.retrivedmods.wclient.game.entity.LocalPlayer
import com.retrivedmods.wclient.game.entity.MobList
import com.retrivedmods.wclient.game.entity.Player
import com.retrivedmods.wclient.game.friend.FriendManager
import com.retrivedmods.wclient.overlay.hud.TargetHudOverlay
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.cloudburstmc.protocol.bedrock.data.inventory.transaction.InventoryTransactionType
import org.cloudburstmc.protocol.bedrock.packet.InventoryTransactionPacket
import java.util.Locale

class TargetHudModule : Module("targethud", ModuleCategory.Visual) {

    private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())

    // Style & look
    private val style by enumValue("Style", HudStyle.MODERN, HudStyle::class.java)
    private val accentMode by enumValue("Accent", AccentColor.HEALTH, AccentColor::class.java)
    private val scale by floatValue("Scale", 1.0f, 0.6f..1.8f)
    private val backgroundOpacity by floatValue("Opacity", 0.76f, 0.0f..1.0f)
    private val cornerRadius by intValue("Radius", 12, 4..24)
    private val positionX by intValue("Position X", 0, -500..500)
    private val positionY by intValue("Position Y", -180, -500..500)

    // Visibility toggles
    private val showAvatar by boolValue("Avatar", true)
    private val showHpBar by boolValue("HP Bar", true)
    private val showDistance by boolValue("Distance", true)
    private val showStatus by boolValue("Status", true)
    private val showBorder by boolValue("Border", true)

    // Target logic
    private val onlyInCombat by boolValue("Only In Combat", false)
    private val lingerMs by intValue("Linger Ms", 2500, 300..6000)
    private val playerOnly by boolValue("Player Only", true)
    private val mobsOnly by boolValue("Mobs Only", false)
    private val ignoreFriends by boolValue("Ignore Friends", true)
    private val rangeValue by floatValue("Range", 12f, 2f..32f)
    private val maxDistance by floatValue("Max Distance", 20f, 6f..60f)

    // Runtime state
    private var lastHitTargetId = -1L
    private var lastHitTime = 0L
    private var lastOverlayPushMs = 0L

    override fun onEnabled() {
        super.onEnabled()
        resetState()
        pushSettings()
    }

    override fun onDisabled() {
        super.onDisabled()
        resetState()
        scope.launch {
            try {
                TargetHudOverlay.dismissTargetHud()
            } catch (_: Exception) {
            }
        }
    }

    override fun onDisconnect(reason: String) {
        resetState()
        scope.launch {
            try {
                TargetHudOverlay.dismissTargetHud()
            } catch (_: Exception) {
            }
        }
    }

    private fun resetState() {
        lastHitTargetId = -1L
        lastHitTime = 0L
        lastOverlayPushMs = 0L
    }

    private fun pushSettings() {
        scope.launch {
            try {
                TargetHudOverlay.setStyle(style.name)
                TargetHudOverlay.setAccentMode(accentMode.name)
                TargetHudOverlay.setPosition(positionX, positionY)
                TargetHudOverlay.setScale(scale)
                TargetHudOverlay.setShowAvatar(showAvatar)
                TargetHudOverlay.setShowHpBar(showHpBar)
                TargetHudOverlay.setShowDistance(showDistance)
                TargetHudOverlay.setShowStatus(showStatus)
                TargetHudOverlay.setShowBorder(showBorder)
                TargetHudOverlay.setBackgroundOpacity(backgroundOpacity)
                TargetHudOverlay.setCornerRadius(cornerRadius)
            } catch (_: Exception) {
            }
        }
    }

    override fun beforePacketBound(interceptablePacket: InterceptablePacket) {
        if (!isEnabled || !isSessionCreated) {
            if (TargetHudOverlay.isTargetHudVisible()) {
                scope.launch {
                    try {
                        TargetHudOverlay.dismissTargetHud()
                    } catch (_: Exception) {
                    }
                }
            }
            return
        }

        try {
            val nowMs = System.currentTimeMillis()
            val packet = interceptablePacket.packet

            // Track the player we just hit for combat mode + hurt flash
            if (packet is InventoryTransactionPacket &&
                packet.transactionType == InventoryTransactionType.ITEM_USE_ON_ENTITY &&
                packet.actionType == 1
            ) {
                val attacked = session.level.entityMap[packet.runtimeEntityId]
                if (attacked != null && attacked.isTarget()) {
                    lastHitTargetId = attacked.runtimeEntityId
                    lastHitTime = nowMs
                }
            }

            // Throttle UI updates (~25 FPS) so overlay stays buttery smooth with zero lag
            if (nowMs - lastOverlayPushMs < 40L) return
            lastOverlayPushMs = nowMs

            pushSettings()

            val target = resolveTarget(nowMs)
            if (target == null) {
                if (TargetHudOverlay.isTargetHudVisible()) {
                    scope.launch {
                        try {
                            TargetHudOverlay.dismissTargetHud()
                        } catch (_: Exception) {
                        }
                    }
                }
                return
            }

            val player = session.localPlayer
            val username = getEntityName(target)
            val distance = target.distance(player)
            val skinData = if (target is Player) {
                session.level.playerMap[target.uuid]?.skin
            } else null

            val hpAttr = target.attributes["minecraft:health"]
            val health = hpAttr?.value ?: -1f
            val maxHealth = hpAttr?.maximum ?: 20f
            val localHp = player.attributes["minecraft:health"]?.value ?: 20f

            val hurtElapsed = nowMs - lastHitTime
            val hurtFlash = if (target.runtimeEntityId == lastHitTargetId && hurtElapsed in 0..320) {
                (1f - hurtElapsed / 320f).coerceIn(0f, 1f)
            } else {
                0f
            }

            scope.launch {
                try {
                    TargetHudOverlay.showTargetHud(
                        username = username,
                        skin = skinData,
                        distance = distance,
                        maxDistance = maxDistance,
                        hurtTime = hurtFlash,
                        health = health,
                        maxHealth = maxHealth,
                        localHealth = localHp
                    )
                } catch (_: Exception) {
                }
            }
        } catch (_: Exception) {
        }
    }

    private fun resolveTarget(nowMs: Long): Entity? {
        val player = session.localPlayer
        val combatActive = lastHitTargetId != -1L && nowMs - lastHitTime <= lingerMs

        if (combatActive) {
            val recent = session.level.entityMap[lastHitTargetId]
            if (recent != null && recent.isTarget() && recent.distance(player) <= maxDistance) {
                return recent
            }
        }

        if (onlyInCombat) return null

        return session.level.entityMap.values
            .filter { entity ->
                entity.isTarget() && entity.distance(player) <= rangeValue
            }
            .minByOrNull { it.distance(player) }
    }

    private fun Entity.isTarget(): Boolean {
        return when (this) {
            is LocalPlayer -> false
            is Player -> {
                if (mobsOnly && !playerOnly) false
                else if (ignoreFriends && FriendManager.isFriend(uuid)) false
                else !isBot()
            }
            is EntityUnknown -> {
                if (playerOnly && !mobsOnly) false
                else identifier in MobList.mobTypes
            }
            else -> false
        }
    }

    private fun Player.isBot(): Boolean {
        if (this is LocalPlayer) return false
        val playerData = session.level.playerMap[uuid]
        return (playerData?.name?.toString() ?: "").isBlank()
    }

    private fun getEntityName(entity: Entity): String {
        return when (entity) {
            is Player -> session.level.playerMap[entity.uuid]?.name?.toString()
                ?.takeIf { it.isNotBlank() } ?: "Player"
            is EntityUnknown -> entity.identifier.split(":").lastOrNull()?.replaceFirstChar {
                if (it.isLowerCase()) it.titlecase(Locale.getDefault()) else it.toString()
            } ?: "Unknown"
            else -> entity.javaClass.simpleName
        }
    }

    enum class HudStyle {
        MODERN,
        COMPACT,
        MINIMAL
    }

    enum class AccentColor {
        HEALTH,
        CYAN,
        PURPLE,
        RED,
        WHITE
    }
}
