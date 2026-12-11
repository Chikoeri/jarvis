package com.jarvis.app.ui.avatar

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import com.jarvis.app.service.SessionBus
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * The living avatar (spec 11.1): a 2D character drawn with Jetpack Compose Canvas. Five states,
 * mouth driven by the real playback amplitude (SessionBus.amplitudeSource -> AudioPlayer.amplitude).
 * It animates on Compose's own frame clock on the main thread; the agent loop runs on background
 * dispatchers and never waits for a frame.
 */
@Composable
fun Avatar(modifier: Modifier = Modifier, state: AvatarState? = null) {
    val busState by SessionBus.avatar.collectAsState()
    val s = state ?: busState
    val time = remember { mutableLongStateOf(0L) }
    val mouth = remember { mutableFloatStateOf(0f) }
    val envelope = remember { MouthEnvelope() }
    val current by rememberUpdatedState(s)

    LaunchedEffect(Unit) {
        while (true) {
            withFrameNanos { now ->
                time.longValue = now
                mouth.floatValue = envelope.update(if (current == AvatarState.SPEAKING) SessionBus.amplitudeSource() else 0f)
            }
        }
    }

    Canvas(modifier = modifier) {
        val t = time.longValue / 1_000_000_000.0
        drawCharacter(s, t, mouth.floatValue)
    }
}

private val Face = Color(0xFF00E5FF)
private val FaceDeep = Color(0xFF0091EA)
private val Ink = Color(0xFF000000)
private val Glow = Color(0x5500E5FF)

private fun DrawScope.drawCharacter(state: AvatarState, t: Double, mouthOpen: Float) {
    val w = size.width
    val h = size.height
    val r = minOf(w, h) * 0.38f
    val breathe = (sin(t * 2.0) * 0.015).toFloat()
    val bob = when (state) {
        AvatarState.SPEAKING -> (sin(t * 9.0) * r * 0.02 * mouthOpen).toFloat()
        AvatarState.IDLE -> (sin(t * 1.4) * r * 0.03).toFloat()
        else -> (sin(t * 2.2) * r * 0.015).toFloat()
    }
    val c = Offset(w / 2, h / 2 + bob)
    val rr = r * (1f + breathe)

    // presence glow / listening pulse
    when (state) {
        AvatarState.LISTENING -> {
            val p = ((t * 1.2) % 1.0).toFloat()
            drawCircle(Face.copy(alpha = (1f - p) * 0.5f), radius = rr * (1.05f + p * 0.35f), center = c, style = Stroke(width = rr * 0.05f))
        }
        else -> drawCircle(Glow, radius = rr * 1.12f, center = c)
    }

    // head
    drawCircle(Brush.radialGradient(listOf(Face, FaceDeep), center = c - Offset(rr * 0.3f, rr * 0.35f), radius = rr * 1.6f), radius = rr, center = c)

    // eyes: look at the user; glance while thinking / working; blink every few seconds
    val blinkPhase = (t % 4.2)
    val blink = if (blinkPhase < 0.12) (1.0 - kotlin.math.abs(blinkPhase - 0.06) / 0.06).toFloat() else 0f
    val look = when (state) {
        AvatarState.THINKING -> Offset(rr * 0.08f, -rr * 0.10f)
        AvatarState.WORKING -> Offset((sin(t * 1.6) * rr * 0.12).toFloat(), rr * 0.04f)
        else -> Offset(0f, 0f)
    }
    val eyeY = c.y - rr * 0.18f
    val eyeDx = rr * 0.36f
    val eyeW = rr * 0.22f
    val eyeH = rr * 0.30f * (1f - blink * 0.92f)
    for (sx in listOf(-1f, 1f)) {
        val ec = Offset(c.x + sx * eyeDx + look.x, eyeY + look.y)
        drawRoundRect(Ink, topLeft = Offset(ec.x - eyeW / 2, ec.y - eyeH / 2), size = Size(eyeW, eyeH), cornerRadius = CornerRadius(eyeW / 2, eyeW / 2))
        if (eyeH > eyeW * 0.6f) drawCircle(Color.White, radius = eyeW * 0.16f, center = Offset(ec.x + eyeW * 0.15f, ec.y - eyeH * 0.2f))
    }

    // cheeks
    drawCircle(Color(0x33FF4081), radius = rr * 0.12f, center = Offset(c.x - rr * 0.58f, c.y + rr * 0.12f))
    drawCircle(Color(0x33FF4081), radius = rr * 0.12f, center = Offset(c.x + rr * 0.58f, c.y + rr * 0.12f))

    // mouth
    val mouthY = c.y + rr * 0.30f
    val mw = rr * 0.42f
    when (state) {
        AvatarState.SPEAKING -> {
            val open = rr * (0.04f + 0.30f * mouthOpen)
            drawRoundRect(Ink, topLeft = Offset(c.x - mw / 2, mouthY - open / 2), size = Size(mw, open), cornerRadius = CornerRadius(mw / 2, open / 2))
            if (mouthOpen > 0.35f) drawRoundRect(Color(0xFFFF5370), topLeft = Offset(c.x - mw * 0.28f, mouthY), size = Size(mw * 0.56f, open * 0.4f), cornerRadius = CornerRadius(mw, mw))
        }
        AvatarState.THINKING -> {
            drawLine(Ink, Offset(c.x - mw * 0.3f, mouthY), Offset(c.x + mw * 0.25f, mouthY - rr * 0.03f), strokeWidth = rr * 0.06f)
        }
        AvatarState.LISTENING -> drawCircle(Ink, radius = rr * 0.07f, center = Offset(c.x, mouthY))
        else -> {
            val smile = Path().apply {
                moveTo(c.x - mw / 2, mouthY - rr * 0.02f)
                quadraticTo(c.x, mouthY + rr * 0.16f, c.x + mw / 2, mouthY - rr * 0.02f)
            }
            drawPath(smile, Ink, style = Stroke(width = rr * 0.06f))
        }
    }

    // state accents
    when (state) {
        AvatarState.THINKING -> for (i in 0 until 3) {
            val a = t * 2.4 + i * 2 * PI / 3
            drawCircle(Face, radius = rr * 0.07f, center = Offset(c.x + (cos(a) * rr * 1.3).toFloat(), c.y - rr * 1.05f + (sin(a) * rr * 0.18).toFloat()))
        }
        AvatarState.WORKING -> {
            val start = ((t * 220) % 360).toFloat()
            drawArc(Face, startAngle = start, sweepAngle = 90f, useCenter = false, topLeft = Offset(c.x - rr * 1.22f, c.y - rr * 1.22f), size = Size(rr * 2.44f, rr * 2.44f), style = Stroke(width = rr * 0.07f))
            drawArc(Face.copy(alpha = 0.5f), startAngle = start + 180f, sweepAngle = 60f, useCenter = false, topLeft = Offset(c.x - rr * 1.22f, c.y - rr * 1.22f), size = Size(rr * 2.44f, rr * 2.44f), style = Stroke(width = rr * 0.07f))
        }
        else -> {}
    }
}
