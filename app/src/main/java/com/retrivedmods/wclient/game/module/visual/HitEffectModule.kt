package com.retrivedmods.wclient.game.module.visual

import com.retrivedmods.wclient.game.InterceptablePacket
import com.retrivedmods.wclient.game.Module
import com.retrivedmods.wclient.game.ModuleCategory
import org.cloudburstmc.protocol.bedrock.data.SoundEvent
import org.cloudburstmc.protocol.bedrock.data.entity.EntityEventType
import org.cloudburstmc.protocol.bedrock.data.inventory.transaction.InventoryTransactionType
import org.cloudburstmc.protocol.bedrock.packet.EntityEventPacket
import org.cloudburstmc.protocol.bedrock.packet.InventoryTransactionPacket
import org.cloudburstmc.protocol.bedrock.packet.LevelSoundEventPacket

class HitEffectModule : Module("hit_effect", ModuleCategory.Visual) {

    private val effectMode by enumValue("effect", EffectMode.CRITICAL, EffectMode::class.java)
    private val playSound by boolValue("sound", true)

    override fun beforePacketBound(interceptablePacket: InterceptablePacket) {
        if (!isEnabled || !isSessionCreated) return
        val packet = interceptablePacket.packet
        if (packet !is InventoryTransactionPacket) return
        if (packet.transactionType != InventoryTransactionType.ITEM_USE_ON_ENTITY || packet.actionType != 1) return

        try {
            val target = session.level.entityMap[packet.runtimeEntityId] ?: return

            if (effectMode == EffectMode.CRITICAL || effectMode == EffectMode.BOTH) {
                val ev = EntityEventPacket().apply {
                    runtimeEntityId = target.runtimeEntityId
                    type = EntityEventType.ATTACK_START
                }
                session.clientBound(ev)
            }

            if (playSound) {
                val soundEvent = when (effectMode) {
                    EffectMode.THUNDER -> SoundEvent.THUNDER
                    EffectMode.STRONG -> SoundEvent.ATTACK_STRONG
                    else -> SoundEvent.ATTACK_CRITICAL
                }
                val snd = LevelSoundEventPacket().apply {
                    sound = soundEvent
                    position = target.vec3Position
                    extraData = -1
                    identifier = "minecraft:player"
                    isBabySound = false
                    isRelativeVolumeDisabled = false
                }
                session.clientBound(snd)
            }
        } catch (_: Throwable) {
        }
    }

    enum class EffectMode {
        CRITICAL,
        STRONG,
        THUNDER,
        BOTH
    }
}
