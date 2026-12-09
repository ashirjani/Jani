package com.example.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.NightsStay
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.SdStorage
import androidx.compose.material.icons.filled.SettingsInputAntenna
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.data.model.ActivityCategory
import com.example.data.model.ActivityLog
import com.example.data.system.SystemTelemetry
import com.example.data.system.WeatherSnapshot
import com.example.ui.theme.DeepPanel
import com.example.ui.theme.GlassPanel
import com.example.ui.theme.GlassPanelLight
import com.example.ui.theme.HudBlue
import com.example.ui.theme.HudCyan
import com.example.ui.theme.HudCyanDim
import com.example.ui.theme.NeonIce
import com.example.ui.theme.PulseGreen
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import com.example.ui.theme.VoidBlack
import com.example.ui.theme.VoidNavy
import com.example.ui.theme.WarningAmber
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

val ChamferedHudShape = GenericShape { size, _ ->
    val c = 14f
    moveTo(c, 0f)
    lineTo(size.width - c, 0f)
    lineTo(size.width, c)
    lineTo(size.width, size.height - c)
    lineTo(size.width - c, size.height)
    lineTo(c, size.height)
    lineTo(0f, size.height - c)
    lineTo(0f, c)
    close()
}

val HexBannerShape = GenericShape { size, _ ->
    val w = size.width
    val h = size.height
    val inset = h * 0.36f
    moveTo(inset, 0f)
    lineTo(w - inset, 0f)
    lineTo(w, h * 0.5f)
    lineTo(w - inset, h)
    lineTo(inset, h)
    lineTo(0f, h * 0.5f)
    close()
}

@Composable
fun HolographicBackdrop(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val transition = rememberInfiniteTransition(label = "bg_pulse")
    val scanY by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(7000, easing = LinearEasing), RepeatMode.Restart),
        label = "scan_line"
    )

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(VoidBlack, VoidNavy, Color(0xFF041A36), VoidBlack)
                )
            )
            .drawBehind {
                val w = size.width
                val h = size.height
                val horizonY = h * 0.62f

                // Subtle cyber-city vertical towers
                val towerCount = 24
                val towerWidth = w / towerCount
                for (i in 0 until towerCount) {
                    val pseudoH = (((i * 37) % 11) + 3) * (h * 0.025f)
                    val x = i * towerWidth
                    drawRect(
                        color = HudBlue.copy(alpha = 0.08f),
                        topLeft = Offset(x + 2f, horizonY - pseudoH),
                        size = Size(towerWidth - 4f, pseudoH)
                    )
                    drawLine(
                        color = HudCyan.copy(alpha = 0.14f),
                        start = Offset(x + 2f, horizonY - pseudoH),
                        end = Offset(x + towerWidth - 2f, horizonY - pseudoH),
                        strokeWidth = 1.5f
                    )
                }

                // Perspective cyber grid floor
                val centerX = w * 0.5f
                for (i in -8..8) {
                    val bottomX = centerX + i * (w * 0.14f)
                    drawLine(
                        color = HudCyan.copy(alpha = 0.09f),
                        start = Offset(centerX + i * 18f, horizonY),
                        end = Offset(bottomX, h),
                        strokeWidth = 1f
                    )
                }
                for (row in 1..6) {
                    val t = row / 6f
                    val y = horizonY + (h - horizonY) * (t * t)
                    drawLine(
                        color = HudCyan.copy(alpha = 0.08f),
                        start = Offset(0f, y),
                        end = Offset(w, y),
                        strokeWidth = 1f
                    )
                }

                // Subtle moving holographic scan line
                val sy = h * scanY
                drawLine(
                    brush = Brush.horizontalGradient(
                        listOf(Color.Transparent, HudCyan.copy(alpha = 0.15f), Color.Transparent)
                    ),
                    start = Offset(0f, sy),
                    end = Offset(w, sy),
                    strokeWidth = 2f
                )
            }
    ) {
        content()
    }
}

@Composable
fun HoloPanel(
    modifier: Modifier = Modifier,
    title: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier = modifier
            .clip(ChamferedHudShape)
            .background(GlassPanel)
            .border(
                width = 1.dp,
                brush = Brush.linearGradient(listOf(HudCyan.copy(alpha = 0.75f), HudBlue.copy(alpha = 0.4f), HudCyan.copy(alpha = 0.75f))),
                shape = ChamferedHudShape
            )
            .drawBehind {
                val cornerLen = 16.dp.toPx()
                val stroke = 2.dp.toPx()
                // Top-left & bottom-right glowing accents
                drawLine(HudCyan, Offset(14f, 0f), Offset(14f + cornerLen, 0f), stroke)
                drawLine(HudCyan, Offset(size.width - 14f - cornerLen, size.height), Offset(size.width - 14f, size.height), stroke)
            }
            .padding(12.dp)
    ) {
        if (!title.isNullOrBlank()) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = NeonIce,
                fontWeight = FontWeight.Bold
            )
            Spacer(
                modifier = Modifier
                    .padding(top = 4.dp, bottom = 8.dp)
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(Brush.horizontalGradient(listOf(HudCyan.copy(alpha = 0.7f), Color.Transparent)))
            )
        }
        content()
    }
}

@Composable
fun HexBadgeJ(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier.size(46.dp),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val r = size.minDimension / 2f - 2f
            val cx = size.width / 2f
            val cy = size.height / 2f
            val path = Path()
            for (i in 0..5) {
                val angle = (PI / 3.0 * i) - PI / 2.0
                val x = cx + (r * cos(angle)).toFloat()
                val y = cy + (r * sin(angle)).toFloat()
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            path.close()
            drawPath(path, color = DeepPanel)
            drawPath(path, color = HudCyan, style = Stroke(width = 2.5.dp.toPx()))
        }
        Text(
            text = "J",
            style = MaterialTheme.typography.titleLarge,
            color = NeonIce,
            fontWeight = FontWeight.Bold
        )
    }
}

@Composable
fun AnimatedHolographicCore(
    isListening: Boolean,
    isProcessing: Boolean,
    isSpeaking: Boolean,
    avatarSize: Dp = 190.dp,
    modifier: Modifier = Modifier,
) {
    val infiniteTransition = rememberInfiniteTransition(label = "core_hud")
    val ringRotation by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(14000, easing = LinearEasing), RepeatMode.Restart),
        label = "ring1"
    )
    val innerRotation by infiniteTransition.animateFloat(
        initialValue = 360f,
        targetValue = 0f,
        animationSpec = infiniteRepeatable(tween(9000, easing = LinearEasing), RepeatMode.Restart),
        label = "ring2"
    )
    val pulse by infiniteTransition.animateFloat(
        initialValue = 0.88f,
        targetValue = 1.04f,
        animationSpec = infiniteRepeatable(tween(1800, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "pulse"
    )

    val activeAccent = when {
        isListening -> PulseGreen
        isProcessing -> WarningAmber
        isSpeaking -> NeonIce
        else -> HudCyan
    }

    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier.size(avatarSize + 44.dp),
            contentAlignment = Alignment.Center
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val radius = size.minDimension / 2f
                // Outer glowing halo
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(activeAccent.copy(alpha = 0.25f), Color.Transparent),
                        radius = radius * pulse
                    ),
                    radius = radius
                )
                // Outer segmented HUD ring
                rotate(ringRotation) {
                    val strokeW = 3.dp.toPx()
                    for (deg in 0 until 360 step 60) {
                        drawArc(
                            color = activeAccent,
                            startAngle = deg.toFloat(),
                            sweepAngle = 38f,
                            useCenter = false,
                            topLeft = Offset(6f, 6f),
                            size = Size(size.width - 12f, size.height - 12f),
                            style = Stroke(width = strokeW, cap = StrokeCap.Round)
                        )
                    }
                }
                // Inner counter-rotating tick ring
                rotate(innerRotation) {
                    val inset = 16.dp.toPx()
                    drawArc(
                        color = HudBlue.copy(alpha = 0.85f),
                        startAngle = 15f,
                        sweepAngle = 140f,
                        useCenter = false,
                        topLeft = Offset(inset, inset),
                        size = Size(size.width - inset * 2, size.height - inset * 2),
                        style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round)
                    )
                    drawArc(
                        color = activeAccent.copy(alpha = 0.7f),
                        startAngle = 195f,
                        sweepAngle = 135f,
                        useCenter = false,
                        topLeft = Offset(inset, inset),
                        size = Size(size.width - inset * 2, size.height - inset * 2),
                        style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round)
                    )
                }
            }

            Image(
                painter = painterResource(id = R.drawable.jani_avatar_hud),
                contentDescription = stringResource(R.string.jani_core_title),
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(avatarSize)
                    .clip(CircleShape)
                    .border(2.dp, activeAccent.copy(alpha = 0.85f), CircleShape)
            )
        }

        // Overlapping hexagonal JANI AI banner matching the reference image
        Column(
            modifier = Modifier
                .offset(y = (-24).dp)
                .widthInBanner()
                .clip(HexBannerShape)
                .background(
                    Brush.verticalGradient(
                        listOf(Color(0xEE082447), Color(0xEE041328))
                    )
                )
                .border(1.5.dp, activeAccent, HexBannerShape)
                .padding(horizontal = 28.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = stringResource(R.string.jani_core_title),
                style = MaterialTheme.typography.headlineMedium,
                color = Color.White,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = stringResource(R.string.jani_core_subtitle),
                style = MaterialTheme.typography.bodyMedium,
                color = NeonIce,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = stringResource(R.string.jani_core_motto),
                style = MaterialTheme.typography.labelSmall,
                color = HudCyan
            )
        }
    }
}

private fun Modifier.widthInBanner(): Modifier = this.padding(horizontal = 8.dp)

@Composable
fun HolographicGlobe(modifier: Modifier = Modifier) {
    val transition = rememberInfiniteTransition(label = "globe")
    val phase by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(5500, easing = LinearEasing), RepeatMode.Restart),
        label = "globe_phase"
    )

    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Canvas(modifier = Modifier.size(110.dp)) {
            val r = size.minDimension * 0.38f
            val cx = size.width / 2f
            val cy = size.height / 2f

            // Glow aura
            drawCircle(
                brush = Brush.radialGradient(
                    listOf(HudCyan.copy(alpha = 0.35f), HudBlue.copy(alpha = 0.1f), Color.Transparent),
                    center = Offset(cx, cy),
                    radius = r * 1.45f
                ),
                radius = r * 1.45f,
                center = Offset(cx, cy)
            )
            // Sphere outline
            drawCircle(
                color = HudCyan.copy(alpha = 0.85f),
                radius = r,
                center = Offset(cx, cy),
                style = Stroke(width = 1.6.dp.toPx())
            )
            // Latitude lines
            for (lat in listOf(-0.55f, 0f, 0.55f)) {
                val y = cy + r * lat
                val halfW = r * kotlin.math.sqrt((1f - lat * lat).coerceAtLeast(0f))
                drawOval(
                    color = HudCyan.copy(alpha = 0.45f),
                    topLeft = Offset(cx - halfW, y - 6f),
                    size = Size(halfW * 2f, 12f),
                    style = Stroke(width = 1.dp.toPx())
                )
            }
            // Animated rotating meridians
            for (i in 0..3) {
                val angle = ((phase + i * 0.25f) % 1f) * PI.toFloat()
                val rx = kotlin.math.abs(cos(angle)) * r
                drawOval(
                    color = NeonIce.copy(alpha = 0.55f),
                    topLeft = Offset(cx - rx, cy - r),
                    size = Size(rx * 2f, r * 2f),
                    style = Stroke(width = 1.1.dp.toPx())
                )
            }
            // Orbital ring
            rotate(degrees = -16f, pivot = Offset(cx, cy)) {
                drawOval(
                    color = HudCyan.copy(alpha = 0.6f),
                    topLeft = Offset(cx - r * 1.32f, cy - r * 0.28f),
                    size = Size(r * 2.64f, r * 0.56f),
                    style = Stroke(width = 1.2.dp.toPx())
                )
            }
        }
        // Projector base ring
        Box(
            modifier = Modifier
                .width(104.dp)
                .height(8.dp)
                .clip(CircleShape)
                .background(Brush.horizontalGradient(listOf(Color.Transparent, HudCyan.copy(alpha = 0.7f), Color.Transparent)))
        )
    }
}

@Composable
fun SystemStatusCard(
    telemetry: SystemTelemetry,
    modifier: Modifier = Modifier,
) {
    HoloPanel(title = "System Status", modifier = modifier) {
        TelemetryBarRow(icon = Icons.Default.Computer, label = "CPU Usage", percent = telemetry.cpuPercent)
        Spacer(Modifier.height(8.dp))
        TelemetryBarRow(icon = Icons.Default.Memory, label = "RAM Usage", percent = telemetry.ramPercent)
        Spacer(Modifier.height(8.dp))
        TelemetryBarRow(icon = Icons.Default.SdStorage, label = "Storage", percent = telemetry.storagePercent)
        Spacer(Modifier.height(10.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(Icons.Default.Wifi, contentDescription = null, tint = HudCyan, modifier = Modifier.size(16.dp))
                Text("Network", style = MaterialTheme.typography.bodyMedium, color = TextPrimary)
            }
            Text(
                text = String.format(Locale.US, "↑ %.1f  ↓ %.1f KB/s", telemetry.txKbps, telemetry.rxKbps),
                style = MaterialTheme.typography.labelSmall,
                color = NeonIce
            )
        }
        Spacer(Modifier.height(6.dp))
        NetworkSparkline(values = telemetry.networkHistory, modifier = Modifier.fillMaxWidth().height(34.dp))
    }
}

@Composable
private fun TelemetryBarRow(
    icon: ImageVector,
    label: String,
    percent: Int,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(icon, contentDescription = null, tint = HudCyan, modifier = Modifier.size(15.dp))
                Text(label, style = MaterialTheme.typography.bodyMedium, color = TextPrimary)
            }
            Text("$percent%", style = MaterialTheme.typography.labelMedium, color = NeonIce)
        }
        Spacer(Modifier.height(4.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(6.dp)
                .clip(RoundedCornerShape(3.dp))
                .background(Color(0xFF0A2A4D))
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth((percent / 100f).coerceIn(0.03f, 1f))
                    .height(6.dp)
                    .clip(RoundedCornerShape(3.dp))
                    .background(Brush.horizontalGradient(listOf(HudBlue, HudCyan)))
            )
        }
    }
}

@Composable
private fun NetworkSparkline(values: List<Float>, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        if (values.isEmpty()) return@Canvas
        val maxVal = (values.maxOrNull() ?: 1f).coerceAtLeast(10f)
        val stepX = size.width / (values.size - 1).coerceAtLeast(1)
        val path = Path()
        val fillPath = Path()
        values.forEachIndexed { idx, v ->
            val x = idx * stepX
            val y = size.height - ((v / maxVal).coerceIn(0f, 1f) * (size.height - 4f)) - 2f
            if (idx == 0) {
                path.moveTo(x, y)
                fillPath.moveTo(x, size.height)
                fillPath.lineTo(x, y)
            } else {
                path.lineTo(x, y)
                fillPath.lineTo(x, y)
            }
        }
        fillPath.lineTo(size.width, size.height)
        fillPath.close()
        drawPath(
            path = fillPath,
            brush = Brush.verticalGradient(listOf(HudCyan.copy(alpha = 0.28f), Color.Transparent))
        )
        drawPath(path = path, color = HudCyan, style = Stroke(width = 1.6.dp.toPx()))
    }
}

@Composable
fun ClockWeatherCard(
    weather: WeatherSnapshot,
    onRefreshWeather: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var nowMillis by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            nowMillis = System.currentTimeMillis()
            delay(1000L)
        }
    }
    val timeStr = remember(nowMillis) {
        SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(nowMillis))
    }
    val dateStr = remember(nowMillis) {
        SimpleDateFormat("EEE, dd MMM yyyy", Locale.getDefault()).format(Date(nowMillis))
    }

    HoloPanel(modifier = modifier) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = timeStr,
                    style = MaterialTheme.typography.headlineMedium,
                    color = Color.White,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = dateStr,
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextSecondary
                )
            }
            Column(
                horizontalAlignment = Alignment.End,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(onClick = onRefreshWeather)
                    .padding(4.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Icon(
                        imageVector = if (weather.isNight) Icons.Default.NightsStay else Icons.Default.WbSunny,
                        contentDescription = "Weather",
                        tint = NeonIce,
                        modifier = Modifier.size(22.dp)
                    )
                    Text(
                        text = weather.temperatureC?.let { "${it}°C" } ?: "--°C",
                        style = MaterialTheme.typography.titleLarge,
                        color = Color.White
                    )
                }
                Text(
                    text = weather.condition,
                    style = MaterialTheme.typography.labelSmall,
                    color = TextSecondary
                )
                Text(
                    text = weather.locationLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = HudCyan,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
fun AiCoreCard(
    usingCustomKey: Boolean,
    isProcessing: Boolean,
    modifier: Modifier = Modifier,
) {
    HoloPanel(modifier = modifier) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(46.dp)
                    .clip(CircleShape)
                    .background(DeepPanel)
                    .border(1.5.dp, HudCyan, CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.Psychology,
                    contentDescription = "AI Core",
                    tint = HudCyan,
                    modifier = Modifier.size(26.dp)
                )
            }
            Column {
                Text("AI Core", style = MaterialTheme.typography.titleMedium, color = NeonIce)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = if (isProcessing) "Status: Thinking" else "Status: Online",
                        style = MaterialTheme.typography.bodyMedium,
                        color = TextPrimary
                    )
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(if (isProcessing) WarningAmber else PulseGreen)
                    )
                }
                Text(
                    text = if (usingCustomKey) "Model: Personal API Key" else "Model: JANI-Gemini",
                    style = MaterialTheme.typography.labelMedium,
                    color = TextSecondary
                )
                Text(
                    text = "Mode: Intelligent",
                    style = MaterialTheme.typography.labelSmall,
                    color = HudCyan
                )
            }
        }
    }
}

@Composable
fun RecentActivityCard(
    activities: List<ActivityLog>,
    modifier: Modifier = Modifier,
) {
    HoloPanel(title = "Recent Activity", modifier = modifier) {
        if (activities.isEmpty()) {
            Text(
                text = "Awaiting first voice or system command...",
                style = MaterialTheme.typography.bodyMedium,
                color = TextMuted
            )
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                activities.take(4).forEach { item ->
                    val icon = when (ActivityCategory.fromRaw(item.category)) {
                        ActivityCategory.VOICE -> Icons.Default.Mic
                        ActivityCategory.SYSTEM -> Icons.Default.SettingsInputAntenna
                        ActivityCategory.MEMORY -> Icons.Default.Memory
                        ActivityCategory.IMAGE -> Icons.Default.Cloud
                        ActivityCategory.AUTH -> Icons.Default.Language
                        ActivityCategory.AI -> Icons.Default.Psychology
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(icon, contentDescription = null, tint = HudCyan, modifier = Modifier.size(16.dp))
                            Text(
                                text = item.title,
                                style = MaterialTheme.typography.bodyMedium,
                                color = TextPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = formatRelativeTime(item.createdAt?.toDate()?.time),
                            style = MaterialTheme.typography.labelSmall,
                            color = TextMuted
                        )
                    }
                }
            }
        }
    }
}

private fun formatRelativeTime(millis: Long?): String {
    if (millis == null) return "just now"
    val diffSec = ((System.currentTimeMillis() - millis) / 1000L).coerceAtLeast(0L)
    return when {
        diffSec < 60 -> "${diffSec}s ago"
        diffSec < 3600 -> "${diffSec / 60}m ago"
        diffSec < 86400 -> "${diffSec / 3600}h ago"
        else -> "${diffSec / 86400}d ago"
    }
}

@Composable
fun QuickActionsCard(
    onStartVoice: () -> Unit,
    onOpenVoiceChat: () -> Unit,
    onSearchWeb: () -> Unit,
    onOpenSystemControl: () -> Unit,
    modifier: Modifier = Modifier,
) {
    HoloPanel(title = "Quick Actions", modifier = modifier) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            QuickActionButton(Icons.Default.Mic, "Start Voice Mode", onStartVoice, "quick_voice_btn")
            QuickActionButton(Icons.Default.Terminal, "Open Terminal", onOpenVoiceChat, "quick_terminal_btn")
            QuickActionButton(Icons.Default.Language, "Search Web", onSearchWeb, "quick_web_btn")
            QuickActionButton(Icons.Default.PowerSettingsNew, "System & Power", onOpenSystemControl, "quick_power_btn")
        }
    }
}

@Composable
private fun QuickActionButton(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    tag: String,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .minimumInteractiveComponentSize()
            .clip(RoundedCornerShape(8.dp))
            .background(GlassPanelLight)
            .border(1.dp, HudCyanDim, RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .testTag(tag)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Icon(icon, contentDescription = null, tint = HudCyan, modifier = Modifier.size(18.dp))
        Text(label, style = MaterialTheme.typography.bodyMedium, color = TextPrimary, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
fun HolographicWaveformBar(
    isListening: Boolean,
    continuousMode: Boolean = false,
    isArmed: Boolean = false,
    isSpeaking: Boolean,
    isProcessing: Boolean,
    rmsLevel: Float,
    statusBanner: String,
    onMicClick: () -> Unit,
    onStopSpeechClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val transition = rememberInfiniteTransition(label = "wave")
    val phase by transition.animateFloat(
        initialValue = 0f,
        targetValue = (2f * PI).toFloat(),
        animationSpec = infiniteRepeatable(tween(1400, easing = LinearEasing), RepeatMode.Restart),
        label = "wave_phase"
    )
    val micActive = isListening || continuousMode

    Column(
        modifier = modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            WaveBars(
                phase = phase,
                amplitude = if (isListening) (0.35f + rmsLevel * 0.65f) else if (continuousMode || isSpeaking || isProcessing) 0.45f else 0.18f,
                color = if (micActive) PulseGreen else HudCyan,
                modifier = Modifier
                    .weight(1f)
                    .height(38.dp)
            )

            Spacer(Modifier.width(12.dp))

            Box(
                modifier = Modifier
                    .size(58.dp)
                    .clip(CircleShape)
                    .background(
                        Brush.radialGradient(
                            if (micActive) listOf(PulseGreen, HudCyan) else listOf(HudCyan, HudBlue)
                        )
                    )
                    .border(2.dp, Color.White.copy(alpha = 0.85f), CircleShape)
                    .clickable(onClick = if (isSpeaking && !continuousMode) onStopSpeechClick else onMicClick)
                    .testTag("voice_mic_button"),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = when {
                        micActive -> Icons.Default.MicOff
                        isSpeaking -> Icons.Default.Stop
                        else -> Icons.Default.Mic
                    },
                    contentDescription = if (micActive) "Stop Continuous Listening" else "Start Always-On Voice Mode",
                    tint = VoidBlack,
                    modifier = Modifier.size(28.dp)
                )
            }

            Spacer(Modifier.width(12.dp))

            WaveBars(
                phase = phase + 1.2f,
                amplitude = if (isListening) (0.35f + rmsLevel * 0.65f) else if (continuousMode || isSpeaking || isProcessing) 0.45f else 0.18f,
                color = if (micActive) PulseGreen else HudCyan,
                modifier = Modifier
                    .weight(1f)
                    .height(38.dp)
            )
        }

        Spacer(Modifier.height(6.dp))

        Row(
            modifier = Modifier
                .clip(HexBannerShape)
                .background(DeepPanel)
                .border(1.dp, if (micActive) PulseGreen else HudCyanDim, HexBannerShape)
                .padding(horizontal = 22.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(if (micActive) PulseGreen else if (isProcessing) WarningAmber else HudCyan)
            )
            Text(
                text = when {
                    isArmed && isSpeaking -> "Ji sir, kya kaam hai?"
                    isSpeaking -> "Speaking (Say 'Stop' to pause)..."
                    isArmed -> "Ji sir, kya kaam hai? • Listening..."
                    continuousMode -> "Always Listening • No Beep (Tap to Stop)"
                    isListening -> "Listening..."
                    else -> statusBanner
                },
                style = MaterialTheme.typography.labelMedium,
                color = NeonIce,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun WaveBars(
    phase: Float,
    amplitude: Float,
    color: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        val barCount = 18
        val gap = size.width / barCount
        val barW = (gap * 0.48f).coerceAtLeast(2f)
        val midY = size.height / 2f
        for (i in 0 until barCount) {
            val wave = kotlin.math.abs(sin(phase + i * 0.45f))
            val h = (size.height * (0.16f + wave * amplitude * 0.8f)).coerceIn(4f, size.height)
            val x = i * gap + (gap - barW) / 2f
            drawLine(
                color = color.copy(alpha = 0.85f),
                start = Offset(x, midY - h / 2f),
                end = Offset(x, midY + h / 2f),
                strokeWidth = barW,
                cap = StrokeCap.Round
            )
        }
    }
}

@Composable
fun VoiceGenderTogglePill(
    voiceGender: String,
    onSelectGender: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val isFemale = voiceGender.equals("female", ignoreCase = true)
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(DeepPanel)
            .border(1.dp, HudCyanDim, RoundedCornerShape(14.dp))
            .padding(2.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        listOf("male" to "Male", "female" to "Female").forEach { (key, label) ->
            val selected = (key == "female") == isFemale
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(11.dp))
                    .background(if (selected) HudCyan else Color.Transparent)
                    .clickable { onSelectGender(key) }
                    .testTag("voice_gender_${key}_chip")
                    .padding(horizontal = 10.dp, vertical = 5.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (selected) VoidBlack else TextSecondary,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                )
            }
        }
    }
}

@Composable
fun VoiceVerifyBadgeChip(
    isEnrolled: Boolean,
    lockEnabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val active = isEnrolled && lockEnabled
    val borderColor = when {
        active -> PulseGreen
        isEnrolled -> HudCyan
        else -> WarningAmber
    }
    val textColor = when {
        active -> PulseGreen
        isEnrolled -> NeonIce
        else -> WarningAmber
    }
    val label = when {
        active -> "Owner Lock"
        isEnrolled -> "Voice Ready"
        else -> "Verify Voice"
    }
    Row(
        modifier = modifier
            .minimumInteractiveComponentSize()
            .clip(RoundedCornerShape(14.dp))
            .background(DeepPanel)
            .border(1.dp, borderColor, RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .testTag("hud_voice_verify_chip")
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Icon(
            imageVector = Icons.Default.VerifiedUser,
            contentDescription = "Voice Verification Status",
            tint = borderColor,
            modifier = Modifier.size(14.dp)
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = textColor,
            fontWeight = FontWeight.Bold,
            maxLines = 1
        )
    }
}

