package com.talkora.ui.ads

import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.google.android.gms.ads.nativead.MediaView
import com.google.android.gms.ads.nativead.NativeAd
import com.google.android.gms.ads.nativead.NativeAdView
import com.talkora.core.contracts.NativeAdPlacement
import com.talkora.ui.icons.TalkoraIcons
import com.talkora.ui.theme.TalkoraTheme
import kotlin.math.roundToInt

/** Fetches (and subscribes to) a preloaded NativeAd for Stories or Channels. */
@Composable
fun rememberNativeAd(placement: NativeAdPlacement, slot: Int): NativeAd? {
    val ads = LocalAds.current
    val enabled = ads.status.nativeEnabled(placement) && ads.engine?.isEnabledInBuild == true
    val engine = ads.engine
    LaunchedEffect(enabled, engine, placement, slot) {
        if (enabled && engine != null) engine.ensureNativeAd(placement, slot)
    }
    if (!enabled || engine == null) return null
    val map by engine.nativeAdsFlow.collectAsState()
    return map[placement to slot]
}

private fun dp(context: Context, value: Float): Int =
    TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value, context.resources.displayMetrics).roundToInt()

private fun pillDrawable(fillArgb: Int, radiusPx: Float, strokeArgb: Int? = null, strokePx: Int = 0): GradientDrawable =
    GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = radiusPx
        setColor(fillArgb)
        if (strokeArgb != null && strokePx > 0) setStroke(strokePx, strokeArgb)
    }

/**
 * Blended native post card inside a public Channel feed (never shown in private or group chats).
 * Clearly labelled "Ad" per AdMob native ad guidelines.
 */
@Composable
fun ChannelNativeAdCard(
    slot: Int,
    modifier: Modifier = Modifier,
) {
    val nativeAd = rememberNativeAd(NativeAdPlacement.CHANNELS, slot) ?: return
    val colors = TalkoraTheme.colors
    val cardBg = colors.surfaceElevated.toArgb()
    val border = colors.surfaceBorder.toArgb()
    val textPrimary = colors.textPrimary.toArgb()
    val textSecondary = colors.textSecondary.toArgb()
    val accent = colors.accent.toArgb()
    val onAccent = colors.onAccent.toArgb()
    val badgeBg = colors.accentSoft.toArgb()

    AndroidView(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 8.dp),
        factory = { ctx ->
            NativeAdView(ctx).apply {
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                )
                val container = LinearLayout(ctx).apply {
                    orientation = LinearLayout.VERTICAL
                    val pad = dp(ctx, 14f)
                    setPadding(pad, pad, pad, pad)
                    background = pillDrawable(cardBg, dp(ctx, 20f).toFloat(), border, dp(ctx, 1f))
                }

                // Header: icon + advertiser + clear "Ad" badge
                val header = LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    ).apply { bottomMargin = dp(ctx, 10f) }
                }
                val icon = ImageView(ctx).apply {
                    val sz = dp(ctx, 34f)
                    layoutParams = LinearLayout.LayoutParams(sz, sz).apply { marginEnd = dp(ctx, 10f) }
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    clipToOutline = true
                    background = pillDrawable(badgeBg, dp(ctx, 17f).toFloat())
                }
                val headerText = LinearLayout(ctx).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                }
                val headline = TextView(ctx).apply {
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(textPrimary)
                    maxLines = 2
                    ellipsize = TextUtils.TruncateAt.END
                }
                val advertiser = TextView(ctx).apply {
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                    setTextColor(textSecondary)
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                }
                headerText.addView(headline)
                headerText.addView(advertiser)

                val adTag = TextView(ctx).apply {
                    text = "Ad"
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(accent)
                    background = pillDrawable(badgeBg, dp(ctx, 8f).toFloat())
                    val pH = dp(ctx, 8f)
                    val pV = dp(ctx, 3f)
                    setPadding(pH, pV, pH, pV)
                }
                header.addView(icon)
                header.addView(headerText)
                header.addView(adTag)
                container.addView(header)

                val media = MediaView(ctx).apply {
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        dp(ctx, 180f),
                    ).apply { bottomMargin = dp(ctx, 10f) }
                }
                container.addView(media)

                val body = TextView(ctx).apply {
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                    setTextColor(textSecondary)
                    maxLines = 3
                    ellipsize = TextUtils.TruncateAt.END
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    ).apply { bottomMargin = dp(ctx, 12f) }
                }
                container.addView(body)

                val cta = Button(ctx).apply {
                    isAllCaps = false
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(onAccent)
                    minHeight = 0
                    minimumHeight = 0
                    val pV = dp(ctx, 10f)
                    setPadding(dp(ctx, 16f), pV, dp(ctx, 16f), pV)
                    background = pillDrawable(accent, dp(ctx, 14f).toFloat())
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    )
                }
                container.addView(cta)

                addView(container)
                this.iconView = icon
                this.headlineView = headline
                this.advertiserView = advertiser
                this.mediaView = media
                this.bodyView = body
                this.callToActionView = cta
            }
        },
        update = { view ->
            (view.headlineView as? TextView)?.apply {
                text = nativeAd.headline.orEmpty()
                setTextColor(textPrimary)
            }
            (view.advertiserView as? TextView)?.apply {
                val adv = nativeAd.advertiser
                text = adv.orEmpty()
                visibility = if (adv.isNullOrBlank()) View.GONE else View.VISIBLE
                setTextColor(textSecondary)
            }
            (view.bodyView as? TextView)?.apply {
                val b = nativeAd.body
                text = b.orEmpty()
                visibility = if (b.isNullOrBlank()) View.GONE else View.VISIBLE
                setTextColor(textSecondary)
            }
            (view.iconView as? ImageView)?.apply {
                val drawable = nativeAd.icon?.drawable
                if (drawable != null) {
                    setImageDrawable(drawable)
                    visibility = View.VISIBLE
                } else {
                    visibility = View.GONE
                }
            }
            view.mediaView?.apply {
                val content = nativeAd.mediaContent
                if (content != null && (content.hasVideoContent() || content.mainImage != null)) {
                    mediaContent = content
                    visibility = View.VISIBLE
                } else {
                    visibility = View.GONE
                }
            }
            (view.callToActionView as? Button)?.apply {
                val label = nativeAd.callToAction
                text = label ?: "Learn more"
                visibility = if (label.isNullOrBlank()) View.GONE else View.VISIBLE
                background = pillDrawable(accent, dp(context, 14f).toFloat())
                setTextColor(onAccent)
            }
            view.setNativeAd(nativeAd)
        },
    )
}

/**
 * Full-screen dark Story Native Ad slide inserted between friends' stories inside StoryViewer.
 * Clearly marked "Ad".
 */
@Composable
fun StoryNativeAdSlide(
    nativeAd: NativeAd,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onClose: () -> Unit,
) {
    val progress = remember(nativeAd) { Animatable(0f) }
    LaunchedEffect(nativeAd) {
        progress.animateTo(1f, tween(durationMillis = 7_000, easing = LinearEasing))
        onNext()
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF0A0C12)),
    ) {
        AndroidView(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(top = 64.dp, bottom = 74.dp, start = 16.dp, end = 16.dp),
            factory = { ctx ->
                NativeAdView(ctx).apply {
                    layoutParams = ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT,
                    )
                    val col = LinearLayout(ctx).apply {
                        orientation = LinearLayout.VERTICAL
                        gravity = Gravity.CENTER_VERTICAL
                        layoutParams = FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT,
                        )
                    }

                    val media = MediaView(ctx).apply {
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            0,
                            1f,
                        ).apply { bottomMargin = dp(ctx, 18f) }
                    }
                    col.addView(media)

                    val meta = LinearLayout(ctx).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                        ).apply { bottomMargin = dp(ctx, 8f) }
                    }
                    val icon = ImageView(ctx).apply {
                        val sz = dp(ctx, 42f)
                        layoutParams = LinearLayout.LayoutParams(sz, sz).apply { marginEnd = dp(ctx, 12f) }
                        scaleType = ImageView.ScaleType.CENTER_CROP
                        clipToOutline = true
                        background = pillDrawable(0x33FFFFFF, dp(ctx, 21f).toFloat())
                    }
                    val titleCol = LinearLayout(ctx).apply {
                        orientation = LinearLayout.VERTICAL
                        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    }
                    val headline = TextView(ctx).apply {
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
                        setTypeface(null, Typeface.BOLD)
                        setTextColor(0xFFFFFFFF.toInt())
                        maxLines = 2
                        ellipsize = TextUtils.TruncateAt.END
                    }
                    val advertiser = TextView(ctx).apply {
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                        setTextColor(0xB8FFFFFF.toInt())
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                    }
                    titleCol.addView(headline)
                    titleCol.addView(advertiser)
                    meta.addView(icon)
                    meta.addView(titleCol)
                    col.addView(meta)

                    val body = TextView(ctx).apply {
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                        setTextColor(0xD9FFFFFF.toInt())
                        maxLines = 3
                        ellipsize = TextUtils.TruncateAt.END
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                        ).apply { bottomMargin = dp(ctx, 16f) }
                    }
                    col.addView(body)

                    val cta = Button(ctx).apply {
                        isAllCaps = false
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                        setTypeface(null, Typeface.BOLD)
                        setTextColor(0xFF0B0E14.toInt())
                        val pV = dp(ctx, 12f)
                        setPadding(dp(ctx, 20f), pV, dp(ctx, 20f), pV)
                        background = pillDrawable(0xFFFFFFFF.toInt(), dp(ctx, 24f).toFloat())
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                        )
                    }
                    col.addView(cta)

                    addView(col)
                    this.mediaView = media
                    this.iconView = icon
                    this.headlineView = headline
                    this.advertiserView = advertiser
                    this.bodyView = body
                    this.callToActionView = cta
                }
            },
            update = { view ->
                (view.headlineView as? TextView)?.text = nativeAd.headline.orEmpty()
                (view.advertiserView as? TextView)?.apply {
                    text = nativeAd.advertiser ?: "Ad"
                }
                (view.bodyView as? TextView)?.apply {
                    val b = nativeAd.body
                    text = b.orEmpty()
                    visibility = if (b.isNullOrBlank()) View.GONE else View.VISIBLE
                }
                (view.iconView as? ImageView)?.apply {
                    val d = nativeAd.icon?.drawable
                    if (d != null) {
                        setImageDrawable(d)
                        visibility = View.VISIBLE
                    } else {
                        visibility = View.GONE
                    }
                }
                view.mediaView?.apply {
                    val content = nativeAd.mediaContent
                    if (content != null) mediaContent = content
                }
                (view.callToActionView as? Button)?.apply {
                    text = nativeAd.callToAction ?: "Learn more"
                }
                view.setNativeAd(nativeAd)
            },
        )

        // Top progress bar + clear "Ad" label + Close button
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.TopCenter)
                .background(Brush.verticalGradient(listOf(Color(0xAA000000), Color.Transparent)))
                .statusBarsPadding()
                .padding(horizontal = 14.dp, vertical = 10.dp),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(2.5.dp)
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.28f)),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(progress.value.coerceIn(0f, 1f))
                        .height(2.5.dp)
                        .clip(CircleShape)
                        .background(Color.White),
                )
            }
            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(Color.White.copy(alpha = 0.2f))
                            .padding(horizontal = 8.dp, vertical = 3.dp),
                    ) {
                        Text("Ad", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                    nativeAd.advertiser?.takeIf { it.isNotBlank() }?.let { adv ->
                        Text(
                            text = adv,
                            color = Color.White.copy(alpha = 0.9f),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }
                IconButton(onClick = onClose, modifier = Modifier.size(34.dp)) {
                    Icon(TalkoraIcons.Close, contentDescription = "Close", tint = Color.White)
                }
            }
        }

        // Bottom Back / Next story controls
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(horizontal = 18.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(20.dp))
                    .background(Color.White.copy(alpha = 0.14f))
                    .clickable(onClick = onPrevious)
                    .padding(horizontal = 16.dp, vertical = 9.dp),
            ) {
                Text("Previous", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium)
            }
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(20.dp))
                    .background(Color.White.copy(alpha = 0.22f))
                    .clickable(onClick = onNext)
                    .padding(horizontal = 18.dp, vertical = 9.dp),
            ) {
                Text("Next story →", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}
