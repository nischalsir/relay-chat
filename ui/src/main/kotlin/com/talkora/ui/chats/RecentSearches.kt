package com.talkora.ui.chats

import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.border
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.talkora.ui.icons.TalkoraIcons
import com.talkora.ui.theme.TalkoraTheme
import org.json.JSONArray
import org.json.JSONObject

/** A chat or person opened from Search. Only what was opened is kept, never what was typed. */
data class RecentSearch(
    val key: String,
    val name: String,
    val subtitle: String?,
    val photoPath: String?,
    /** A chat to open, or else a person (by user id) to start one with. */
    val conversationId: String?,
    val userId: String?,
)

/** Recent searches on this phone, per account, newest first. */
object RecentSearches {
    private const val PREFS = "recent_searches"
    private const val KEY = "items"
    private const val MAX = 15

    private fun prefs(context: Context): android.content.SharedPreferences {
        val slot = context.getSharedPreferences("account_vault", Context.MODE_PRIVATE)
            .getString("active_slot", "default").orEmpty()
        val name = if (slot.isBlank() || slot == "default") PREFS else "${PREFS}_$slot"
        return context.getSharedPreferences(name, Context.MODE_PRIVATE)
    }

    fun load(context: Context): List<RecentSearch> = runCatching {
        val array = JSONArray(prefs(context).getString(KEY, "[]"))
        List(array.length()) { i ->
            val o = array.getJSONObject(i)
            RecentSearch(
                key = o.getString("key"),
                name = o.optString("name"),
                subtitle = o.optString("subtitle").ifBlank { null },
                photoPath = o.optString("photo").ifBlank { null },
                conversationId = o.optString("conversation").ifBlank { null },
                userId = o.optString("user").ifBlank { null },
            )
        }
    }.getOrDefault(emptyList())

    private fun save(context: Context, items: List<RecentSearch>) {
        val array = JSONArray()
        items.take(MAX).forEach { r ->
            array.put(
                JSONObject()
                    .put("key", r.key).put("name", r.name).put("subtitle", r.subtitle.orEmpty())
                    .put("photo", r.photoPath.orEmpty()).put("conversation", r.conversationId.orEmpty()).put("user", r.userId.orEmpty()),
            )
        }
        prefs(context).edit().putString(KEY, array.toString()).apply()
    }

    fun add(context: Context, item: RecentSearch) = save(context, listOf(item) + load(context).filterNot { it.key == item.key })

    fun remove(context: Context, key: String) = save(context, load(context).filterNot { it.key == key })

    fun clear(context: Context) = prefs(context).edit().remove(KEY).apply()
}

/** A slimmer search box with smaller text. */
@Composable
internal fun CompactSearchField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    autoFocus: Boolean = true,
) {
    val colors = TalkoraTheme.colors
    val focus = remember { FocusRequester() }
    if (autoFocus) LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    // The kit's search field: a 44-high glass capsule with the magnifier, the words, and a round clear button.
    Row(
        modifier
            .fillMaxWidth()
            .height(44.dp)
            .clip(RoundedCornerShape(22.dp))
            .background(colors.glass)
            .border(0.5.dp, colors.glassBorder, RoundedCornerShape(22.dp))
            .padding(start = 14.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(TalkoraIcons.Search, contentDescription = null, tint = colors.textSecondary, modifier = Modifier.size(19.dp))
        Spacer(Modifier.width(8.dp))
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            if (value.isEmpty()) Text(placeholder, fontSize = 15.5.sp, color = colors.textSecondary, maxLines = 1)
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                singleLine = true,
                textStyle = TextStyle(color = colors.textPrimary, fontSize = 15.5.sp, fontFamily = com.talkora.ui.theme.TalkoraFontFamily),
                cursorBrush = SolidColor(colors.accent),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                modifier = Modifier.fillMaxWidth().focusRequester(focus),
            )
        }
        if (value.isNotEmpty()) {
            Box(
                Modifier
                    .size(20.dp)
                    .clip(CircleShape)
                    .background(colors.textMuted.copy(alpha = 0.55f))
                    .clickable(onClickLabel = "Clear") { onValueChange("") },
                contentAlignment = Alignment.Center,
            ) {
                Icon(TalkoraIcons.Close, contentDescription = "Clear", tint = colors.background, modifier = Modifier.size(11.dp))
            }
        }
    }
}
