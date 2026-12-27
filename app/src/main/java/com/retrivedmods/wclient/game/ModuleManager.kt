package com.retrivedmods.wclient.game

import android.content.Context
import android.net.Uri
import android.os.Environment
import com.retrivedmods.wclient.application.AppContext
import com.retrivedmods.wclient.game.module.combat.ACAModule
import com.retrivedmods.wclient.game.module.combat.AntiCrystalModule
import com.retrivedmods.wclient.game.module.combat.CrystalSmashModule
import com.retrivedmods.wclient.game.module.combat.EnemyHunterModule
import com.retrivedmods.wclient.game.module.combat.HitAndRunModule
import com.retrivedmods.wclient.game.module.combat.AimbotModule
import com.retrivedmods.wclient.game.module.combat.AntiBotModule
import com.retrivedmods.wclient.game.module.combat.HitboxModule
import com.retrivedmods.wclient.game.module.combat.KillauraModule
import com.retrivedmods.wclient.game.module.visual.HitEffectModule
import com.retrivedmods.wclient.game.module.misc.FastBreakModule
import com.retrivedmods.wclient.game.module.motion.ClipModule
import com.retrivedmods.wclient.game.module.motion.NoSlowDownModule
import com.retrivedmods.wclient.game.module.motion.NoFallModule
import com.retrivedmods.wclient.game.module.motion.BlinkModule
import com.retrivedmods.wclient.game.module.motion.BlockFlyModule
import com.retrivedmods.wclient.game.module.combat.SurroundModule
import com.retrivedmods.wclient.game.module.combat.TriggerBotModule
import com.retrivedmods.wclient.game.module.combat.VelocityModule
import com.retrivedmods.wclient.game.module.combat.AutoFightModule
import com.retrivedmods.wclient.game.module.combat.AutoHvHModule
import com.retrivedmods.wclient.game.module.combat.AutoTotemModule
import com.retrivedmods.wclient.game.module.combat.HotbarSwitcherModule
import com.retrivedmods.wclient.game.module.combat.InfiniteAuraModule
import com.retrivedmods.wclient.game.module.misc.ArrayListModule
import com.retrivedmods.wclient.game.module.motion.NoClipModule
import com.retrivedmods.wclient.game.module.misc.AutoDisconnectModule
import com.retrivedmods.wclient.game.module.misc.CommandHandlerModule
import com.retrivedmods.wclient.game.module.visual.CoordinatesModule
import com.retrivedmods.wclient.game.module.misc.DesyncModule
import com.retrivedmods.wclient.game.module.misc.FakeDeathModule
import com.retrivedmods.wclient.game.module.misc.FakeXPModule
import com.retrivedmods.wclient.game.module.misc.MinerModule
import com.retrivedmods.wclient.game.module.misc.NoChatModule
import com.retrivedmods.wclient.game.module.misc.PieChartModule
import com.retrivedmods.wclient.game.module.misc.PositionLoggerModule
import com.retrivedmods.wclient.game.module.misc.ReplayModule
import com.retrivedmods.wclient.game.module.misc.ChestStealerModule
import com.retrivedmods.wclient.game.module.misc.SpammerModule
import com.retrivedmods.wclient.game.module.misc.ToggleSoundModule
import com.retrivedmods.wclient.game.module.misc.WaterMarkModule
import com.retrivedmods.wclient.game.module.world.AntiDebuffModule
import com.retrivedmods.wclient.game.module.world.EffectsModule
import com.retrivedmods.wclient.game.module.world.ParticlesModule
import com.retrivedmods.wclient.game.module.world.TimeShiftModule
import com.retrivedmods.wclient.game.module.world.WeatherControllerModule
import com.retrivedmods.wclient.game.module.motion.AirJumpModule
import com.retrivedmods.wclient.game.module.motion.AntiAFKModule
import com.retrivedmods.wclient.game.module.motion.AutoWalkModule
import com.retrivedmods.wclient.game.module.motion.BhopModule
import com.retrivedmods.wclient.game.module.motion.FlyModule
import com.retrivedmods.wclient.game.module.motion.HighJumpModule
import com.retrivedmods.wclient.game.module.motion.JetPackModule
import com.retrivedmods.wclient.game.module.motion.MotionFlyModule
import com.retrivedmods.wclient.game.module.motion.PlayerTPModule
import com.retrivedmods.wclient.game.module.motion.DamageFlyModule
import com.retrivedmods.wclient.game.module.world.AutoEatModule
import com.retrivedmods.wclient.game.module.world.AutoHouseModule
import com.retrivedmods.wclient.game.module.visual.MusicModule
import com.retrivedmods.wclient.game.module.world.AutoBoxModule
import com.retrivedmods.wclient.game.module.motion.SpeedModule
import com.retrivedmods.wclient.game.module.motion.JitterFlyModule
import com.retrivedmods.wclient.game.module.motion.SpiderModule
import com.retrivedmods.wclient.game.module.motion.SprintModule
import com.retrivedmods.wclient.game.module.visual.CrosshairModule
import com.retrivedmods.wclient.game.module.visual.DamageTextModule
import com.retrivedmods.wclient.game.module.visual.ESPModule
import com.retrivedmods.wclient.game.module.visual.FullbrightModule
import com.retrivedmods.wclient.game.module.visual.MinimapModule
import com.retrivedmods.wclient.game.module.visual.NetworkInfoModule
import com.retrivedmods.wclient.game.module.visual.NoHurtCameraModule
import com.retrivedmods.wclient.game.module.visual.PlayerJoinModule
import com.retrivedmods.wclient.game.module.visual.SpeedDisplayModule
import com.retrivedmods.wclient.game.module.visual.WorldStateModule
import com.retrivedmods.wclient.game.module.visual.ZoomModule
import com.retrivedmods.wclient.game.module.visual.TargetHudModule
import com.retrivedmods.wclient.game.module.world.FreeCameraModule
import android.util.Log
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import java.io.File

object ModuleManager {

    private val _modules: MutableList<Module> = ArrayList()

    val modules: List<Module> = _modules

    private val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
    }

    init {
        with(_modules) {
            // Combat
            add(HotbarSwitcherModule())
            add(KillauraModule())
            add(HitEffectModule())
            add(FastBreakModule())
            add(ClipModule())
            add(NoSlowDownModule())
            add(NoFallModule())
            add(BlinkModule())
            add(BlockFlyModule())
            add(SurroundModule())
            add(AimbotModule())
            add(AntiBotModule())
            add(VelocityModule())
            add(AutoFightModule())
            add(InfiniteAuraModule())
            add(ACAModule())
            add(AutoTotemModule())
            add(AutoHvHModule())
            add(EnemyHunterModule())

            add(AntiCrystalModule())
            add(HitAndRunModule())
            add(HitboxModule())
            add(CrystalSmashModule())
            add(TriggerBotModule())

            // Motion
            add(MotionFlyModule())
            add(PlayerTPModule())
            add(FlyModule())
            add(SpeedModule())
            add(JitterFlyModule())
            add(AirJumpModule())
            add(NoClipModule())
            add(JetPackModule())
            add(HighJumpModule())
            add(BhopModule())
            add(SprintModule())
            add(AutoWalkModule())
            add(AntiAFKModule())
            add(SpiderModule())
            add(DamageFlyModule())
            add(AutoEatModule())
            add(AutoHouseModule())
            add(MusicModule())
            add(AutoBoxModule())

            // Visual
            add(DamageTextModule())
            add(ESPModule())
            add(PlayerJoinModule())
            add(ZoomModule())
            add(CoordinatesModule())
            add(NoHurtCameraModule())
            add(SpeedDisplayModule())
            add(NetworkInfoModule())
            add(WorldStateModule())
            add(MinimapModule())
            add(CrosshairModule())
            add(TargetHudModule())
            add(FullbrightModule())

            // World
            add(FreeCameraModule())
            add(TimeShiftModule())
            add(WeatherControllerModule())
            add(EffectsModule())
            add(ParticlesModule())
            add(AntiDebuffModule())

            // Misc

            add(AutoDisconnectModule())
            add(ArrayListModule())
            add(ToggleSoundModule())
            add(ChestStealerModule())
            add(DesyncModule())
            add(SpammerModule())
            add(WaterMarkModule())
            add(PositionLoggerModule())
            add(NoChatModule())
            add(CommandHandlerModule())
            add(ReplayModule())
            add(PieChartModule())
            add(FakeDeathModule())
            add(FakeXPModule())
            add(MinerModule())
        }
    }

    private const val MAX_CONSECUTIVE_FAILURES = 5

    /**
     * Called when a module throws inside a packet handler. One broken module must never take the
     * whole relay down; after repeated failures it is switched off.
     */
    fun reportFailure(module: Module, error: Throwable) {
        module.failureCount++
        if (module.failureCount <= 3) {
            Log.e("ModuleManager", "Module '${module.name}' failed (${module.failureCount}/$MAX_CONSECUTIVE_FAILURES)", error)
        }
        if (module.failureCount >= MAX_CONSECUTIVE_FAILURES && module.isEnabled) {
            module.failureCount = 0
            try {
                module.isEnabled = false
                if (module.isSessionCreated) {
                    module.session.displayClientMessage(
                        "§l§c[WClient] §r§7${module.name} §8» §cdisabled after repeated errors"
                    )
                }
            } catch (t: Throwable) {
                Log.e("ModuleManager", "Could not disable '${module.name}'", t)
            }
        }
    }

    @Synchronized
    fun saveConfig() {
        if (!AppContext.isInitialized) {
            return
        }

        try {
            val configsDir = AppContext.instance.filesDir.resolve("configs")
            configsDir.mkdirs()

            val config = configsDir.resolve("UserConfig.json")
            val backup = configsDir.resolve("UserConfig.json.bak")
            val temp = configsDir.resolve("UserConfig.json.tmp")

            val text = exportConfig()

            // Write to a temp file first so a crash mid-write can never corrupt the real config.
            temp.writeText(text)
            if (config.exists()) {
                config.copyTo(backup, overwrite = true)
            }
            if (!temp.renameTo(config)) {
                config.writeText(text)
                temp.delete()
            }
        } catch (e: Exception) {
            Log.e("ModuleManager", "Failed to save config", e)
        }
    }

    @Synchronized
    fun loadConfig() {
        if (!AppContext.isInitialized) {
            return
        }

        val configsDir = AppContext.instance.filesDir.resolve("configs")
        configsDir.mkdirs()

        val config = configsDir.resolve("UserConfig.json")
        val backup = configsDir.resolve("UserConfig.json.bak")

        if (!applyConfigFile(config) && backup.exists()) {
            Log.w("ModuleManager", "Config unreadable, restoring from backup")
            applyConfigFile(backup)
        }
    }

    /** Returns true when the file was read; a bad entry for one module never blocks the others. */
    private fun applyConfigFile(file: File): Boolean {
        if (!file.exists()) {
            return false
        }
        return try {
            val jsonString = file.readText()
            if (jsonString.isBlank()) {
                return false
            }
            val modules = json.parseToJsonElement(jsonString).jsonObject["modules"]?.jsonObject
                ?: return false

            _modules.forEach { module ->
                try {
                    (modules[module.name] as? JsonObject)?.let { module.fromJson(it) }
                } catch (t: Throwable) {
                    Log.e("ModuleManager", "Bad config for module '${module.name}'", t)
                }
            }
            true
        } catch (e: Exception) {
            Log.e("ModuleManager", "Failed to read ${file.name}", e)
            false
        }
    }

    fun exportConfig(): String {
        val jsonObject = buildJsonObject {
            put("modules", buildJsonObject {
                _modules.forEach {
                    if (it.private) {
                        return@forEach
                    }
                    put(it.name, it.toJson())
                }
            })
        }
        return json.encodeToString(JsonObject.serializer(), jsonObject)
    }

    fun importConfig(configStr: String) {
        try {
            val jsonObject = json.parseToJsonElement(configStr).jsonObject
            val modules = jsonObject["modules"]?.jsonObject ?: return

            _modules.forEach { module ->
                modules[module.name]?.let {
                    if (it is JsonObject) {
                        module.fromJson(it)
                    }
                }
            }
        } catch (e: Exception) {
            throw IllegalArgumentException("Invalid config format: ${e.message}")
        }
    }

    fun exportConfigToFile(context: Context, filePath: String): Boolean {
        return try {
            val file = if (filePath.contains("/")) {
                File(filePath)
            } else {
                val configsDir = context.getExternalFilesDir("configs")
                configsDir?.mkdirs()
                File(configsDir, if (filePath.endsWith(".json")) filePath else "$filePath.json")
            }

            file.parentFile?.mkdirs()
            file.writeText(exportConfig())
            true
        } catch (e: Exception) {
            e.printStackTrace()
            false
        }
    }

    fun getWClientConfigsDirectory(): File? {
        return try {
            val documentsDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS)
            val downloadsDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)

            val baseDir = if (documentsDir.exists() || documentsDir.mkdirs()) {
                documentsDir
            } else {
                downloadsDir
            }

            val wclientDir = File(baseDir, "WClient")
            val configsDir = File(wclientDir, "configs")

            if (configsDir.exists() || configsDir.mkdirs()) {
                configsDir
            } else {
                null
            }
        } catch (e: Exception) {
            e.printStackTrace()
            null
        }
    }

    fun importConfigFromFile(context: Context, uri: Uri): Boolean {
        return try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                val configStr = input.bufferedReader().readText()
                importConfig(configStr)
            }
            true
        } catch (e: Exception) {
            e.printStackTrace()
            false
        }
    }
}