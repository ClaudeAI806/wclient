package com.retrivedmods.wrelay.definition

import com.retrivedmods.wrelay.util.BlockPaletteUtils
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap
import org.cloudburstmc.nbt.NbtMap
import org.cloudburstmc.protocol.bedrock.data.definitions.BlockDefinition
import org.cloudburstmc.protocol.bedrock.definition.DefinitionRegistry


class NbtBlockDefinitionRegistry(
    definitions: List<NbtMap>,
    private val hashed: Boolean
) : DefinitionRegistry<BlockDefinition> {

    private val definitions = Int2ObjectOpenHashMap<NbtBlockDefinition>()

    init {
        var counter = 0
        for (definition in definitions) {
            val runtimeId = if (hashed) BlockPaletteUtils.createHash(definition) else counter++
            this.definitions.put(runtimeId, NbtBlockDefinition(runtimeId, definition))
        }
    }

    override fun getDefinition(runtimeId: Int): BlockDefinition? {
        val known = definitions.get(runtimeId)
        if (known != null) return known
        // Hashed ids of blocks that are newer than our palette: keep the packet decodable
        // instead of failing the whole session on a block we have never heard of.
        return if (hashed) NbtBlockDefinition(runtimeId, NbtMap.EMPTY) else null
    }

    override fun isRegistered(definition: BlockDefinition?): Boolean {
        if (definition == null) return false
        return hashed || definitions.get(definition.runtimeId) == definition
    }

    @JvmRecord
    data class NbtBlockDefinition(val runtimeId: Int, val tag: NbtMap) : BlockDefinition {
        override fun getRuntimeId(): Int {
            return runtimeId
        }
    }

}