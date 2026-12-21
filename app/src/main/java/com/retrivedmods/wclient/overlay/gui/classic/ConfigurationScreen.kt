package com.retrivedmods.wclient.overlay.gui.classic

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.res.painterResource
import com.retrivedmods.wclient.R
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.SaveAlt
import androidx.compose.material.icons.rounded.Upload
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.retrivedmods.wclient.game.ModuleManager
import com.retrivedmods.wclient.util.DebugLog
import com.retrivedmods.wclient.ui.theme.GuiPalette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.*


private val CardBackgroundExpanded = Color(0xFFF8E6E4)
private val AccentPrimary = GuiPalette.Primary
private val TextPrimary = GuiPalette.TextStrong
private val TextTertiary = GuiPalette.TextMuted
private val ButtonBackground = GuiPalette.Rail

@Composable
fun ConfigurationScreen(
    snackbarHostState: SnackbarHostState,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()

    val filePickerLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri ->
        uri?.let {
            if (ModuleManager.importConfigFromFile(context, it)) {
                coroutineScope.launch {
                    snackbarHostState.showSnackbar("✅ Config imported successfully")
                }
            } else {
                coroutineScope.launch {
                    snackbarHostState.showSnackbar("❌ Failed to import config")
                }
            }
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(20.dp)
    ) {
        ConfigurationHeader()
        ConfigurationActions(
            onImportClick = { filePickerLauncher.launch("application/json") },
            onExportClick = {
                coroutineScope.launch(Dispatchers.IO) {
                    val fileName = generateUniqueFileName()
                    val success = exportConfigToWClientFolder(fileName)
                    withContext(Dispatchers.Main) {
                        if (success) {
                            val configsDir = ModuleManager.getWClientConfigsDirectory()
                            val path = configsDir?.let { File(it, fileName).absolutePath } ?: "WClient/configs/$fileName"
                            snackbarHostState.showSnackbar("✅ Exported to: $path")
                        } else {
                            snackbarHostState.showSnackbar("❌ Failed to export config")
                        }
                    }
                }
            }
        )
        DebugLogToggle()
        ConfigurationLinks(
            onDiscord = {
                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://discord.gg/N2Gejr8Fbp")))
            },
            onWebsite = {
                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://wclient.neocities.org/")))
            }
        )
    }
}

@Composable
private fun DebugLogToggle() {
    val context = LocalContext.current
    var logOn by remember { mutableStateOf(DebugLog.isEnabled(context)) }

    ElevatedCard(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        elevation = CardDefaults.elevatedCardElevation(0.dp),
        colors = CardDefaults.elevatedCardColors(containerColor = CardBackgroundExpanded)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text("Debug log", color = TextPrimary, fontSize = 15.sp)
                Text(
                    "Saves Downloads/WClient-log.txt",
                    color = TextTertiary,
                    fontSize = 12.sp
                )
            }
            Switch(
                checked = logOn,
                onCheckedChange = {
                    logOn = it
                    DebugLog.setEnabled(context, it)
                },
                colors = SwitchDefaults.colors(
                    checkedThumbColor = GuiPalette.OnPrimary,
                    checkedTrackColor = GuiPalette.Primary,
                    checkedBorderColor = Color.Transparent,
                    uncheckedThumbColor = GuiPalette.TextMuted,
                    uncheckedTrackColor = GuiPalette.Surface,
                    uncheckedBorderColor = GuiPalette.TextMuted
                )
            )
        }
    }
}

@Composable
private fun ConfigurationLinks(onDiscord: () -> Unit, onWebsite: () -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        TextButton(onClick = onDiscord) {
            Icon(painterResource(R.drawable.ic_discord), null, Modifier.size(18.dp), tint = AccentPrimary)
            Spacer(Modifier.width(8.dp))
            Text("Discord", color = AccentPrimary)
        }
        TextButton(onClick = onWebsite) {
            Icon(painterResource(R.drawable.ic_web), null, Modifier.size(18.dp), tint = AccentPrimary)
            Spacer(Modifier.width(8.dp))
            Text("Website", color = AccentPrimary)
        }
    }
}

@Composable
private fun ConfigurationHeader() {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = "Configuration",
            color = TextPrimary,
            fontSize = 20.sp,
            fontWeight = FontWeight.SemiBold
        )
        Text(
            text = "Manage your configurations with ease",
            color = TextTertiary,
            fontSize = 13.sp
        )
    }
}

@Composable
private fun ConfigurationActions(
    onImportClick: () -> Unit,
    onExportClick: () -> Unit
) {
    ElevatedCard(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        elevation = CardDefaults.elevatedCardElevation(0.dp),
        colors = CardDefaults.elevatedCardColors(containerColor = CardBackgroundExpanded)
    ) {
        Column(
            modifier = Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            ConfigActionButton(
                text = "Import Config",
                icon = Icons.Rounded.Upload,
                onClick = onImportClick
            )

            ConfigActionButton(
                text = "Export Config",
                icon = Icons.Rounded.SaveAlt,
                onClick = onExportClick
            )
        }
    }
}

@Composable
private fun ConfigActionButton(
    text: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    onClick: () -> Unit
) {
    Button(
        onClick = onClick,
        modifier = Modifier
            .fillMaxWidth()
            .height(48.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = ButtonBackground,
            contentColor = TextPrimary
        ),
        shape = RoundedCornerShape(8.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            modifier = Modifier.size(20.dp),
            tint = AccentPrimary
        )
        Spacer(Modifier.width(10.dp))
        Text(text = text, fontSize = 14.sp)
    }
}



private fun generateUniqueFileName(): String {
    val dateFormat = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault())
    val timestamp = dateFormat.format(Date())
    return "config_$timestamp.json"
}

private fun exportConfigToWClientFolder(fileName: String): Boolean {
    return try {
        val configsDir = ModuleManager.getWClientConfigsDirectory() ?: return false
        val file = File(configsDir, fileName)

        val configContent = ModuleManager.exportConfig()
        file.writeText(configContent)
        true
    } catch (e: Exception) {
        e.printStackTrace()
        false
    }
}