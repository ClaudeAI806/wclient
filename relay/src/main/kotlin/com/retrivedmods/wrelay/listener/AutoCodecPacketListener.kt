package com.retrivedmods.wrelay.listener

import com.retrivedmods.wrelay.WRelaySession
import com.retrivedmods.wrelay.codec.CodecRegistry
import com.retrivedmods.wrelay.codec.VersionDetector
import com.retrivedmods.wrelay.definition.Definitions
import org.cloudburstmc.protocol.bedrock.codec.BedrockCodec
import org.cloudburstmc.protocol.bedrock.codec.v729.serializer.InventoryContentSerializer_v729
import org.cloudburstmc.protocol.bedrock.codec.v729.serializer.InventorySlotSerializer_v729
import org.cloudburstmc.protocol.bedrock.data.EncodingSettings
import org.cloudburstmc.protocol.bedrock.data.PacketCompressionAlgorithm
import org.cloudburstmc.protocol.bedrock.packet.*

@Suppress("MemberVisibilityCanBePrivate")
class AutoCodecPacketListener(
    val wRelaySession: WRelaySession,
    val patchCodec: Boolean = true
) : WRelayPacketListener {

    companion object {

        private fun fetchCodecForProtocol(protocolVersion: Int): BedrockCodec {
            var codec = CodecRegistry.getClosestCodec(protocolVersion)

            // Hotfix releases (for example 26.31 - 26.33) can carry their own protocol number while
            // the packet layout is the one of the feature release before them. In that case reuse the
            // closest older codec but announce the protocol number the client really uses, otherwise
            // the real server would refuse us as "outdated".
            val gap = protocolVersion - codec.protocolVersion
            if (gap in 1..MAX_HOTFIX_GAP) {
                println("Protocol $protocolVersion is not registered, deriving it from ${codec.protocolVersion} (${codec.minecraftVersion})")
                codec = codec.toBuilder()
                    .protocolVersion(protocolVersion)
                    .build()
            } else if (gap != 0) {
                println("WARNING: client protocol $protocolVersion is not supported, falling back to ${codec.protocolVersion} (${codec.minecraftVersion})")
            }

            val minecraftVersion = CodecRegistry.getMinecraftVersion(codec.protocolVersion)
            val supportedVersions = VersionDetector.getSupportedVersionsForProtocol(codec.protocolVersion)

            println("Selected codec for protocol $protocolVersion:")
            println("  - Codec protocol: ${codec.protocolVersion}")
            println("  - Minecraft version: ${codec.minecraftVersion}")
            if (minecraftVersion != null) {
                println("  - Primary version: $minecraftVersion")
            }
            if (supportedVersions.isNotEmpty()) {
                println("  - Supported versions: ${supportedVersions.joinToString(", ")}")
            }

            return codec
        }

        /** How far above a known codec a protocol may be and still count as a hotfix of it. */
        private const val MAX_HOTFIX_GAP = 50

        /** The inventory serializer override was written for (and only tested on) protocols up to 898. */
        private const val PATCH_MAX_PROTOCOL = 898

    }

    /** The client data JWT carries "GameVersion": "1.26.44" in its payload. */
    private fun readGameVersion(clientJwt: String?): String? {
        val payload = clientJwt?.split('.')?.getOrNull(1) ?: return null
        val json = String(java.util.Base64.getUrlDecoder().decode(payload), Charsets.UTF_8)
        return Regex("\"GameVersion\"\\s*:\\s*\"([^\"]+)\"").find(json)?.groupValues?.get(1)
    }

    private fun patchCodecIfNeeded(codec: BedrockCodec): BedrockCodec {
        return if (patchCodec && codec.protocolVersion in 730..PATCH_MAX_PROTOCOL) {
            codec.toBuilder()
                .updateSerializer(InventoryContentPacket::class.java, InventoryContentSerializer_v729.INSTANCE)
                .updateSerializer(InventorySlotPacket::class.java, InventorySlotSerializer_v729.INSTANCE)
                .build()
        } else {
            codec
        }
    }

    override fun beforeClientBound(packet: BedrockPacket): Boolean {
        if (packet is LoginPacket) {
            try {
                val current = wRelaySession.server.codec
                val gameVersion = readGameVersion(packet.clientJwt)
                val better = CodecRegistry.getCodecForGameVersion(current.protocolVersion, gameVersion)
                if (better != null && better.minecraftVersion != current.minecraftVersion) {
                    println("Game version $gameVersion: switching codec ${current.minecraftVersion} -> ${better.minecraftVersion}")
                    wRelaySession.server.codec = better
                }
            } catch (e: Exception) {
                println("Could not read the client game version: ${e.message}")
            }
            return false
        }
        if (packet is RequestNetworkSettingsPacket) {
            try {
                val protocolVersion = packet.protocolVersion
                val bedrockCodec = patchCodecIfNeeded(fetchCodecForProtocol(protocolVersion))
                println("Using bedrock codec: ${bedrockCodec.protocolVersion} for client protocol: $protocolVersion")

                wRelaySession.server.codec = bedrockCodec
                wRelaySession.server.peer.codecHelper.apply {
                    itemDefinitions = Definitions.itemDefinitions
                    blockDefinitions = Definitions.blockDefinitions
                    cameraPresetDefinitions = Definitions.cameraPresetDefinitions
                    encodingSettings = EncodingSettings.builder()
                        .maxListSize(Int.MAX_VALUE)
                        .maxByteArraySize(Int.MAX_VALUE)
                        .maxNetworkNBTSize(Int.MAX_VALUE)
                        .maxItemNBTSize(Int.MAX_VALUE)
                        .maxStringLength(Int.MAX_VALUE)
                        .build()
                }

                val networkSettingsPacket = NetworkSettingsPacket()
                networkSettingsPacket.compressionThreshold = 1
                networkSettingsPacket.compressionAlgorithm = PacketCompressionAlgorithm.ZLIB

                wRelaySession.clientBoundImmediately(networkSettingsPacket)
                wRelaySession.server.setCompression(PacketCompressionAlgorithm.ZLIB)
                println("Client enabled compression: ZLIB with threshold 1")
            } catch (e: Exception) {
                println("Failed to process network settings: ${e.message}")
                e.printStackTrace()
                wRelaySession.server.disconnect("Failed to setup network settings: ${e.message}")
                return true
            }
            return true
        }
        return false
    }

}