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
            val codec = CodecRegistry.getClosestCodec(protocolVersion)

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

    }

    private fun patchCodecIfNeeded(codec: BedrockCodec): BedrockCodec {
        // Do NOT force legacy v729 inventory serializers on 1.26.40+ (protocol 2168+)
        return if (patchCodec && codec.protocolVersion in 730..898) {
            codec.toBuilder()
                .updateSerializer(InventoryContentPacket::class.java, InventoryContentSerializer_v729.INSTANCE)
                .updateSerializer(InventorySlotPacket::class.java, InventorySlotSerializer_v729.INSTANCE)
                .build()
        } else {
            codec
        }
    }

    override fun beforeClientBound(packet: BedrockPacket): Boolean {
        if (packet is RequestNetworkSettingsPacket) {
            try {
                val protocolVersion = packet.protocolVersion

                // Strict 1.26.40+ gate: reject older clients (e.g. 1.26.30 / 1.21.132) with Update Required
                if (!CodecRegistry.isProtocolSupported(protocolVersion)) {
                    val message = "Update required! WClient supports Minecraft Bedrock ${CodecRegistry.MIN_SUPPORTED_VERSION}+ only. (Your protocol: $protocolVersion, required: ${CodecRegistry.MIN_SUPPORTED_PROTOCOL}+)"
                    println("Rejected outdated client: $message")
                    wRelaySession.server.disconnect(message)
                    return true
                }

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
