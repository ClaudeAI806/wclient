package com.retrivedmods.wclient.game.module.motion

import com.retrivedmods.wclient.game.InterceptablePacket
import com.retrivedmods.wclient.game.Module
import com.retrivedmods.wclient.game.ModuleCategory
import org.cloudburstmc.math.vector.Vector3f
import org.cloudburstmc.protocol.bedrock.data.Ability
import org.cloudburstmc.protocol.bedrock.data.AbilityLayer
import org.cloudburstmc.protocol.bedrock.data.PlayerAuthInputData
import org.cloudburstmc.protocol.bedrock.data.PlayerPermission
import org.cloudburstmc.protocol.bedrock.data.command.CommandPermission
import org.cloudburstmc.protocol.bedrock.packet.PlayerAuthInputPacket
import org.cloudburstmc.protocol.bedrock.packet.SetEntityMotionPacket
import org.cloudburstmc.protocol.bedrock.packet.StartGamePacket
import org.cloudburstmc.protocol.bedrock.packet.UpdateAbilitiesPacket
import kotlin.math.cos
import kotlin.math.sin

class FlyModule : Module("fly", ModuleCategory.Motion) {

    private val mode by enumValue("mode", Mode.VANILLA, Mode::class.java)
    private val speed by floatValue("speed", 1.5f, 0.2f..4.0f)
    private val pressJump by boolValue("press_jump", true)

    private val flyAbilities: UpdateAbilitiesPacket
        get() = UpdateAbilitiesPacket().apply {
            uniqueEntityId = session.localPlayer.uniqueEntityId
            playerPermission = PlayerPermission.OPERATOR
            commandPermission = CommandPermission.OWNER
            abilityLayers.add(AbilityLayer().apply {
                layerType = AbilityLayer.Type.BASE
                abilitiesSet.addAll(Ability.values())
                abilityValues.addAll(
                    arrayOf(
                        Ability.BUILD,
                        Ability.MINE,
                        Ability.DOORS_AND_SWITCHES,
                        Ability.OPEN_CONTAINERS,
                        Ability.ATTACK_PLAYERS,
                        Ability.ATTACK_MOBS,
                        Ability.MAY_FLY,
                        Ability.FLY_SPEED,
                        Ability.WALK_SPEED
                    )
                )
                walkSpeed = 0.1f
                flySpeed = 0.05f * speed
            })
        }

    override fun onEnabled() {
        super.onEnabled()
        if (isSessionCreated && mode == Mode.VANILLA) {
            try {
                session.clientBound(flyAbilities)
            } catch (_: Throwable) {
            }
        }
    }

    override fun onDisabled() {
        super.onDisabled()
        if (isSessionCreated && mode == Mode.VANILLA) {
            try {
                val reset = UpdateAbilitiesPacket().apply {
                    uniqueEntityId = session.localPlayer.uniqueEntityId
                    playerPermission = PlayerPermission.MEMBER
                    commandPermission = CommandPermission.ANY
                    abilityLayers.add(AbilityLayer().apply {
                        layerType = AbilityLayer.Type.BASE
                        abilitiesSet.addAll(Ability.values())
                        abilityValues.addAll(
                            arrayOf(
                                Ability.BUILD,
                                Ability.MINE,
                                Ability.DOORS_AND_SWITCHES,
                                Ability.OPEN_CONTAINERS,
                                Ability.ATTACK_PLAYERS,
                                Ability.ATTACK_MOBS
                            )
                        )
                        walkSpeed = 0.1f
                        flySpeed = 0.05f
                    })
                }
                session.clientBound(reset)
            } catch (_: Throwable) {
            }
        }
    }

    override fun beforePacketBound(interceptablePacket: InterceptablePacket) {
        if (!isEnabled || !isSessionCreated) return
        val packet = interceptablePacket.packet

        try {
            val player = session.localPlayer
            if (mode == Mode.VANILLA) {
                if (packet is UpdateAbilitiesPacket || packet is StartGamePacket) {
                    if (packet is UpdateAbilitiesPacket) interceptablePacket.intercept()
                    session.clientBound(flyAbilities)
                } else if (packet is PlayerAuthInputPacket && player.tickExists % 20L == 0L) {
                    session.clientBound(flyAbilities)
                }
                return
            }

            if (packet !is PlayerAuthInputPacket) return
            val canFly = !pressJump || packet.inputData.contains(PlayerAuthInputData.JUMP_DOWN)
            if (!canFly) return

            val yawRad = Math.toRadians(player.vec3Rotation.y.toDouble())
            val motion = when (mode) {
                Mode.JETPACK -> Vector3f.from(
                    (-sin(yawRad) * speed * 0.45).toFloat(),
                    0.42f * (speed * 0.6f).coerceIn(0.4f, 1.8f),
                    (cos(yawRad) * speed * 0.45).toFloat()
                )
                Mode.GLIDE -> Vector3f.from(
                    player.motionX,
                    -0.08f,
                    player.motionZ
                )
                Mode.VANILLA -> return
            }

            session.clientBound(SetEntityMotionPacket().apply {
                runtimeEntityId = player.runtimeEntityId
                this.motion = motion
            })
        } catch (_: Throwable) {
        }
    }

    enum class Mode {
        VANILLA,
        JETPACK,
        GLIDE
    }
}
