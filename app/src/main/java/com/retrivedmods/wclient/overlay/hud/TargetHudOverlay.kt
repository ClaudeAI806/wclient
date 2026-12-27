package com.retrivedmods.wclient.overlay.hud

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.view.Gravity
import android.view.WindowManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.EaseOutCubic
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.retrivedmods.wclient.overlay.OverlayManager
import com.retrivedmods.wclient.overlay.OverlayWindow
import org.cloudburstmc.protocol.bedrock.data.skin.SerializedSkin
import java.nio.ByteBuffer
import java.util.Locale

class TargetHudOverlay : OverlayWindow() {

    private val _layoutParams by lazy {
        super.layoutParams.apply {
            flags = flags or
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
            width = WindowManager.LayoutParams.WRAP_CONTENT
            height = WindowManager.LayoutParams.WRAP_CONTENT
            gravity = Gravity.CENTER
            x = 0
            y = -180
        }
    }

    override val layoutParams: WindowManager.LayoutParams
        get() = _layoutParams

    companion object {
        private val overlayInstance by lazy { TargetHudOverlay() }
        private var isVisible by mutableStateOf(false)

        private var targetUsername by mutableStateOf("")
        private var cachedSkinKey: String = ""
        private var targetImage by mutableStateOf<Bitmap?>(null)
        private var targetDistance by mutableStateOf(0f)
        private var targetMaxDistance by mutableStateOf(20f)
        private var targetHealth by mutableStateOf(-1f)
        private var targetMaxHealth by mutableStateOf(20f)
        private var myHealth by mutableStateOf(20f)
        private var targetHurtFlash by mutableStateOf(0f)

        // Visual config
        private var hudStyle by mutableStateOf("MODERN")
        private var currentAccentMode by mutableStateOf("HEALTH")
        private var overlayScale by mutableStateOf(1.0f)
        private var displayDistance by mutableStateOf(true)
        private var displayStatus by mutableStateOf(true)
        private var displayAvatar by mutableStateOf(true)
        private var displayBorder by mutableStateOf(true)
        private var displayHpBar by mutableStateOf(true)
        private var bgOpacity by mutableStateOf(0.76f)
        private var cornerRadiusDp by mutableStateOf(12)

        private var lastPosX = 0
        private var lastPosY = -180

        fun showTargetHud(
            username: String,
            skin: SerializedSkin?,
            distance: Float,
            maxDistance: Float = 20f,
            hurtTime: Float = 0f,
            health: Float = -1f,
            maxHealth: Float = 20f,
            localHealth: Float = 20f
        ) {
            targetUsername = username
            targetDistance = distance.coerceIn(0f, maxDistance.coerceAtLeast(1f))
            targetMaxDistance = maxDistance.coerceAtLeast(1f)
            targetHurtFlash = hurtTime.coerceIn(0f, 1f)
            targetHealth = health
            targetMaxHealth = maxHealth.coerceAtLeast(1f)
            myHealth = localHealth

            val skinKey = if (skin != null) "$username:${skin.skinId}" else username
            if (skinKey != cachedSkinKey) {
                cachedSkinKey = skinKey
                targetImage = skin?.let { extractFaceFromSkin(it) }
            }

            if (!isVisible) {
                isVisible = true
                try {
                    OverlayManager.showOverlayWindow(overlayInstance)
                } catch (_: Exception) {
                }
            }
        }

        fun dismissTargetHud() {
            if (!isVisible) return
            isVisible = false
            cachedSkinKey = ""
            try {
                OverlayManager.dismissOverlayWindow(overlayInstance)
            } catch (_: Exception) {
            }
        }

        fun isTargetHudVisible(): Boolean = isVisible

        fun setPosition(x: Int, y: Int) {
            if (x == lastPosX && y == lastPosY) return
            lastPosX = x
            lastPosY = y
            overlayInstance._layoutParams.x = x
            overlayInstance._layoutParams.y = y
            if (isVisible) {
                try {
                    OverlayManager.dismissOverlayWindow(overlayInstance)
                    OverlayManager.showOverlayWindow(overlayInstance)
                } catch (_: Exception) {
                }
            }
        }

        fun setScale(scale: Float) {
            overlayScale = scale.coerceIn(0.6f, 1.8f)
        }

        fun setStyle(style: String) {
            hudStyle = style
        }

        fun setAccentMode(mode: String) {
            currentAccentMode = mode
        }

        fun setShowDistance(show: Boolean) {
            displayDistance = show
        }

        fun setShowStatus(show: Boolean) {
            displayStatus = show
        }

        fun setShowAvatar(show: Boolean) {
            displayAvatar = show
        }

        fun setShowBorder(show: Boolean) {
            displayBorder = show
        }

        fun setShowHpBar(show: Boolean) {
            displayHpBar = show
        }

        fun setBackgroundOpacity(opacity: Float) {
            bgOpacity = opacity.coerceIn(0f, 1f)
        }

        fun setCornerRadius(radius: Int) {
            cornerRadiusDp = radius.coerceIn(4, 24)
        }

        private fun extractFaceFromSkin(skin: SerializedSkin): Bitmap? {
            return try {
                val skinData = skin.skinData
                val width = skinData.width
                val height = skinData.height
                val imageBytes = skinData.image
                if (imageBytes.isEmpty()) return null

                val decoded = try {
                    BitmapFactory.decodeByteArray(imageBytes, 0, imageBytes.size)
                } catch (_: Exception) {
                    null
                }

                val fullBitmap = if (decoded != null && decoded.width > 0 && decoded.height > 0) {
                    decoded
                } else if (width > 0 && height > 0) {
                    val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                    bmp.copyPixelsFromBuffer(ByteBuffer.wrap(imageBytes))
                    bmp
                } else {
                    return null
                }

                val scale = fullBitmap.width / 64f
                val faceSize = (8 * scale).toInt().coerceAtLeast(8)
                val faceX = (8 * scale).toInt()
                val faceY = (8 * scale).toInt()

                val cropped = if (faceX + faceSize <= fullBitmap.width && faceY + faceSize <= fullBitmap.height) {
                    Bitmap.createBitmap(fullBitmap, faceX, faceY, faceSize, faceSize)
                } else {
                    val altSize = (fullBitmap.width / 8).coerceIn(8, fullBitmap.width)
                    val altX = (fullBitmap.width / 8).coerceAtMost(fullBitmap.width - altSize)
                    val altY = (fullBitmap.height / 8).coerceAtMost(fullBitmap.height - altSize)
                    if (altSize > 0 && altX + altSize <= fullBitmap.width && altY + altSize <= fullBitmap.height) {
                        Bitmap.createBitmap(fullBitmap, altX, altY, altSize, altSize)
                    } else {
                        fullBitmap.recycle()
                        return null
                    }
                }

                val scaled = Bitmap.createScaledBitmap(cropped, 64, 64, false)
                fullBitmap.recycle()
                cropped.recycle()
                scaled
            } catch (_: Exception) {
                null
            }
        }
    }

    @Composable
    override fun Content() {
        AnimatedVisibility(
            visible = isVisible,
            enter = fadeIn(tween(180)) + scaleIn(
                initialScale = 0.92f,
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioLowBouncy,
                    stiffness = Spring.StiffnessMediumLow
                )
            ),
            exit = fadeOut(tween(160)) + scaleOut(
                targetScale = 0.94f,
                animationSpec = tween(150)
            )
        ) {
            TargetHudCard(
                username = targetUsername,
                image = targetImage,
                distance = targetDistance,
                maxDistance = targetMaxDistance,
                health = targetHealth,
                maxHealth = targetMaxHealth,
                localHealth = myHealth,
                hurtFlash = targetHurtFlash,
                style = hudStyle,
                accentMode = currentAccentMode,
                scale = overlayScale,
                showDistance = displayDistance,
                showStatus = displayStatus,
                showAvatar = displayAvatar,
                showBorder = displayBorder,
                showHpBar = displayHpBar,
                backgroundOpacity = bgOpacity,
                cornerRadius = cornerRadiusDp
            )
        }
    }

    @Composable
    private fun TargetHudCard(
        username: String,
        image: Bitmap?,
        distance: Float,
        maxDistance: Float,
        health: Float,
        maxHealth: Float,
        localHealth: Float,
        hurtFlash: Float,
        style: String,
        accentMode: String,
        scale: Float,
        showDistance: Boolean,
        showStatus: Boolean,
        showAvatar: Boolean,
        showBorder: Boolean,
        showHpBar: Boolean,
        backgroundOpacity: Float,
        cornerRadius: Int
    ) {
        val hasRealHp = health >= 0f
        val rawPercent = if (hasRealHp) {
            (health / maxHealth).coerceIn(0f, 1f)
        } else {
            (1f - (distance / maxDistance)).coerceIn(0f, 1f)
        }

        val animatedBar by animateFloatAsState(
            targetValue = rawPercent,
            animationSpec = tween(durationMillis = 220, easing = EaseOutCubic),
            label = "hp_bar"
        )
        val trailBar by animateFloatAsState(
            targetValue = rawPercent,
            animationSpec = tween(durationMillis = 680, easing = EaseOutCubic),
            label = "hp_trail"
        )
        val animatedDist by animateFloatAsState(
            targetValue = distance,
            animationSpec = tween(durationMillis = 240, easing = EaseOutCubic),
            label = "dist_anim"
        )
        val avatarScale by animateFloatAsState(
            targetValue = if (hurtFlash > 0.1f) 0.91f else 1f,
            animationSpec = spring(
                dampingRatio = Spring.DampingRatioMediumBouncy,
                stiffness = Spring.StiffnessHigh
            ),
            label = "avatar_bounce"
        )

        val accent = resolveAccentColor(accentMode, rawPercent, hasRealHp)
        val accentEnd = Color(
            red = (accent.red * 0.78f).coerceIn(0f, 1f),
            green = (accent.green * 0.92f + 0.08f).coerceIn(0f, 1f),
            blue = (accent.blue * 0.85f + 0.12f).coerceIn(0f, 1f),
            alpha = 1f
        )

        val shape = RoundedCornerShape(cornerRadius.dp)
        val bgColor = Color(0xFF0E1015).copy(alpha = backgroundOpacity)
        val borderColor = if (hurtFlash > 0.15f) {
            Color(0xFFFF4D5A).copy(alpha = 0.75f)
        } else {
            Color.White.copy(alpha = 0.11f)
        }

        val isMinimal = style == "MINIMAL"
        val isCompact = style == "COMPACT"

        val avatarSize = when {
            isMinimal -> 34.dp
            isCompact -> 40.dp
            else -> 46.dp
        }
        val avatarShape = if (isMinimal) CircleShape else RoundedCornerShape(9.dp)
        val cardPaddingH = if (isMinimal) 10.dp else 12.dp
        val cardPaddingV = if (isMinimal) 7.dp else 9.dp
        val minWidth = when {
            isMinimal -> 150.dp
            isCompact -> 178.dp
            else -> 206.dp
        }

        val statusText = if (hasRealHp) {
            when {
                localHealth > health + 1.5f -> "WIN"
                health > localHealth + 1.5f -> "LOSE"
                else -> "EVEN"
            }
        } else {
            when {
                animatedDist <= 3.6f -> "CLOSE"
                animatedDist <= 8f -> "MID"
                else -> "FAR"
            }
        }
        val statusColor = when (statusText) {
            "WIN" -> Color(0xFF4ADE80)
            "LOSE", "CLOSE" -> Color(0xFFFF6B6B)
            "EVEN", "MID" -> Color(0xFFFBBF24)
            else -> Color(0xFF94A3B8)
        }

        Box(
            modifier = Modifier
                .scale(scale)
                .widthIn(min = minWidth, max = 248.dp)
                .clip(shape)
                .background(bgColor)
                .then(
                    if (showBorder) Modifier.border(1.dp, borderColor, shape)
                    else Modifier
                )
                .padding(horizontal = cardPaddingH, vertical = cardPaddingV)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(if (isMinimal) 9.dp else 10.dp)
            ) {
                if (showAvatar) {
                    Box(
                        modifier = Modifier
                            .size(avatarSize)
                            .scale(avatarScale)
                            .clip(avatarShape)
                            .background(Color.White.copy(alpha = 0.06f))
                            .border(
                                width = 1.dp,
                                color = if (hurtFlash > 0.15f) Color(0xFFFF4D5A) else accent.copy(alpha = 0.45f),
                                shape = avatarShape
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        if (image != null) {
                            Image(
                                bitmap = image.asImageBitmap(),
                                contentDescription = "Target",
                                modifier = Modifier
                                    .fillMaxSize()
                                    .clip(avatarShape),
                                contentScale = ContentScale.Crop
                            )
                        } else {
                            Text(
                                text = username.take(1).uppercase(Locale.getDefault()).ifEmpty { "?" },
                                color = Color.White.copy(alpha = 0.9f),
                                fontSize = if (isMinimal) 15.sp else 18.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        if (hurtFlash > 0.1f) {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(Color(0xFFFF2D3A).copy(alpha = hurtFlash * 0.38f))
                            )
                        }
                    }
                }

                Column(
                    modifier = Modifier.width(if (isMinimal) 110.dp else if (isCompact) 128.dp else 142.dp),
                    verticalArrangement = Arrangement.spacedBy(if (isMinimal) 4.dp else 5.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = username.ifBlank { "Target" },
                            color = Color(0xFFF8FAFC),
                            fontSize = if (isMinimal) 12.5.sp else 13.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        if (showStatus) {
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = statusText,
                                color = statusColor,
                                fontSize = 9.5.sp,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 0.4.sp
                            )
                        }
                    }

                    if (showHpBar) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(if (isMinimal) 5.dp else 6.dp)
                                .clip(RoundedCornerShape(4.dp))
                                .background(Color.White.copy(alpha = 0.10f))
                        ) {
                            if (trailBar > animatedBar + 0.005f) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth(trailBar.coerceIn(0f, 1f))
                                        .fillMaxHeight()
                                        .clip(RoundedCornerShape(4.dp))
                                        .background(Color(0xFFFF5C6C).copy(alpha = 0.55f))
                                )
                            }
                            if (animatedBar > 0f) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth(animatedBar.coerceIn(0f, 1f))
                                        .fillMaxHeight()
                                        .clip(RoundedCornerShape(4.dp))
                                        .background(
                                            brush = Brush.horizontalGradient(
                                                colors = listOf(accent, accentEnd)
                                            )
                                        )
                                )
                            }
                        }
                    }

                    if (!isMinimal && (showDistance || hasRealHp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (hasRealHp) {
                                Text(
                                    text = "${String.format(Locale.US, "%.1f", health)} HP",
                                    color = Color(0xFFCBD5E1),
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.Medium
                                )
                            } else {
                                Spacer(modifier = Modifier.width(1.dp))
                            }

                            if (showDistance) {
                                Text(
                                    text = "${String.format(Locale.US, "%.1f", animatedDist)}m",
                                    color = accent.copy(alpha = 0.95f),
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    private fun resolveAccentColor(mode: String, pct: Float, hasRealHp: Boolean): Color {
        return when (mode) {
            "CYAN" -> Color(0xFF38BDF8)
            "PURPLE" -> Color(0xFFA78BFA)
            "RED" -> Color(0xFFFF5C6C)
            "WHITE" -> Color(0xFFE2E8F0)
            "HEALTH" -> {
                if (!hasRealHp) Color(0xFF38BDF8)
                else when {
                    pct > 0.6f -> Color(0xFF4ADE80)
                    pct > 0.3f -> Color(0xFFFACC15)
                    else -> Color(0xFFFF5C6C)
                }
            }
            else -> Color(0xFF38BDF8)
        }
    }
}
