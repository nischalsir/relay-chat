package com.talkora.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.talkora.core.contracts.StartTarget

/** Entry point called by :app. Placeholder body: Antigravity replaces it and keeps this signature. */
@Composable
fun ChatApp(startTarget: StartTarget?, onTargetConsumed: () -> Unit) {
    MaterialTheme {
        Surface(Modifier.fillMaxSize()) {
            Box(contentAlignment = Alignment.Center) { Text("Talkora") }
        }
    }
}
