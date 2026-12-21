package com.retrivedmods.wclient.game.module.combat

import com.retrivedmods.wclient.game.ActionBarManager
import com.retrivedmods.wclient.game.InterceptablePacket
import com.retrivedmods.wclient.game.Module
import com.retrivedmods.wclient.game.ModuleCategory
import org.cloudburstmc.math.vector.Vector3f
import org.cloudburstmc.protocol.bedrock.data.PlayerAuthInputData
import org.cloudburstmc.protocol.bedrock.data.entity.EntityEventType
import org.cloudburstmc.protocol.bedrock.packet.EntityEventPacket
import org.cloudburstmc.protocol.bedrock.packet.PlayerAuthInputPacket
import org.cloudburstmc.protocol.bedrock.packet.SetEntityMotionPacket
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * Velocity (knockback control).
 *
 * Changes the knockback the server sends you (SetEntityMotion for your own entity).
 *
 * Modes
 *  CANCEL   : the knockback packet is dropped completely.
 *  PERCENT  : horizontal / vertical knockback scaled by horizontal_percent / vertical_percent.
 *  REVERSE  : horizontal knockback is flipped (you get pushed toward the attacker) and scaled by
 *             reverse_strength; vertical uses vertical_percent.
 *  RANDOM   : like PERCENT, but the percentage is rolled between random_min and random_max.
 *  LIMIT    : keeps the knockback but caps the horizontal speed at max_speed.
 *  FIXED    : replaces the vertical part with fixed_vertical (horizontal uses horizontal_percent).
 *  DELAY    : holds the knockback for delay_ms, then applies it scaled by the percentages.
 *
 * Options
 *  chance            : probability (%) that a knockback is changed at all.
 *  condition         : ALWAYS, only while on GROUND or only while in the AIR.
 *  min_strength      : knockbacks weaker than this are left alone (pushes, small bumps).
 *  jump_reset        : after being hit on the ground, sends a jump on the next input tick.
 *  ignore_explosions : knockbacks stronger than explosion_threshold are left alone.
 *  show_info         : action bar line with the current mode / percentages.
 */
class VelocityModule : Module("velocity", ModuleCategory.Combat) {

    enum class Mode { CANCEL, PERCENT, REVERSE, RANDOM, LIMIT, FIXED, DELAY }
    enum class Condition { ALWAYS, GROUND, AIR }

    private val mode by enumValue("mode", Mode.PERCENT, Mode::class.java)
    private val horizontalPercent by intValue("horizontal_percent", 0, 0..100)
    private val verticalPercent by intValue("vertical_percent", 100, 0..100)
    private val reverseStrength by floatValue("reverse_strength", 0.6f, 0.1f..2f)
    private val randomMin by intValue("random_min", 0, 0..100)
    private val randomMax by intValue("random_max", 60, 0..100)
    private val maxSpeed by floatValue("max_speed", 0.3f, 0.05f..2f)
    private val fixedVertical by floatValue("fixed_vertical", 0.2f, 0f..1f)
    private val delayMs by intValue("delay_ms", 120, 0..500)

    private val chance by intValue("chance", 100, 0..100)
    private val condition by enumValue("condition", Condition.ALWAYS, Condition::class.java)
    private val minStrength by floatValue("min_strength", 0f, 0f..2f)
    private val ignoreExplosions by boolValue("ignore_explosions", false)
    private val explosionThreshold by floatValue("explosion_threshold", 1.5f, 0.5f..5f)
    private val jumpReset by boolValue("jump_reset", false)
    private val showInfo by boolValue("show_info", false)

    private var onGround = true
    private var hurtAt = 0L
    private var infoShown = false
    private var lastInfoTime = 0L

    private class Held(val packet: SetEntityMotionPacket, val releaseAt: Long)

    private val held = ArrayList<Held>()

    override val suffix: String?
        get() = mode.name.lowercase().replaceFirstChar { it.uppercase() }

    override fun onDisabled() {
        super.onDisabled()
        releaseAll()
        clearInfo()
    }

    override fun onDisconnect(reason: String) {
        held.clear()
        hurtAt = 0L
    }

    private fun releaseAll() {
        if (isSessionCreated) held.forEach { session.clientBound(it.packet) }
        held.clear()
    }

    private fun clearInfo() {
        if (!infoShown) return
        infoShown = false
        ActionBarManager.removeModule("velocity")
        if (isSessionCreated) ActionBarManager.display(session)
    }

    // ---- packets -------------------------------------------------------------------------

    override fun beforePacketBound(interceptablePacket: InterceptablePacket) {
        if (!isEnabled || !isSessionCreated) return

        val packet = interceptablePacket.packet
        val me = session.localPlayer.runtimeEntityId

        when (packet) {
            is PlayerAuthInputPacket -> onInput(packet)
            is EntityEventPacket -> {
                if (packet.runtimeEntityId == me && packet.type == EntityEventType.HURT) {
                    hurtAt = System.currentTimeMillis()
                }
            }
            is SetEntityMotionPacket -> {
                if (packet.runtimeEntityId == me) onKnockback(packet, interceptablePacket)
            }
            else -> Unit
        }
    }

    private fun onInput(packet: PlayerAuthInputPacket) {
        val now = System.currentTimeMillis()
        onGround = packet.inputData.contains(PlayerAuthInputData.VERTICAL_COLLISION)

        // Release held knockbacks whose time has come.
        if (held.isNotEmpty()) {
            val due = held.filter { now >= it.releaseAt }
            if (due.isNotEmpty()) {
                held.removeAll(due.toSet())
                due.forEach { session.clientBound(it.packet) }
            }
        }

        // Jump reset: jump on the first ground tick after being hit.
        if (jumpReset && onGround && hurtAt != 0L) {
            if (now - hurtAt <= JUMP_RESET_WINDOW_MS) {
                packet.inputData.add(PlayerAuthInputData.JUMP_DOWN)
                packet.inputData.add(PlayerAuthInputData.JUMPING)
                packet.inputData.add(PlayerAuthInputData.START_JUMPING)
            }
            hurtAt = 0L
        }

        if (showInfo) updateInfo(now) else clearInfo()
    }

    private fun onKnockback(packet: SetEntityMotionPacket, interceptable: InterceptablePacket) {
        val motion = packet.motion ?: return
        val horizontal = sqrt(motion.x * motion.x + motion.z * motion.z)

        if (!conditionMet()) return
        if (horizontal < minStrength) return
        if (ignoreExplosions && horizontal > explosionThreshold) return
        if (chance < 100 && Random.nextInt(100) >= chance) return

        when (mode) {
            Mode.CANCEL -> interceptable.intercept()

            Mode.PERCENT -> packet.motion = scaled(motion, horizontalPercent, verticalPercent)

            Mode.REVERSE -> packet.motion = Vector3f.from(
                -motion.x * reverseStrength,
                motion.y * verticalPercent / 100f,
                -motion.z * reverseStrength
            )

            Mode.RANDOM -> {
                val low = minOf(randomMin, randomMax)
                val high = maxOf(randomMin, randomMax)
                val roll = if (high > low) Random.nextInt(low, high + 1) else low
                packet.motion = scaled(motion, roll, verticalPercent)
            }

            Mode.LIMIT -> {
                if (horizontal > maxSpeed && horizontal > 0f) {
                    val factor = maxSpeed / horizontal
                    packet.motion = Vector3f.from(motion.x * factor, motion.y, motion.z * factor)
                }
            }

            Mode.FIXED -> packet.motion = Vector3f.from(
                motion.x * horizontalPercent / 100f,
                fixedVertical,
                motion.z * horizontalPercent / 100f
            )

            Mode.DELAY -> {
                packet.motion = scaled(motion, horizontalPercent.coerceAtLeast(0), verticalPercent)
                interceptable.intercept()
                held.add(Held(packet, System.currentTimeMillis() + delayMs))
            }
        }
    }

    private fun scaled(motion: Vector3f, horizontal: Int, vertical: Int): Vector3f =
        Vector3f.from(
            motion.x * horizontal / 100f,
            motion.y * vertical / 100f,
            motion.z * horizontal / 100f
        )

    private fun conditionMet(): Boolean = when (condition) {
        Condition.ALWAYS -> true
        Condition.GROUND -> onGround
        Condition.AIR -> !onGround
    }

    private fun updateInfo(now: Long) {
        if (now - lastInfoTime < 500L) return
        lastInfoTime = now
        val text = when (mode) {
            Mode.CANCEL -> "§bVelocity: §fCancel"
            Mode.REVERSE -> "§bVelocity: §fReverse x$reverseStrength"
            Mode.LIMIT -> "§bVelocity: §fLimit $maxSpeed"
            Mode.FIXED -> "§bVelocity: §fH $horizontalPercent% | Y $fixedVertical"
            Mode.RANDOM -> "§bVelocity: §fH $randomMin-$randomMax% | V $verticalPercent%"
            Mode.DELAY -> "§bVelocity: §fDelay ${delayMs}ms"
            Mode.PERCENT -> "§bVelocity: §fH $horizontalPercent% | V $verticalPercent%"
        }
        infoShown = true
        ActionBarManager.updateModule("velocity", text)
        ActionBarManager.display(session)
    }

    companion object {
        private const val JUMP_RESET_WINDOW_MS = 250L
    }
}
