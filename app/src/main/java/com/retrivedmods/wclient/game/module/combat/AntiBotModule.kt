package com.retrivedmods.wclient.game.module.combat

import com.retrivedmods.wclient.game.InterceptablePacket
import com.retrivedmods.wclient.game.Module
import com.retrivedmods.wclient.game.ModuleCategory
import com.retrivedmods.wclient.game.entity.LocalPlayer
import com.retrivedmods.wclient.game.entity.Player
import org.cloudburstmc.math.vector.Vector3f
import org.cloudburstmc.protocol.bedrock.packet.PlayerAuthInputPacket
import kotlin.math.abs

/**
 * AntiBot.
 *
 * Decides which "players" are fake (NPCs, holograms, anti-cheat bait, clones) so that KillAura,
 * Aimbot and the other combat modules leave them alone. The modules ask [AntiBotModule.check];
 * when this module is switched off nothing is treated as a bot.
 *
 * Checks (each can be switched on its own):
 *  Tab List       : a real player always has a player-list entry; no entry = bot.
 *  XUID           : no Xbox id (empty / "0") = bot. Turn this OFF on cracked / offline servers,
 *                   where every player has xuid 0.
 *  Empty Name     : blank name = bot.
 *  NPC Name       : names with colour codes (§) or line breaks are usually NPCs / holograms.
 *  Duplicate Name : if two entities use the same name, only the older one is kept as real.
 *  Spawn Grace    : treat an entity as a bot for the first N ms after it appears.
 *  Static Seconds : an entity that has not moved for N seconds is a bot (0 = off).
 */
class AntiBotModule : Module("anti_bot", ModuleCategory.Combat, defaultEnabled = true) {

    private val checkTabList by boolValue("tab_list", true)
    private val checkXuid by boolValue("xuid", true)
    private val checkEmptyName by boolValue("empty_name", true)
    private val checkNpcName by boolValue("npc_name", false)
    private val checkDuplicate by boolValue("duplicate_name", false)
    private val spawnGraceMs by intValue("spawn_grace_ms", 0, 0..3000)
    private val staticSeconds by intValue("static_seconds", 0, 0..120)

    private val firstSeen = HashMap<Long, Long>()
    private val lastPos = HashMap<Long, Vector3f>()
    private val lastMove = HashMap<Long, Long>()
    private val duplicateIds = HashSet<Long>()
    private var lastDuplicateScan = 0L

    init {
        instance = this
    }

    override fun onDisabled() {
        super.onDisabled()
        clear()
    }

    override fun onDisconnect(reason: String) {
        clear()
    }

    private fun clear() {
        firstSeen.clear()
        lastPos.clear()
        lastMove.clear()
        duplicateIds.clear()
    }

    // ---- tracking ------------------------------------------------------------------------

    override fun beforePacketBound(interceptablePacket: InterceptablePacket) {
        if (!isEnabled || !isSessionCreated) return
        if (interceptablePacket.packet !is PlayerAuthInputPacket) return

        val now = System.currentTimeMillis()
        val players = session.level.entityMap.values.filterIsInstance<Player>()

        for (p in players) {
            val id = p.runtimeEntityId
            firstSeen.putIfAbsent(id, now)

            val pos = Vector3f.from(p.posX, p.posY, p.posZ)
            val old = lastPos[id]
            if (old == null ||
                abs(pos.x - old.x) > 0.02f || abs(pos.y - old.y) > 0.02f || abs(pos.z - old.z) > 0.02f
            ) {
                lastMove[id] = now
                lastPos[id] = pos
            }
        }

        if (checkDuplicate && now - lastDuplicateScan >= 500L) {
            lastDuplicateScan = now
            scanDuplicates(players)
        }

        if (firstSeen.size > 512) {
            val alive = session.level.entityMap.keys
            firstSeen.keys.retainAll(alive)
            lastPos.keys.retainAll(alive)
            lastMove.keys.retainAll(alive)
        }
    }

    private fun scanDuplicates(players: List<Player>) {
        duplicateIds.clear()
        players
            .filter { it !is LocalPlayer && it.username.isNotBlank() }
            .groupBy { it.username }
            .values
            .filter { it.size > 1 }
            .forEach { group ->
                val oldest = group.minByOrNull { firstSeen[it.runtimeEntityId] ?: Long.MAX_VALUE }
                group.filter { it !== oldest }.forEach { duplicateIds.add(it.runtimeEntityId) }
            }
    }

    // ---- decision ------------------------------------------------------------------------

    fun isBot(player: Player): Boolean {
        if (player is LocalPlayer) return false

        val entry = session.level.playerMap[player.uuid]
        if (checkTabList && entry == null) return true

        val name = entry?.name?.toString() ?: player.username
        if (checkEmptyName && name.isBlank()) return true
        if (checkNpcName && (name.contains('§') || name.contains('\n'))) return true

        if (checkXuid) {
            val xuid = entry?.xuid ?: ""
            if (xuid.isEmpty() || xuid == "0") return true
        }

        val id = player.runtimeEntityId
        if (checkDuplicate && id in duplicateIds) return true

        val now = System.currentTimeMillis()
        if (spawnGraceMs > 0) {
            val seen = firstSeen[id]
            if (seen != null && now - seen < spawnGraceMs) return true
        }
        if (staticSeconds > 0) {
            val moved = lastMove[id]
            if (moved != null && now - moved > staticSeconds * 1000L) return true
        }
        return false
    }

    companion object {
        @Volatile
        private var instance: AntiBotModule? = null

        /** Used by the other modules. False when AntiBot is off, so nothing is filtered. */
        fun check(player: Player): Boolean {
            val m = instance ?: return false
            if (!m.isEnabled || !m.isSessionCreated) return false
            return m.isBot(player)
        }
    }
}
