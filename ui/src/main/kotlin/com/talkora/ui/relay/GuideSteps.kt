package com.talkora.ui.relay

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil3.compose.AsyncImage
import com.talkora.core.contracts.GuideStep
import com.talkora.ui.theme.TalkoraTheme

internal fun thumbnailLabel(index: Int, caption: String): String =
    if (caption.isBlank()) "${index + 1}" else "${index + 1}. $caption"

internal fun pagerLabel(index: Int, total: Int): String = "Step ${index + 1} of $total"

/** The screens to tap, in order, under a Relay AI answer. Tapping one opens them full screen. */
@Composable
internal fun GuideStepsPart(steps: List<GuideStep>) {
    if (steps.isEmpty()) return
    val colors = TalkoraTheme.colors
    var open by remember { mutableStateOf<Int?>(null) }
    Spacer(Modifier.height(10.dp))
    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        itemsIndexed(steps) { i, step ->
            Column(Modifier.width(96.dp).clickable { open = i }) {
                AsyncImage(
                    model = step.image,
                    contentDescription = "Step ${i + 1}",
                    contentScale = ContentScale.Crop,
                    alignment = Alignment.TopCenter,
                    modifier = Modifier.fillMaxWidth().aspectRatio(9f / 16f)
                        .clip(RoundedCornerShape(10.dp))
                        .border(1.dp, colors.accent.copy(alpha = 0.3f), RoundedCornerShape(10.dp))
                        .background(Color.Black.copy(alpha = 0.06f)),
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    thumbnailLabel(i, step.caption),
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.bubbleIncomingText,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
    open?.let { first ->
        Dialog(onDismissRequest = { open = null }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            val pager = rememberPagerState(initialPage = first) { steps.size }
            Box(Modifier.fillMaxSize().background(Color.Black).clickable { open = null }) {
                HorizontalPager(pager, Modifier.fillMaxSize()) { page ->
                    Column(Modifier.fillMaxSize().padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(pagerLabel(page, steps.size), color = Color.White.copy(alpha = 0.7f), style = MaterialTheme.typography.labelMedium)
                        Spacer(Modifier.height(8.dp))
                        AsyncImage(
                            model = steps[page].image,
                            contentDescription = pagerLabel(page, steps.size),
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.weight(1f).fillMaxWidth().clip(RoundedCornerShape(12.dp)),
                        )
                        Spacer(Modifier.height(12.dp))
                        Text(
                            steps[page].caption,
                            color = Color.White,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            }
        }
    }
}
