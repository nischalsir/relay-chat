package com.talkora.ui.profile

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.talkora.core.contracts.GallerySaver
import com.talkora.ui.components.SettingsToggleRow
import com.talkora.ui.icons.TalkoraIcons
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject

@HiltViewModel
class GallerySaveViewModel @Inject constructor(val saver: GallerySaver) : ViewModel()

/** Save to gallery: photos and videos people send go into the phone's gallery by themselves. */
@Composable
internal fun GallerySaveRow(showDivider: Boolean = false) {
    val saver = hiltViewModel<GallerySaveViewModel>().saver
    val on by saver.on.collectAsStateWithLifecycle()
    SettingsToggleRow(
        icon = TalkoraIcons.Image,
        title = "Save to gallery",
        subtitle = "Photos and videos people send you go into your gallery. Locked chats and view-once photos are left out",
        checked = on,
        onCheckedChange = saver::set,
        showDivider = showDivider,
    )
}
