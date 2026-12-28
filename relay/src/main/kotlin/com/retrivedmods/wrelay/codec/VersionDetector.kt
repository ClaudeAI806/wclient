package com.retrivedmods.wrelay.codec

object VersionDetector {

    const val MIN_SUPPORTED_PROTOCOL = CodecRegistry.MIN_SUPPORTED_PROTOCOL
    const val MIN_SUPPORTED_VERSION = CodecRegistry.MIN_SUPPORTED_VERSION

    private val versionRanges = mapOf(
        2259 to listOf("1.26.70"),
        2225 to listOf("1.26.60"),
        2193 to listOf("1.26.50", "1.26.51", "1.26.52"),
        2169 to listOf("1.26.45"),
        2168 to listOf("1.26.40", "1.26.41", "1.26.42", "1.26.43", "1.26.44")
    )

    fun isSupported(protocolVersion: Int): Boolean {
        return protocolVersion >= MIN_SUPPORTED_PROTOCOL
    }

    fun getSupportedVersionsForProtocol(protocolVersion: Int): List<String> {
        return versionRanges[protocolVersion] ?: emptyList()
    }

}
