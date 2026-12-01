package com.talkora.ui

import androidx.compose.runtime.staticCompositionLocalOf
import androidx.lifecycle.ViewModel
import com.talkora.core.contracts.Features
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject

@HiltViewModel
class AppFeaturesViewModel @Inject constructor(val features: Features) : ViewModel()

/** Controls for things this build cannot do are hidden rather than shown broken. */
val LocalFeatures = staticCompositionLocalOf { Features(media = false, voice = false, calls = false) }
