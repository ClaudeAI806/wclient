package com.retrivedmods.wclient.game.module.combat

import com.retrivedmods.wclient.game.ActionBarManager
import com.retrivedmods.wclient.game.InterceptablePacket
import com.retrivedmods.wclient.game.Module
import com.retrivedmods.wclient.game.ModuleCategory
import com.retrivedmods.wclient.game.entity.Entity
import com.retrivedmods.wclient.game.entity.LocalPlayer
import com.retrivedmods.wclient.game.entity.Player
import com.retrivedmods.wclient.game.friend.FriendManager
import org.cloudburstmc.math.vector.Vector3f
import org.cloudburstmc.protocol.bedrock.data.LevelEvent
import org.cloudburstmc.protocol.bedrock.data.entity.EntityEventType
import org.cloudburstmc.protocol.bedrock.data.entity.EntityFlag
import org.cloudburstmc.protocol.bedrock.data.inventory.ItemData
import org.cloudburstmc.protocol.bedrock.data.inventory.transaction.InventoryTransactionType
import org.cloudburstmc.protocol.bedrock.data.inventory.transaction.ItemUseTransaction
import org.cloudburstmc.protocol.bedrock.packet.ChangeDimensionPacket
import org.cloudburstmc.protocol.bedrock.packet.EntityEventPacket
import org.cloudburstmc.protocol.bedrock.packet.InventoryTransactionPacket
import org.cloudburstmc.protocol.bedrock.packet.LevelEventPacket
import org.cloudburstmc.protocol.bedrock.packet.MobEquipmentPacket
import org.cloudburstmc.protocol.bedrock.packet.MovePlayerPacket
import org.cloudburstmc.protocol.bedrock.packet.PlayerAuthInputPacket
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * Aura ("KillAura") with the full option list of the Solstice 26.60 Aura.
 *
 * The option names / modes come from that client. The behaviour is our own implementation for the
 * relay, so a few options can only be approximated, see the notes per option.
 *
 * TARGETING
 *  mode                 SINGLE one target, MULTI every target in range, SYNCED one target per hit,
 *                       going through the targets in turn.
 *  switch_mode          FULL = nearest target every tick, TIMED = keep a target for 600 ms.
 *  range / dynamic_range + dynamic_value    range, and the range used while you stand still.
 *  dynamic_switch_range + switch_range      range used when picking a new target.
 *  fist_friends         also hit friends.
 *  hurt_threshold, randomize_hurt_threshold, hurt_time_range
 *                       ticks to wait after the target got hurt (+- range when randomized).
 *
 * TIMING
 *  attack_mode          EARLIEST as soon as the timer allows; SYNCHED only when the rotation sent on
 *                       this tick points at the target; SMART = SYNCHED + wait out the hurt animation.
 *  click_mode           STAGNANT exact interval, TIMED interval with +-15 % jitter.
 *  aps, randomize_aps, aps_min, aps_max, aps_range
 *                       attacks per second. Randomized: aps_min..aps_max, or aps +- aps_range if > 0.
 *  swing, swing_delay, swing_delay_value
 *
 * ROTATION
 *  rotation             NONE / NORMAL every tick / FLICK attack tick only / SPOOF attack tick only and
 *                       head yaw untouched.
 *  rotate_mode          SIMPLE snap, DIVINITY smooth turn with a little wobble.
 *  aim_at, head_yaw, raycast, bypass_mode
 *                       bypass_mode is the crash protection: NONE = only the always-on try/catch,
 *                       RAYCAST = also only hit when the view ray crosses the target and skip
 *                       invalid numbers, FLAREONV2 = RAYCAST + a cap on packets per second so a
 *                       burst of hits (MULTI, interact, fire sword) can never flood the connection.
 *                       The always-on part: the whole tick runs inside a try/catch, the entity list
 *                       is copied before it is read (the network thread changes it while we read),
 *                       and rotations are checked to be real numbers before they are sent.
 *
 * ITEMS
 *  interact             sends an interact before every hit.
 *  hotbar_only          no hits with an empty hand.
 *  auto_fire_sword      equips a hotbar item with "fire" in its id for the hit (silent switch).
 *  fire_sword_spoof     only claims the fire sword in the hit packet, no real switch.
 *  avoid_fire_protection  does not use the fire sword on a target that is already burning.
 *  throw_projectiles, throw_delay   snowballs / eggs at targets outside the melee range.
 *  auto_bow, charge_duration, predict   bow shots at far targets, predict leads the target.
 *
 * VISUALS (particles sent to your client)
 *  visuals, visual_mode, anim_mode, switch_animation, spin, up_down_speed,
 *  spheres_amount, spheres_size, spheres_min_size, spheres_size_multiplier, spheres_radius.
 *
 * MISC
 *  strafe, auto_disable, debug.
 *
 * Accepted but without an effect here: attack_through_walls (relay has no world data),
 * third_person, only_on_attack (camera is controlled by the game), use_theme_color.
 */
class KillauraModule : Module("killaura", ModuleCategory.Combat) {

    enum class AuraMode { SINGLE, MULTI, SYNCED }
    enum class AttackMode { EARLIEST, SYNCHED, SMART }
    enum class SwitchMode { FULL, TIMED }
    enum class ClickMode { STAGNANT, TIMED }
    enum class RotationMode { NONE, NORMAL, FLICK, SPOOF }
    enum class RotateMode { SIMPLE, DIVINITY }
    enum class AimAt { CENTER, FEET }
    enum class BypassMode { NONE, RAYCAST, FLAREONV2 }
    enum class VisualMode { CIRCLE, BALLS, CARTOONY }
    enum class AnimMode { CONSTANT, WAVE }
    enum class SwitchAnimation { LERP, SNAP, BOTH }

    // ---- targeting
    private val auraMode by enumValue("mode", AuraMode.SINGLE, AuraMode::class.java)
    private val switchMode by enumValue("switch_mode", SwitchMode.FULL, SwitchMode::class.java)
    private val fistFriends by boolValue("fist_friends", false)
    private val rangeValue by floatValue("range", 4f, 1f..10f)
    private val dynamicRange by boolValue("dynamic_range", false)
    private val dynamicValue by floatValue("dynamic_value", 3f, 1f..10f)
    private val dynamicSwitchRange by boolValue("dynamic_switch_range", false)
    private val switchRange by floatValue("switch_range", 5f, 1f..10f)
    private val hurtThreshold by intValue("hurt_threshold", 0, 0..20)
    private val randomizeHurtThreshold by boolValue("randomize_hurt_threshold", false)
    private val hurtTimeRange by intValue("hurt_time_range", 2, 0..10)

    // ---- timing
    private val attackMode by enumValue("attack_mode", AttackMode.EARLIEST, AttackMode::class.java)
    private val clickMode by enumValue("click_mode", ClickMode.STAGNANT, ClickMode::class.java)
    private val apsValue by intValue("aps", 10, 1..40)
    private val randomizeAps by boolValue("randomize_aps", true)
    private val apsMin by intValue("aps_min", 8, 1..40)
    private val apsMax by intValue("aps_max", 12, 1..40)
    private val apsRange by intValue("aps_range", 0, 0..10)
    private val swing by boolValue("swing", true)
    private val swingDelay by boolValue("swing_delay", false)
    private val swingDelayValue by floatValue("swing_delay_value", 0.2f, 0f..1f)

    // ---- rotation
    private val rotationMode by enumValue("rotation", RotationMode.NORMAL, RotationMode::class.java)
    private val rotateMode by enumValue("rotate_mode", RotateMode.SIMPLE, RotateMode::class.java)
    private val aimAt by enumValue("aim_at", AimAt.CENTER, AimAt::class.java)
    private val headYaw by boolValue("head_yaw", false)
    private val raycast by boolValue("raycast", false)
    private val bypassMode by enumValue("bypass_mode", BypassMode.RAYCAST, BypassMode::class.java)

    // ---- items
    private val interact by boolValue("interact", false)
    private val hotbarOnly by boolValue("hotbar_only", false)
    private val autoFireSword by boolValue("auto_fire_sword", false)
    private val fireSwordSpoof by boolValue("fire_sword_spoof", false)
    private val avoidFireProtection by boolValue("avoid_fire_protection", false)
    private val throwProjectiles by boolValue("throw_projectiles", false)
    private val throwDelay by intValue("throw_delay", 10, 1..40)
    private val autoBow by boolValue("auto_bow", false)
    private val chargeDuration by intValue("charge_duration", 20, 1..30)
    private val predict by boolValue("predict", true)

    // ---- visuals
    private val visuals by boolValue("visuals", false)
    private val visualMode by enumValue("visual_mode", VisualMode.CIRCLE, VisualMode::class.java)
    private val animMode by enumValue("anim_mode", AnimMode.CONSTANT, AnimMode::class.java)
    private val switchAnimation by enumValue("switch_animation", SwitchAnimation.LERP, SwitchAnimation::class.java)
    private val spin by boolValue("spin", true)
    private val upDownSpeed by floatValue("up_down_speed", 2f, 0f..10f)
    private val spheresAmount by intValue("spheres_amount", 8, 1..24)
    private val spheresSize by floatValue("spheres_size", 0.5f, 0.1f..2f)
    private val spheresMinSize by floatValue("spheres_min_size", 0.2f, 0.05f..1f)
    private val spheresSizeMultiplier by floatValue("spheres_size_multiplier", 1f, 0.5f..3f)
    private val spheresRadius by floatValue("spheres_radius", 1.2f, 0.3f..3f)
    private val useThemeColor by boolValue("use_theme_color", false)

    // ---- misc
    private val strafe by boolValue("strafe", false)
    private val autoDisable by boolValue("auto_disable", false)
    private val debug by boolValue("debug", false)
    private val attackThroughWalls by boolValue("attack_through_walls", true)
    private val thirdPerson by boolValue("third_person", false)
    private val onlyOnAttack by boolValue("only_on_attack", false)

    // ---- state
    private var lastAttackTime = 0L
    private var nextDelay = 100L
    private var lastSwingTime = 0L
    private var lastPickTime = 0L
    private var currentTargetId = -1L
    private var roundRobin = 0
    private var lastDebugTime = 0L
    private var debugShown = false
    private var aimPitch = 0f
    private var aimYaw = 0f
    private var aimInit = false
    private var strafeAngle = 0f
    private var serverSlot = -1
    private var bowCharging = false
    private var bowStart = 0L
    private var bowSlotUsed = -1
    private var lastThrow = 0L
    private var lastVisualTime = 0L
    private var budgetWindowStart = 0L
    private var budgetUsed = 0
    private var reportedCrash = false
    private var spinAngle = 0f
    private var visualCenter: Vector3f? = null
    private val hurtTimes = HashMap<Long, Long>()
    private val lastPos = HashMap<Long, Vector3f>()
    private val velocity = HashMap<Long, Vector3f>()

    override val suffix: String?
        get() = auraMode.name.lowercase().replaceFirstChar { it.uppercase() }

    override fun onEnabled() {
        super.onEnabled()
        reset()
        if (isSessionCreated) serverSlot = session.localPlayer.inventory.heldItemSlot
    }

    override fun onDisabled() {
        super.onDisabled()
        abortBow()
        reset()
        clearDebug()
    }

    override fun onDisconnect(reason: String) {
        reset()
    }

    private fun reset() {
        lastAttackTime = 0L
        lastPickTime = 0L
        currentTargetId = -1L
        roundRobin = 0
        aimInit = false
        bowCharging = false
        visualCenter = null
        hurtTimes.clear()
        lastPos.clear()
        velocity.clear()
    }

    private fun clearDebug() {
        if (!debugShown) return
        debugShown = false
        ActionBarManager.removeModule("killaura")
        if (isSessionCreated) ActionBarManager.display(session)
    }

    // ---- packets -------------------------------------------------------------------------

    override fun beforePacketBound(interceptablePacket: InterceptablePacket) {
        if (!isEnabled || !isSessionCreated) return

        when (val packet = interceptablePacket.packet) {
            is EntityEventPacket -> trackHurt(packet)
            is ChangeDimensionPacket -> if (autoDisable) isEnabled = false
            is PlayerAuthInputPacket -> {
                try {
                    onTick(packet)
                } catch (t: Throwable) {
                    // Never let the aura take the whole connection down.
                    if (!reportedCrash) {
                        reportedCrash = true
                        println("KillAura error (ignored): $t")
                    }
                }
            }
            else -> Unit
        }
    }

    /** Copy of the entity list: the network thread adds / removes entities while we read. */
    private fun entities(): List<Entity> {
        repeat(3) {
            try {
                return ArrayList(session.level.entityMap.values)
            } catch (e: ConcurrentModificationException) {
                // try again
            }
        }
        return emptyList()
    }

    private fun Float.valid() = !isNaN() && !isInfinite()

    private fun Entity.hasValidPosition() = posX.valid() && posY.valid() && posZ.valid()

    /** FLAREONV2 only: allow at most [PACKETS_PER_SECOND] packets from this module per second. */
    private fun budgetAllows(packets: Int, now: Long): Boolean {
        if (bypassMode != BypassMode.FLAREONV2) return true
        if (now - budgetWindowStart >= 1000L) {
            budgetWindowStart = now
            budgetUsed = 0
        }
        if (budgetUsed + packets > PACKETS_PER_SECOND) return false
        budgetUsed += packets
        return true
    }

    private fun trackHurt(packet: EntityEventPacket) {
        if (packet.type != EntityEventType.HURT) return
        val now = System.currentTimeMillis()
        hurtTimes[packet.runtimeEntityId] = now
        if (hurtTimes.size > 256) hurtTimes.entries.removeAll { now - it.value > 5000L }
    }

    private fun onTick(packet: PlayerAuthInputPacket) {
        val now = System.currentTimeMillis()
        val me = session.localPlayer

        trackVelocities()

        val delta = packet.delta
        val standingStill = delta == null || (abs(delta.x) < 0.01f && abs(delta.z) < 0.01f)
        val range = if (dynamicRange && standingStill) dynamicValue else rangeValue

        val targets = pickTargets(range, now)
        if (targets.isEmpty()) {
            aimInit = false
            visualCenter = null
            if (!rangedTick(packet, range, now)) clearDebug()
            return
        }
        abortBow()
        val primary = targets.first()

        if (visuals) renderVisuals(primary, now)
        if (debug) updateDebug(primary, now)

        val attackReady = now - lastAttackTime >= nextDelay

        // Rotation: NORMAL turns every tick, the others only on the tick we attack.
        val aim = if (rotationMode == RotationMode.NONE) null else computeAim(primary)
        val writeRotation = aim != null && (rotationMode == RotationMode.NORMAL || attackReady)
        if (writeRotation && aim != null && aim.first.valid() && aim.second.valid()) {
            val real = packet.rotation
            val desync = headYaw || rotationMode == RotationMode.SPOOF
            val head = if (desync && real != null) real.y else aim.second
            packet.rotation = Vector3f.from(aim.first, aim.second, head)
        }
        if (!attackReady) return

        if (hotbarOnly && me.inventory.hand.isNull) return

        val sent = if (writeRotation) aim else null
        val viewPitch = sent?.first ?: packet.rotation?.x ?: me.rotationPitch
        val viewYaw = sent?.second ?: packet.rotation?.y ?: me.rotationYaw

        var hits = targets
        if (attackMode != AttackMode.EARLIEST) {
            hits = hits.filter { angleOff(it, viewPitch, viewYaw) <= SYNC_TOLERANCE }
        }
        if (raycast || bypassMode != BypassMode.NONE) {
            hits = hits.filter { rayHits(it, viewPitch, viewYaw, range) }
        }
        if (hits.isEmpty()) return
        // A hit is about 2 to 6 packets (swing, interact, equip, attack, restore).
        if (!budgetAllows(6 * (if (auraMode == AuraMode.MULTI) min(hits.size, MAX_MULTI) else 1), now)) return

        val toAttack = when (auraMode) {
            AuraMode.SINGLE -> listOf(hits.first())
            AuraMode.MULTI -> hits.take(MAX_MULTI)
            AuraMode.SYNCED -> listOf(hits[roundRobin++ % hits.size])
        }

        val doSwing = swing && (!swingDelay || now - lastSwingTime >= swingDelayValue * 1000f)
        for ((index, target) in toAttack.withIndex()) {
            hit(target, doSwing && index == 0)
            if (strafe) strafeAround(target)
        }
        if (doSwing) lastSwingTime = now

        lastAttackTime = now
        nextDelay = nextInterval()
    }

    // ---- timing --------------------------------------------------------------------------

    private fun nextInterval(): Long {
        val aps = if (!randomizeAps) {
            apsValue
        } else if (apsRange > 0) {
            Random.nextInt((apsValue - apsRange).coerceAtLeast(1), apsValue + apsRange + 1)
        } else {
            val low = min(apsMin, apsMax).coerceAtLeast(1)
            val high = max(apsMin, apsMax).coerceAtLeast(low)
            Random.nextInt(low, high + 1)
        }
        val base = 1000L / aps.coerceAtLeast(1)
        return if (clickMode == ClickMode.TIMED) {
            (base * (0.85f + Random.nextFloat() * 0.3f)).toLong()
        } else {
            base
        }
    }

    // ---- attacking -----------------------------------------------------------------------

    private fun hit(target: Entity, doSwing: Boolean) {
        val me = session.localPlayer
        val inv = me.inventory

        // Which item does the hit claim to use?
        var slot = inv.heldItemSlot
        var item: ItemData = inv.hand
        var switched = false

        if (autoFireSword || fireSwordSpoof) {
            val fireSlot = findHotbar { it.contains("fire") && !it.contains("charge") && !it.contains("firework") }
            val burning = target.metadata.flags.contains(EntityFlag.ON_FIRE)
            if (fireSlot != null && !(avoidFireProtection && burning)) {
                slot = fireSlot
                item = inv.content[fireSlot]
                if (autoFireSword) {
                    equip(fireSlot)
                    switched = true
                }
            }
        }

        if (doSwing) me.swing()

        if (interact) sendEntityTransaction(target, 0, slot, item, Vector3f.ZERO)

        sendEntityTransaction(target, 1, slot, item, Vector3f.ZERO)

        if (switched) restoreSlot()
    }

    private fun sendEntityTransaction(target: Entity, action: Int, slot: Int, item: ItemData, click: Vector3f) {
        val me = session.localPlayer
        session.serverBound(InventoryTransactionPacket().apply {
            transactionType = InventoryTransactionType.ITEM_USE_ON_ENTITY
            actionType = action // 0 = interact, 1 = attack
            runtimeEntityId = target.runtimeEntityId
            hotbarSlot = slot
            itemInHand = item
            playerPosition = me.vec3Position
            clickPosition = click
        })
    }

    // ---- targeting -----------------------------------------------------------------------

    private fun pickTargets(range: Float, now: Long): List<Entity> {
        val me = session.localPlayer

        val inRange = entities()
            .filter { it.isTarget() }
            .filter { it.distance(me) <= range }
            .filter { !hurtBlocked(it, now) }
            .sortedBy { it.distance(me) }
        if (inRange.isEmpty()) return emptyList()
        if (auraMode != AuraMode.SINGLE) return inRange

        val keep = switchMode == SwitchMode.TIMED && now - lastPickTime < TIMED_SWITCH_MS
        if (keep) {
            inRange.firstOrNull { it.runtimeEntityId == currentTargetId }?.let { return listOf(it) }
        }

        val pickRange = if (dynamicSwitchRange) switchRange else range
        val fresh = entities()
            .filter { it.isTarget() }
            .filter { it.distance(me) <= pickRange }
            .filter { !hurtBlocked(it, now) }
            .minByOrNull { it.distance(me) } ?: return emptyList()

        if (fresh.runtimeEntityId != currentTargetId) {
            currentTargetId = fresh.runtimeEntityId
            lastPickTime = now
        } else if (switchMode == SwitchMode.FULL) {
            lastPickTime = now
        }
        return listOf(fresh)
    }

    private fun Entity.isTarget(): Boolean = when (this) {
        is LocalPlayer -> false
        else -> if (!hasValidPosition()) false else isTargetType()
    }

    private fun Entity.isTargetType(): Boolean = when (this) {
        is LocalPlayer -> false
        is Player -> (fistFriends || !FriendManager.isFriend(uuid)) && !AntiBotModule.check(this)
        else -> false
    }

    private fun hurtBlocked(entity: Entity, now: Long): Boolean {
        var ticks = hurtThreshold
        if (attackMode == AttackMode.SMART && ticks == 0) ticks = SMART_HURT_TICKS
        if (ticks == 0) return false
        if (randomizeHurtThreshold) {
            ticks = (ticks + Random.nextInt(-hurtTimeRange, hurtTimeRange + 1)).coerceAtLeast(0)
        }
        val hurtAt = hurtTimes[entity.runtimeEntityId] ?: return false
        return now - hurtAt < ticks * 50L
    }

    // ---- bow and projectiles -------------------------------------------------------------

    /** Handles far targets. Returns true when it did something this tick. */
    private fun rangedTick(packet: PlayerAuthInputPacket, meleeRange: Float, now: Long): Boolean {
        if (!autoBow && !throwProjectiles) {
            abortBow()
            return false
        }
        val me = session.localPlayer
        val far = entities()
            .filter { it.isTarget() }
            .filter { val d = it.distance(me); d > meleeRange && d <= RANGED_MAX }
            .minByOrNull { it.distance(me) }
        if (far == null) {
            abortBow()
            return false
        }
        if (debug) updateDebug(far, now)
        if (visuals) renderVisuals(far, now)

        if (autoBow) {
            val bowSlot = if (bowCharging) bowSlotUsed else findHotbar { it == "minecraft:bow" }
            if (bowSlot != null) {
                val aim = rangedAim(far, true)
                packet.rotation = Vector3f.from(aim.first, aim.second, aim.second)

                if (!bowCharging) {
                    equip(bowSlot)
                    useItem(bowSlot)
                    bowCharging = true
                    bowStart = now
                    bowSlotUsed = bowSlot
                } else if (now - bowStart >= chargeDuration * 50L) {
                    releaseBow(bowSlot)
                    bowCharging = false
                    restoreSlot()
                    lastThrow = now
                }
                return true
            }
        }

        if (throwProjectiles && now - lastThrow >= throwDelay * 50L) {
            val slot = findHotbar { it.endsWith("snowball") || it.endsWith(":egg") }
            if (slot != null) {
                val aim = rangedAim(far, false)
                packet.rotation = Vector3f.from(aim.first, aim.second, aim.second)
                equip(slot)
                useItem(slot)
                restoreSlot()
                lastThrow = now
                return true
            }
        }
        return false
    }

    private fun abortBow() {
        if (!bowCharging) return
        bowCharging = false
        if (isSessionCreated) restoreSlot()
    }

    private fun useItem(slot: Int) {
        val me = session.localPlayer
        session.serverBound(InventoryTransactionPacket().apply {
            transactionType = InventoryTransactionType.ITEM_USE
            actionType = 1 // use item (click air)
            hotbarSlot = slot
            itemInHand = me.inventory.content[slot]
            playerPosition = me.vec3Position
            headPosition = me.vec3Position
            clickPosition = Vector3f.ZERO
            triggerType = ItemUseTransaction.TriggerType.PLAYER_INPUT
            clientInteractPrediction = ItemUseTransaction.PredictedResult.SUCCESS
        })
    }

    private fun releaseBow(slot: Int) {
        val me = session.localPlayer
        session.serverBound(InventoryTransactionPacket().apply {
            transactionType = InventoryTransactionType.ITEM_RELEASE
            actionType = 0 // release
            hotbarSlot = slot
            itemInHand = me.inventory.content[slot]
            headPosition = me.vec3Position
        })
    }

    /** Aim for arrows / thrown items: optional lead for the target's movement and arrow drop. */
    private fun rangedAim(target: Entity, bow: Boolean): Pair<Float, Float> {
        val origin = session.localPlayer.vec3Position
        val base = aimPoint(target)
        val dist = target.distance(session.localPlayer)
        var x = base.x
        var y = base.y
        var z = base.z

        if (bow && predict) {
            val ticks = dist / ARROW_SPEED
            velocity[target.runtimeEntityId]?.let {
                x += it.x * ticks
                z += it.z * ticks
            }
            y += 0.5f * ARROW_GRAVITY * ticks * ticks
        }
        return anglesBetween(origin, Vector3f.from(x, y, z))
    }

    private fun trackVelocities() {
        for (e in entities()) {
            val now = Vector3f.from(e.posX, e.posY, e.posZ)
            val old = lastPos[e.runtimeEntityId]
            if (old != null) {
                val v = now.sub(old)
                velocity[e.runtimeEntityId] =
                    if (abs(v.x) < 3f && abs(v.z) < 3f && abs(v.y) < 3f) v else Vector3f.ZERO
            }
            lastPos[e.runtimeEntityId] = now
        }
        if (lastPos.size > 512) {
            val alive = session.level.entityMap.keys
            lastPos.keys.retainAll(alive)
            velocity.keys.retainAll(alive)
        }
    }

    // ---- hotbar --------------------------------------------------------------------------

    private fun identifier(item: ItemData): String =
        if (item.isNull || item.count <= 0) "" else item.definition?.identifier()?.lowercase() ?: ""

    private fun findHotbar(match: (String) -> Boolean): Int? {
        val inv = session.localPlayer.inventory
        return (0..8).firstOrNull { val id = identifier(inv.content[it]); id.isNotEmpty() && match(id) }
    }

    private fun equip(slot: Int) {
        if (slot == serverSlot) return
        val me = session.localPlayer
        session.serverBound(MobEquipmentPacket().apply {
            runtimeEntityId = me.runtimeEntityId
            item = me.inventory.content[slot]
            inventorySlot = slot
            hotbarSlot = slot
            containerId = 0
        })
        serverSlot = slot
    }

    private fun restoreSlot() {
        val held = session.localPlayer.inventory.heldItemSlot
        if (held in 0..8) {
            if (held != serverSlot) equip(held)
        }
    }

    // ---- aiming --------------------------------------------------------------------------

    private fun computeAim(entity: Entity): Pair<Float, Float> {
        val full = anglesBetween(session.localPlayer.vec3Position, aimPoint(entity))
        if (rotateMode == RotateMode.SIMPLE) {
            aimPitch = full.first
            aimYaw = full.second
            aimInit = true
            return full
        }
        if (!aimInit) {
            aimPitch = session.localPlayer.rotationPitch
            aimYaw = session.localPlayer.rotationYaw
            aimInit = true
        }
        // DIVINITY: smooth turn with a little random wobble.
        val jitterYaw = Random.nextFloat() * 3f - 1.5f
        val jitterPitch = Random.nextFloat() * 2f - 1f
        aimYaw += wrapDegrees(full.second - aimYaw) * 0.55f + jitterYaw * 0.3f
        aimPitch += (full.first - aimPitch) * 0.55f + jitterPitch * 0.3f
        aimPitch = aimPitch.coerceIn(-90f, 90f)
        return aimPitch to aimYaw
    }

    /** Player positions are eye level, other entities are feet level. */
    private fun aimPoint(entity: Entity): Vector3f {
        val player = entity is Player
        val y = when (aimAt) {
            AimAt.CENTER -> if (player) entity.posY - 0.6f else entity.posY + 0.8f
            AimAt.FEET -> if (player) entity.posY - 1.5f else entity.posY + 0.1f
        }
        return Vector3f.from(entity.posX, y, entity.posZ)
    }

    private fun anglesBetween(origin: Vector3f, point: Vector3f): Pair<Float, Float> {
        val dx = point.x - origin.x
        val dy = point.y - origin.y
        val dz = point.z - origin.z
        val horizontal = sqrt(dx * dx + dz * dz)
        val yaw = Math.toDegrees(atan2(-dx.toDouble(), dz.toDouble())).toFloat()
        val pitch = -Math.toDegrees(atan2(dy.toDouble(), horizontal.toDouble())).toFloat()
        return pitch to yaw
    }

    private fun angleOff(entity: Entity, pitch: Float, yaw: Float): Float {
        val want = anglesBetween(session.localPlayer.vec3Position, aimPoint(entity))
        val dy = wrapDegrees(want.second - yaw)
        val dp = want.first - pitch
        return sqrt(dy * dy + dp * dp)
    }

    private fun wrapDegrees(value: Float): Float {
        var d = value % 360f
        if (d >= 180f) d -= 360f
        if (d < -180f) d += 360f
        return d
    }

    /** View ray (eye + look direction) against the target hitbox, slab method. */
    private fun rayHits(entity: Entity, pitchDeg: Float, yawDeg: Float, range: Float): Boolean {
        val origin = session.localPlayer.vec3Position
        val yaw = Math.toRadians(yawDeg.toDouble())
        val pitch = Math.toRadians(pitchDeg.toDouble())
        val dx = (-sin(yaw) * cos(pitch)).toFloat()
        val dy = (-sin(pitch)).toFloat()
        val dz = (cos(yaw) * cos(pitch)).toFloat()

        val player = entity is Player
        val halfW = (if (player) 0.3f else 0.4f) + RAY_EXPAND
        val height = if (player) 1.8f else 1.6f
        val baseY = if (player) entity.posY - 1.62f else entity.posY

        var tMin = 0f
        var tMax = range + 1f
        fun slab(o: Float, d: Float, lo: Float, hi: Float): Boolean {
            if (abs(d) < 1e-6f) return o in lo..hi
            val t1 = (lo - o) / d
            val t2 = (hi - o) / d
            tMin = max(tMin, min(t1, t2))
            tMax = min(tMax, max(t1, t2))
            return tMin <= tMax
        }
        return slab(origin.x, dx, entity.posX - halfW, entity.posX + halfW) &&
                slab(origin.y, dy, baseY - RAY_EXPAND, baseY + height + RAY_EXPAND) &&
                slab(origin.z, dz, entity.posZ - halfW, entity.posZ + halfW)
    }

    // ---- visuals -------------------------------------------------------------------------

    /** Ring / sphere of particles around the target, sent to your own client only. */
    private fun renderVisuals(target: Entity, now: Long) {
        if (now - lastVisualTime < 50L) return
        lastVisualTime = now

        val feetY = if (target is Player) target.posY - 1.62f else target.posY
        val goal = Vector3f.from(target.posX, feetY, target.posZ)
        val old = visualCenter
        val center = when {
            old == null -> goal
            switchAnimation == SwitchAnimation.SNAP -> goal
            switchAnimation == SwitchAnimation.BOTH && old.sub(goal).length() > 3f -> goal
            else -> old.add(goal.sub(old).mul(0.35f))
        }
        visualCenter = center

        if (spin) spinAngle = (spinAngle + 9f) % 360f
        val t = now / 1000f
        val wave = if (animMode == AnimMode.WAVE) (sin(t * upDownSpeed) + 1f) / 2f else 0.5f
        val size = spheresMinSize + (spheresSize * spheresSizeMultiplier - spheresMinSize) * wave
        val baseHeight = if (animMode == AnimMode.WAVE) 0.2f + wave * 1.5f else 0.9f

        val event = when (visualMode) {
            VisualMode.CIRCLE -> LevelEvent.PARTICLE_BUBBLES
            VisualMode.BALLS -> LevelEvent.PARTICLE_FIZZ_EFFECT
            VisualMode.CARTOONY -> LevelEvent.PARTICLE_EYE_OF_ENDER_DEATH
        }

        for (i in 0 until spheresAmount) {
            val angle = Math.toRadians((spinAngle + i * 360f / spheresAmount).toDouble())
            val x = (cos(angle) * spheresRadius).toFloat()
            val z = (sin(angle) * spheresRadius).toFloat()
            val y = when (visualMode) {
                VisualMode.CIRCLE -> baseHeight
                VisualMode.BALLS -> baseHeight + ((i % 3) - 1) * 0.4f
                VisualMode.CARTOONY -> if (i % 2 == 0) baseHeight else 1.8f - baseHeight
            }
            session.clientBound(LevelEventPacket().apply {
                type = event
                position = center.add(x, y, z)
                data = (size * 1000f).toInt()
            })
        }
    }

    // ---- extras --------------------------------------------------------------------------

    private fun strafeAround(entity: Entity) {
        strafeAngle += STRAFE_SPEED
        if (strafeAngle >= 360f) strafeAngle -= 360f
        val pos = entity.vec3Position
        val x = STRAFE_RADIUS * cos(strafeAngle)
        val z = STRAFE_RADIUS * sin(strafeAngle)

        session.clientBound(
            MovePlayerPacket().apply {
                runtimeEntityId = session.localPlayer.runtimeEntityId
                position = pos.add(x.toFloat(), 0f, z.toFloat())
                rotation = Vector3f.ZERO
                mode = MovePlayerPacket.Mode.NORMAL
                setOnGround(true)
                tick = session.localPlayer.tickExists
            }
        )
    }

    private fun updateDebug(target: Entity, now: Long) {
        if (now - lastDebugTime < 250L) return
        lastDebugTime = now
        val name = (target as? Player)?.username ?: "entity"
        val dist = target.distance(session.localPlayer)
        val hurtAgo = hurtTimes[target.runtimeEntityId]?.let { (now - it) / 50L }
        val text = buildString {
            append("§cAura §7| §f").append(name)
            append(" §7| §f").append(String.format("%.1f", dist)).append("m")
            if (hurtAgo != null && hurtAgo < 40) append(" §7| §fhurt ").append(hurtAgo).append("t")
            if (bowCharging) append(" §7| §fbow")
        }
        debugShown = true
        ActionBarManager.updateModule("killaura", text)
        ActionBarManager.display(session)
    }

    companion object {
        private const val MAX_MULTI = 8
        private const val PACKETS_PER_SECOND = 90
        private const val TIMED_SWITCH_MS = 600L
        private const val SMART_HURT_TICKS = 8
        private const val SYNC_TOLERANCE = 8f
        private const val RAY_EXPAND = 0.15f
        private const val STRAFE_SPEED = 2.5f
        private const val STRAFE_RADIUS = 2.5f
        private const val RANGED_MAX = 30f
        private const val ARROW_SPEED = 3f
        private const val ARROW_GRAVITY = 0.05f
    }
}
