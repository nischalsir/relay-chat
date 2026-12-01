package com.talkora.ui.chats

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.pm.PackageManager
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import com.talkora.core.contracts.ConversationId
import com.talkora.core.contracts.ConversationSummary
import com.talkora.core.contracts.MediaRepository
import com.talkora.core.contracts.MessageKind
import com.talkora.ui.components.TalkoraAvatar
import com.talkora.ui.theme.TalkoraTheme
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject

@HiltViewModel
class CameraViewModel @Inject constructor(private val media: MediaRepository) : ViewModel() {
    fun newPhoto(): Uri = media.createCaptureUri(MessageKind.IMAGE)
}

/** Takes a photo, then asks who it is for. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun rememberPhotoToSend(chats: List<ConversationSummary>, onChosen: (ConversationId, Uri) -> Unit): () -> Unit {
    val context = LocalContext.current
    val camera: CameraViewModel = hiltViewModel()
    val colors = TalkoraTheme.colors
    // The camera app may push this one out of memory meanwhile.
    var taking by rememberSaveable { mutableStateOf<Uri?>(null) }
    var taken by rememberSaveable { mutableStateOf<Uri?>(null) }
    val capture = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        if (ok) taken = taking
        taking = null
    }
    fun start() {
        val target = camera.newPhoto()
        taking = target
        try {
            capture.launch(target)
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(context, "No camera app was found.", Toast.LENGTH_SHORT).show()
        }
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        if (allowed) start()
        else Toast.makeText(context, "Allow the camera in Profile > App permissions.", Toast.LENGTH_LONG).show()
    }

    taken?.let { photo ->
        ModalBottomSheet(
            onDismissRequest = { taken = null },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = colors.surfaceElevated,
        ) {
            Column(Modifier.padding(bottom = 24.dp)) {
                Text(
                    "Send photo to", style = MaterialTheme.typography.titleLarge, color = colors.textPrimary,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                )
                if (chats.isEmpty()) {
                    Text("Start a chat first.", color = colors.textSecondary, modifier = Modifier.padding(20.dp))
                }
                LazyColumn(Modifier.heightIn(max = 420.dp)) {
                    items(chats.filter { it.otherAccepted }, key = { it.id.value }) { chat ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clickable { taken = null; onChosen(chat.id, photo) }
                                .padding(horizontal = 20.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            TalkoraAvatar(name = chat.title, photo = chat.photo, size = 44.dp)
                            Spacer(Modifier.width(12.dp))
                            Text(chat.title, style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
                        }
                    }
                }
            }
        }
    }

    return {
        if (context.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) start()
        else permission.launch(Manifest.permission.CAMERA)
    }
}
