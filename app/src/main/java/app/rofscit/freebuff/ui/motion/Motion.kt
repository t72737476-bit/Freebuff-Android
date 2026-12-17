package app.rofscit.freebuff.ui.motion

import androidx.compose.animation.ContentTransform
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import kotlinx.coroutines.delay

/**
 * Gerakan ala Lenis, diadaptasi native: semua springy, hanya transform/alpha
 * (ringan untuk HP kelas bawah). Tidak ada animasi layout selain
 * animateContentSize untuk blok collapsible.
 */

/** Spring utama: sedikit membal, terasa "hidup". */
fun <T> fbSpring(stiffness: Float = 320f) = spring<T>(
    dampingRatio = 0.55f,
    stiffness = stiffness,
)

/** Tombol menyusut halus saat ditekan lalu membal kembali. */
@Composable
fun Modifier.pressScale(
    interactionSource: InteractionSource,
    pressedScale: Float = 0.96f,
): Modifier {
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) pressedScale else 1f,
        animationSpec = spring(dampingRatio = 0.55f, stiffness = 420f),
        label = "pressScale",
    )
    return this.graphicsLayer {
        scaleX = scale
        scaleY = scale
    }
}

/** Kartu/baris masuk berurutan: fade + naik, delay per index. */
@Composable
fun Modifier.staggerIn(index: Int, stepMs: Long = 45L): Modifier {
    val progress = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        delay(index * stepMs)
        progress.animateTo(1f, spring(dampingRatio = 0.7f, stiffness = 300f))
    }
    return this.graphicsLayer {
        alpha = progress.value
        translationY = (1f - progress.value) * 28f
    }
}

/** Bubble chat / elemen baru: pop kecil saat muncul. */
@Composable
fun Modifier.popIn(): Modifier {
    val progress = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        progress.animateTo(1f, spring(dampingRatio = 0.55f, stiffness = 380f))
    }
    return this.graphicsLayer {
        alpha = progress.value.coerceIn(0f, 1f)
        val s = 0.92f + 0.08f * progress.value
        scaleX = s
        scaleY = s
        translationY = (1f - progress.value) * 14f
    }
}

/** Transisi antar layar: slide + fade spring. direction: +1 maju, -1 mundur. */
fun screenTransition(direction: Int): ContentTransform {
    val dir = if (direction >= 0) 1 else -1
    return (slideInHorizontally(
        animationSpec = spring(dampingRatio = 0.85f, stiffness = 320f),
        initialOffsetX = { full -> dir * full / 4 },
    ) + fadeIn(animationSpec = tween(220))) togetherWith
        (slideOutHorizontally(
            animationSpec = spring(dampingRatio = 0.9f, stiffness = 320f),
            targetOffsetX = { full -> -dir * full / 6 },
        ) + fadeOut(animationSpec = tween(180)))
}

/** Fraksi batang staircase yang tumbuh dengan spring (delay per batang). */
@Composable
fun animatedBarFraction(target: Float, index: Int): Float {
    val anim = remember { Animatable(0f) }
    LaunchedEffect(target) {
        delay(index * 60L)
        anim.animateTo(target, spring(dampingRatio = 0.55f, stiffness = 260f))
    }
    return anim.value
}

/** Rotasi chevron collapsible. */
@Composable
fun Modifier.chevronRotate(expanded: Boolean): Modifier {
    val rotation by animateFloatAsState(
        targetValue = if (expanded) 90f else 0f,
        animationSpec = spring(dampingRatio = 0.6f, stiffness = 380f),
        label = "chevron",
    )
    return graphicsLayer { rotationZ = rotation }
}


/** Spring umum untuk indikator meluncur dsb. */
val PillSpring = spring<androidx.compose.ui.unit.Dp>(
    dampingRatio = 0.6f,
    stiffness = Spring.StiffnessMediumLow,
)
