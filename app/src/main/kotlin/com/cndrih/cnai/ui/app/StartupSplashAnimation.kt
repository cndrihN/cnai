package com.cndrih.cnai.ui.app

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.airbnb.lottie.compose.LottieAnimation
import com.airbnb.lottie.compose.LottieCompositionSpec
import com.airbnb.lottie.compose.animateLottieCompositionAsState
import com.airbnb.lottie.compose.rememberLottieComposition
import com.cndrih.cnai.R
import kotlinx.coroutines.delay

private val CnaiSplashGreen = Color(0xFF13C995)
private const val SPLASH_ANIMATION_LOAD_FALLBACK_MS = 4_000L
private const val SPLASH_ANIMATION_END_HOLD_MS = 120L

/**
 * Android 11 fallback splash. Android 12+ uses the native animated splash configured in the
 * activity theme, so this Compose layer is deliberately not shown there.
 *
 * The Android 11 platform has no SplashScreen API; the local Lottie asset supplies the branded
 * startup animation on that version.
 */
@Composable
internal fun StartupSplashAnimation(
    onFinished: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val composition by rememberLottieComposition(
        spec = LottieCompositionSpec.Asset("animations/cnai-icon-animated.json"),
    )
    val progress by animateLottieCompositionAsState(
        composition = composition,
        iterations = 1,
    )

    // Never leave the user on a blank splash if a future asset/library change prevents parsing.
    LaunchedEffect(composition) {
        if (composition == null) {
            delay(SPLASH_ANIMATION_LOAD_FALLBACK_MS)
            onFinished()
        }
    }
    LaunchedEffect(composition, progress) {
        if (composition != null && progress >= 1f) {
            delay(SPLASH_ANIMATION_END_HOLD_MS)
            onFinished()
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(CnaiSplashGreen)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = {},
            ),
        contentAlignment = Alignment.Center,
    ) {
        if (composition == null) {
            Image(
                painter = painterResource(R.drawable.ic_cnai_splash_foreground),
                contentDescription = null,
                modifier = Modifier.size(224.dp),
                contentScale = ContentScale.Fit,
            )
        } else {
            LottieAnimation(
                composition = composition,
                progress = { progress },
                modifier = Modifier.size(280.dp),
            )
        }
    }
}
