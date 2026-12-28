package com.retrivedmods.wrelay.codec

import org.cloudburstmc.protocol.bedrock.codec.BedrockCodec

object CodecRegistry {

    const val MIN_SUPPORTED_PROTOCOL = 2225
    const val MIN_SUPPORTED_VERSION = "1.26.60"

    private val codecMap = mutableMapOf<Int, BedrockCodec>()
    private val minecraftVersionMap = mutableMapOf<String, Int>()
    private val sortedProtocolVersions = mutableListOf<Int>()

    init {
        registerAllCodecs()
    }

    private fun registerAllCodecs() {
        // 1.26.40+ codecs only — older versions (1.26.30 / 1.21.132) are intentionally rejected.
        registerCodecAny(
            2168,
            "1.26.40",
            listOf(
                "org.cloudburstmc.protocol.bedrock.codec.v2168.Bedrock_v2168",
                "org.cloudburstmc.protocol.bedrock.codec.v2168_hotfix4.Bedrock_v2168_hotfix4"
            )
        )
        registerCodec(2169, "1.26.45", "org.cloudburstmc.protocol.bedrock.codec.v2169.Bedrock_v2169")
        registerCodec(2193, "1.26.50", "org.cloudburstmc.protocol.bedrock.codec.v2193.Bedrock_v2193")
        registerCodec(2225, "1.26.60", "org.cloudburstmc.protocol.bedrock.codec.v2225.Bedrock_v2225")
        registerCodec(2259, "1.26.70", "org.cloudburstmc.protocol.bedrock.codec.v2259.Bedrock_v2259")

        sortedProtocolVersions.sortDescending()

        if (codecMap.isEmpty()) {
            println("WARNING: No 1.26.40+ BedrockCodec classes found on classpath. Verify CloudburstMC/Protocol snapshot version.")
        }
    }

    private fun registerCodecAny(protocolVersion: Int, minecraftVersion: String, classNames: List<String>) {
        for (className in classNames) {
            if (registerCodec(protocolVersion, minecraftVersion, className)) {
                return
            }
        }
    }

    private fun registerCodec(protocolVersion: Int, minecraftVersion: String, className: String): Boolean {
        return try {
            val codecClass = Class.forName(className)
            val codecField = codecClass.getDeclaredField("CODEC")
            codecField.isAccessible = true
            val codec = codecField.get(null) as BedrockCodec

            codecMap[protocolVersion] = codec
            minecraftVersionMap[minecraftVersion] = protocolVersion
            if (!sortedProtocolVersions.contains(protocolVersion)) {
                sortedProtocolVersions.add(protocolVersion)
            }

            println("Registered codec: $minecraftVersion (protocol $protocolVersion) via $className")
            true
        } catch (e: Exception) {
            println("Skipped codec $minecraftVersion ($className): ${e.message}")
            false
        }
    }

    fun isProtocolSupported(protocolVersion: Int): Boolean {
        return protocolVersion >= MIN_SUPPORTED_PROTOCOL
    }

    fun getCodecByProtocol(protocolVersion: Int): BedrockCodec? {
        if (!isProtocolSupported(protocolVersion)) return null
        return codecMap[protocolVersion]
    }

    fun getClosestCodec(protocolVersion: Int): BedrockCodec {
        if (!isProtocolSupported(protocolVersion)) {
            throw UnsupportedOperationException(
                "Update required: WClient supports Minecraft Bedrock $MIN_SUPPORTED_VERSION+ (protocol $MIN_SUPPORTED_PROTOCOL+) only. Received protocol $protocolVersion."
            )
        }

        val exactMatch = codecMap[protocolVersion]
        if (exactMatch != null) {
            return exactMatch
        }

        if (sortedProtocolVersions.isEmpty()) {
            throw IllegalStateException(
                "No 1.26.40+ Bedrock codecs are registered. Check relay/build.gradle.kts CloudburstMC Protocol dependency."
            )
        }

        // sortedProtocolVersions is descending ([2259, 2225, 2193, 2169, 2168])
        val closestVersion = sortedProtocolVersions.firstOrNull { it <= protocolVersion }
            ?: sortedProtocolVersions.last()

        return codecMap[closestVersion]!!
    }

    fun getLatestCodec(): BedrockCodec {
        if (sortedProtocolVersions.isEmpty()) {
            throw IllegalStateException(
                "No 1.26.40+ Bedrock codecs are registered. Check relay/build.gradle.kts CloudburstMC Protocol dependency."
            )
        }
        return codecMap[sortedProtocolVersions.first()]!!
    }

    fun getMinecraftVersion(protocolVersion: Int): String? {
        return minecraftVersionMap.entries.find { it.value == protocolVersion }?.key
    }

}
