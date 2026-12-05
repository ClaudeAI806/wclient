package com.retrivedmods.wrelay.listener

import com.retrivedmods.wrelay.WRelaySession
import com.retrivedmods.wrelay.definition.Definitions
import com.retrivedmods.wrelay.definition.NbtBlockDefinitionRegistry
import org.cloudburstmc.protocol.bedrock.data.definitions.ItemDefinition
import org.cloudburstmc.protocol.bedrock.data.definitions.SimpleNamedDefinition
import org.cloudburstmc.protocol.bedrock.packet.BedrockPacket
import org.cloudburstmc.protocol.bedrock.packet.CameraPresetsPacket
import org.cloudburstmc.protocol.bedrock.packet.DisconnectPacket
import org.cloudburstmc.protocol.bedrock.packet.StartGamePacket
import org.cloudburstmc.protocol.bedrock.definition.NamedDefinition
import org.cloudburstmc.protocol.bedrock.definition.SimpleDefinitionRegistry

/**
 * StartGamePacket and CameraPresetsPacket are only ever sent server -> client, so they must be
 * read in beforeClientBound. (They used to be read in beforeServerBound, where they never fired -
 * which meant every item/block definition update below was dead code, and the relay always fell
 * back to the bundled, version-frozen nbt/block_palette.nbt. That mismatch is what produces
 * "Invalid Level!" on real servers whose block set does not match that frozen snapshot.)
 */
@Suppress("MemberVisibilityCanBePrivate")
class GamingPacketHandler(
    val wRelaySession: WRelaySession
) : WRelayPacketListener {

    override fun beforeClientBound(packet: BedrockPacket): Boolean {
        if (packet is DisconnectPacket) {
            println("Server sent disconnect: ${packet.kickMessage}")
        }

        if (packet is StartGamePacket) {
            try {
                println("Start game packet received, setting definitions")

                Definitions.itemDefinitions = SimpleDefinitionRegistry.builder<ItemDefinition>()
                    .addAll(packet.itemDefinitions)
                    .build()

                // The server's own block palette is authoritative for this session: it reflects
                // exactly the Minecraft version/add-ons that server runs, not whatever version we
                // happened to bundle at build time. Keep the bundled palette only as a fallback for
                // the rare server that sends an empty one.
                val liveBlockStates = packet.blockPalette
                if (liveBlockStates != null && liveBlockStates.isNotEmpty()) {
                    Definitions.blockDefinitions = NbtBlockDefinitionRegistry(liveBlockStates, false)
                    Definitions.blockDefinitionsHashed = NbtBlockDefinitionRegistry(liveBlockStates, true)
                    println("Loaded ${liveBlockStates.size} block states from the server's own StartGamePacket")
                } else {
                    println("Server sent no block palette, keeping the bundled fallback")
                }

                wRelaySession.client!!.peer.codecHelper.itemDefinitions = Definitions.itemDefinitions
                wRelaySession.server.peer.codecHelper.itemDefinitions = Definitions.itemDefinitions

                if (packet.isBlockNetworkIdsHashed) {
                    wRelaySession.client!!.peer.codecHelper.blockDefinitions = Definitions.blockDefinitionsHashed
                    wRelaySession.server.peer.codecHelper.blockDefinitions = Definitions.blockDefinitionsHashed
                } else {
                    wRelaySession.client!!.peer.codecHelper.blockDefinitions = Definitions.blockDefinitions
                    wRelaySession.server.peer.codecHelper.blockDefinitions = Definitions.blockDefinitions
                }
                println("Definitions set successfully")
            } catch (e: Exception) {
                println("Failed to set definitions: ${e.message}")
                e.printStackTrace()
            }
        }

        if (packet is CameraPresetsPacket) {
            try {
                println("Camera presets packet received")
                val cameraDefinitions =
                    SimpleDefinitionRegistry.builder<NamedDefinition>()
                        .addAll(List(packet.presets.size) {
                            SimpleNamedDefinition(packet.presets[it].identifier, it)
                        })
                        .build()

                wRelaySession.client!!.peer.codecHelper.cameraPresetDefinitions = cameraDefinitions
                wRelaySession.server.peer.codecHelper.cameraPresetDefinitions = cameraDefinitions
                println("Camera presets set successfully")
            } catch (e: Exception) {
                println("Failed to set camera presets: ${e.message}")
                e.printStackTrace()
            }
        }

        return false
    }

    override fun beforeServerBound(packet: BedrockPacket): Boolean {
        return false
    }

}
