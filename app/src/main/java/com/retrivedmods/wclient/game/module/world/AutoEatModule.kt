package com.retrivedmods.wclient.game.module.world

import com.retrivedmods.wclient.game.InterceptablePacket
import com.retrivedmods.wclient.game.Module
import com.retrivedmods.wclient.game.ModuleCategory
import com.retrivedmods.wclient.game.utils.constants.Attribute
import org.cloudburstmc.math.vector.Vector3f
import org.cloudburstmc.protocol.bedrock.data.inventory.ItemData
import org.cloudburstmc.protocol.bedrock.data.inventory.transaction.InventoryTransactionType
import org.cloudburstmc.protocol.bedrock.data.inventory.transaction.ItemUseTransaction
import org.cloudburstmc.protocol.bedrock.packet.InventoryTransactionPacket
import org.cloudburstmc.protocol.bedrock.packet.MobEquipmentPacket
import org.cloudburstmc.protocol.bedrock.packet.PlayerAuthInputPacket

/**
 * Auto Eat.
 *
 * Eats a food item from the hotbar when hunger or health drops below its threshold. Nothing is sent
 * to the chat, and no extra packets are sent beyond what eating needs (equip the food, use it, put
 * the old slot back). Note: the server still shows the eating animation to other players, because
 * the game itself reports it; this module does not hide that.
 */
class AutoEatModule : Module("auto_eat", ModuleCategory.World) {

    enum class FoodMode { FIRST, HIGHEST_NUTRITION, SPECIFIC }

    private val hungerThreshold by intValue("hunger_threshold", 14, 0..20)
    private val healthThreshold by floatValue("health_threshold", 10f, 1f..20f)
    private val foodMode by enumValue("food_mode", FoodMode.FIRST, FoodMode::class.java)
    private val specificFood by stringValue("specific_food", "minecraft:golden_apple", null)
    private val eatDelayMs by intValue("eat_delay_ms", 1700, 500..3000)
    private val restoreSlot by boolValue("restore_slot", true)

    private var eatingUntil = 0L
    private var originalSlot = -1
    private var eatingSlot = -1

    override val suffix: String?
        get() = foodMode.name.lowercase().replace('_', ' ')

    override fun onEnabled() {
        super.onEnabled()
        eatingUntil = 0L
        originalSlot = -1
        eatingSlot = -1
    }

    override fun onDisabled() {
        super.onDisabled()
        finishEating()
    }

    override fun onDisconnect(reason: String) {
        eatingUntil = 0L
        originalSlot = -1
        eatingSlot = -1
    }

    override fun beforePacketBound(interceptablePacket: InterceptablePacket) {
        if (!isEnabled || !isSessionCreated) return
        val packet = interceptablePacket.packet
        if (packet !is PlayerAuthInputPacket) return

        val now = System.currentTimeMillis()
        if (eatingSlot >= 0) {
            // Still eating: finish when the delay is over.
            if (now >= eatingUntil) finishEating()
            return
        }

        val player = session.localPlayer
        val hunger = player.attributes[Attribute.HUNGER]?.value ?: 20f
        val health = player.attributes[Attribute.HEALTH]?.value ?: 20f
        if (hunger >= hungerThreshold && health > healthThreshold) return

        val inv = player.inventory
        val slot = pickFood(inv.content.toList()) ?: return

        if (originalSlot < 0) originalSlot = inv.heldItemSlot
        eatingSlot = slot
        eatingUntil = now + eatDelayMs

        // Equip the food, then use it. Same packets the game sends when you hold right-click on food.
        session.serverBound(MobEquipmentPacket().apply {
            runtimeEntityId = player.runtimeEntityId
            item = inv.content[slot]
            inventorySlot = slot
            hotbarSlot = slot
            containerId = 0
        })
        session.serverBound(InventoryTransactionPacket().apply {
            transactionType = InventoryTransactionType.ITEM_USE
            actionType = 1 // USE_ITEM
            hotbarSlot = slot
            itemInHand = inv.content[slot]
            playerPosition = player.vec3Position
            headPosition = player.vec3Position
            clickPosition = Vector3f.ZERO
            triggerType = ItemUseTransaction.TriggerType.PLAYER_INPUT
            clientInteractPrediction = ItemUseTransaction.PredictedResult.SUCCESS
        })
    }

    /** Puts the old hotbar slot back and forgets the eating state. */
    private fun finishEating() {
        if (restoreSlot && isSessionCreated && originalSlot in 0..8) {
            val player = session.localPlayer
            session.serverBound(MobEquipmentPacket().apply {
                runtimeEntityId = player.runtimeEntityId
                item = player.inventory.content[originalSlot]
                inventorySlot = originalSlot
                hotbarSlot = originalSlot
                containerId = 0
            })
        }
        eatingSlot = -1
        originalSlot = -1
        eatingUntil = 0L
    }

    private fun isFood(item: ItemData): Boolean =
        !item.isNull && item.count > 0 && FOOD_IDS.any { item.toString().contains(it) }

    private fun pickFood(content: List<ItemData>): Int? {
        val hotbar = (0..8).filter { isFood(content[it]) }
        if (hotbar.isEmpty()) return null

        return when (foodMode) {
            FoodMode.FIRST -> hotbar.first()
            FoodMode.SPECIFIC -> hotbar.firstOrNull { content[it].toString().contains(specificFood) }
            FoodMode.HIGHEST_NUTRITION -> hotbar.maxByOrNull { NUTRITION[content[it].toString()] ?: 1 }
        }
    }

    companion object {
        private val FOOD_IDS = listOf(
            "apple", "bread", "carrot", "potato", "beef", "porkchop", "chicken", "mutton",
            "cod", "salmon", "cookie", "melon", "pumpkin_pie", "cake", "beetroot", "rabbit"
        )

        private val NUTRITION = mapOf(
            "golden_apple" to 9,
            "cooked_beef" to 8,
            "cooked_porkchop" to 8,
            "steak" to 8,
            "cooked_mutton" to 6,
            "bread" to 5,
            "cooked_chicken" to 6,
            "cooked_rabbit" to 5,
            "apple" to 4,
            "cooked_cod" to 5,
            "cooked_salmon" to 6,
            "baked_potato" to 5,
            "carrot" to 3,
            "cookie" to 2,
        )
    }
}
