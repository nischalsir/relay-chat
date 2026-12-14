package com.talkora.ui.profile

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.talkora.core.contracts.DataSaver
import com.talkora.ui.components.SettingsToggleRow
import com.talkora.ui.icons.TalkoraIcons
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject

@HiltViewModel
class DataSaverViewModel @Inject constructor(val saver: DataSaver) : ViewModel()

/** Data saver: on mobile data, photos and videos wait for a tap, and calls use a lighter picture and sound. */
@Composable
internal fun DataSaverRow(showDivider: Boolean = false) {
    val saver = hiltViewModel<DataSaverViewModel>().saver
    val on by saver.on.collectAsStateWithLifecycle()
    SettingsToggleRow(
        icon = TalkoraIcons.Wifi,
        title = "Data saver",
        subtitle = "On mobile data, photos and videos download when you tap them, and calls use less data",
        checked = on,
        onCheckedChange = saver::set,
        showDivider = showDivider,
    )
}
