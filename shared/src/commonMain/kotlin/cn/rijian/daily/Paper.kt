package cn.rijian.daily

import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.*
import cn.rijian.daily.resources.*
import org.jetbrains.compose.resources.Font
import org.jetbrains.compose.resources.painterResource
import kotlin.math.*
import kotlin.random.Random

internal val Ink = Color(0xFF2B2721)
internal val Paper = Color(0xFFFAF4EA)
internal val Secondary = Color(0xFF73685A)
internal val Cinnabar = Color(0xFFAD371D)
internal val Rule = Color(0x242B2721)

@Composable
fun MoonLake(modifier: Modifier) {
    Image(painterResource(Res.drawable.moon_lake), "月下湖畔", modifier, contentScale = ContentScale.Crop)
}

@Composable
internal fun PaperTheme(content: @Composable () -> Unit) {
    val song = FontFamily(Font(Res.font.song))
    fun type(size: Int, spacing: Float = 0f) = TextStyle(fontFamily = song, fontSize = size.sp,
        lineHeight = (size * 1.4).sp, letterSpacing = spacing.sp)
    val fonts = Typography(
        displayLarge = type(54), displayMedium = type(46), displaySmall = type(38),
        headlineLarge = type(32, 2f), headlineMedium = type(28, 2f), headlineSmall = type(23, 1f),
        titleLarge = type(20, 1f), titleMedium = type(17), titleSmall = type(14),
        bodyLarge = type(16), bodyMedium = type(14), bodySmall = type(12),
        labelLarge = type(14), labelMedium = type(12), labelSmall = type(11)
    )
    val colors = lightColorScheme(
        primary = Ink, onPrimary = Paper, secondary = Secondary, onSecondary = Paper,
        tertiary = Cinnabar, background = Paper, onBackground = Ink, surface = Paper,
        surfaceTint = Paper, onSurface = Ink, onSurfaceVariant = Secondary,
        surfaceVariant = Color(0xFFEFE7D9), primaryContainer = Color(0xFFE8DFCE),
        onPrimaryContainer = Ink, secondaryContainer = Color(0xFFECE2D1), onSecondaryContainer = Ink,
        surfaceContainer = Paper, surfaceContainerHigh = Color(0xFFFFFAF2),
        outline = Color(0xFF9A8D78), outlineVariant = Rule, error = Cinnabar
    )
    MaterialTheme(colors, typography = fonts) {
        Box(Modifier.fillMaxSize().background(Paper).drawWithCache {
            val random = Random(16)
            val grain = List(12000) { Offset(random.nextFloat() * size.width, random.nextFloat() * size.height) }
            val wash = Brush.radialGradient(listOf(Color(0x30FFFFFF), Color(0x0ED2B577)),
                Offset(size.width * .3f, size.height * .35f), size.maxDimension * .92f)
            onDrawBehind {
                drawRect(wash)
                drawPoints(grain, PointMode.Points, Color(0x0E8C6844), .56.dp.toPx())
            }
        }) {
            CompositionLocalProvider(LocalContentColor provides Ink) {
                ProvideTextStyle(fonts.bodyMedium, content)
            }
        }
    }
}

@Composable
internal fun Seal(text: String, modifier: Modifier = Modifier) {
    Box(modifier.background(Cinnabar, RoundedCornerShape(3.dp)).padding(1.5.dp)
        .border(.6.dp, Paper.copy(.86f), RoundedCornerShape(2.dp)).padding(2.dp),
        contentAlignment = Alignment.Center) {
        Text(text, fontSize = 13.sp, lineHeight = 14.sp, color = Paper, textAlign = TextAlign.Center)
    }
}

@Composable
internal fun Waves(modifier: Modifier) {
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        repeat(3) { i ->
            val offset = i * h * .1f
            val wave = Path().apply {
                moveTo(w * i * .1f, h * .48f + offset)
                cubicTo(.39f*w, -.53f*h + offset, .55f*w, h * 1.58f - offset, w * (1f - .045f*i), .38f*h + offset)
                cubicTo(.58f*w, h * 1.47f - offset, .39f*w, -.47f*h + offset, w*i*.1f, h*.48f+offset)
            }
            drawPath(wave, Secondary.copy(.76f - i * .19f))
        }
    }
}

@Composable
internal fun MoonIntro(finished: () -> Unit) {
    val clock = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        withFrameNanos { }
        clock.animateTo(1f, tween(1780, easing = LinearEasing))
        finished()
    }
    fun progress(from: Float, to: Float) = ((clock.value - from) / (to - from)).coerceIn(0f, 1f)
    BoxWithConstraints(Modifier.fillMaxSize().graphicsLayer { alpha = 1f - progress(.81f, 1f) }
        .background(Paper).clickable(interactionSource = null, indication = null, onClick = finished)) {
        Canvas(Modifier.align(Alignment.Center).offset(y = -maxHeight * .205f)
            .size(maxWidth * .30f).graphicsLayer {
                alpha = progress(0f, .23f)
                rotationZ = 7f * sin(clock.value * 2f * PI.toFloat()) * (1f - clock.value)
            }) {
            val w = size.width
            val moon = Path().apply {
                moveTo(.33f*w, .045f*w)
                cubicTo(-.13f*w, .43f*w, .38f*w, 1.22f*w, .96f*w, .82f*w)
                cubicTo(.34f*w, 1.03f*w, .03f*w, .40f*w, .33f*w, .045f*w)
            }
            drawPath(moon, Secondary.copy(.78f), style = Stroke(.48.dp.toPx()))
        }
        Column(Modifier.align(Alignment.Center).offset(y = -maxHeight * .01f),
            horizontalAlignment = Alignment.CenterHorizontally) {
            Text("日 笺", fontSize = 70.sp, lineHeight = 96.sp, letterSpacing = 3.sp,
                modifier = Modifier.graphicsLayer { alpha = progress(.09f, .37f) })
            Text("RIJIAN · 记录生活的每一个维度", fontSize = 11.sp, letterSpacing = 2.sp,
                modifier = Modifier.graphicsLayer { alpha = progress(.24f, .48f) })
        }
        Waves(Modifier.align(Alignment.Center).offset(y = maxHeight * .13f).width(maxWidth * .54f).height(32.dp)
            .drawWithContent {
                clipRect(right = size.width * progress(.27f, .59f)) { this@drawWithContent.drawContent() }
            })
        Seal("日\n笺", Modifier.align(Alignment.BottomEnd).padding(end = maxWidth * .18f, bottom = maxHeight * .14f)
            .graphicsLayer {
                val settle = progress(.47f, .68f)
                alpha = settle
                scaleX = 1f + .25f * (1f - settle)
                scaleY = scaleX
                translationY = -16.dp.toPx() * (1f - settle) * (1f - settle)
                rotationZ = -3f
            })
    }
}
