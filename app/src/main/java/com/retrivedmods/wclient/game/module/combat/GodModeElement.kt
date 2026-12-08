package com.project.lumina.client.game.module.impl.combat

import com.project.lumina.client.constructors.CheatCategory
import com.project.lumina.client.constructors.Element
import com.project.lumina.client.game.InterceptablePacket
import org.cloudburstmc.protocol.bedrock.data.entity.EntityEventType
import org.cloudburstmc.protocol.bedrock.packet.EntityEventPacket
import org.cloudburstmc.protocol.bedrock.packet.SetEntityMotionPacket
import org.cloudburstmc.protocol.bedrock.packet.SetHealthPacket
import org.cloudburstmc.protocol.bedrock.packet.UpdateAttributesPacket

/**
 * GodMode (client-side): hides damage feedback for the local player -
 * health drops, hurt animation and knockback packets are dropped before
 * they reach the game. Health is decided by the SERVER, so this does not
 * make the player truly invulnerable on server-authoritative servers.
 */
class GodModeElement : Element(
    name = "GodMode",
    category = CheatCategory.Combat
) {

    private val blockHealthUpdates by boolValue("Block Health Drop", true)
    private val blockHurtEvent by boolValue("Block Hurt Animation", true)
    private val blockKnockback by boolValue("Block Knockback", true)

    override fun beforePacketBound(interceptablePacket: InterceptablePacket) {
        if (!isEnabled) return
        val packet = interceptablePacket.packet
        val self = session.localPlayer.runtimeEntityId

        when (packet) {
            is SetHealthPacket -> if (blockHealthUpdates) {
                packet.health = 20
            }

            is UpdateAttributesPacket -> if (blockHealthUpdates && packet.runtimeEntityId == self) {
                val health = packet.attributes.find { it.name == "minecraft:health" } ?: return
                val max = health.maximum
                packet.attributes.replaceAll {
                    if (it.name == "minecraft:health") it.let { a ->
                        org.cloudburstmc.protocol.bedrock.data.AttributeData(a.name, a.minimum, a.maximum, max, a.defaultValue)
                    } else it
                }
            }

            is EntityEventPacket -> if (blockHurtEvent && packet.runtimeEntityId == self &&
                packet.type == EntityEventType.HURT
            ) {
                interceptablePacket.intercept()
            }

            is SetEntityMotionPacket -> if (blockKnockback && packet.runtimeEntityId == self) {
                interceptablePacket.intercept()
            }
        }
    }
}
