package com.talkora.core.data

import kotlinx.coroutines.flow.Flow

/** CALL: look at who is calling. SIGNAL: the other person sent connection details. */
enum class CallHint { CALL, SIGNAL }

/** What the server says about calls while connected. A hint may be missed, so it is only ever a reason to look. */
interface CallHints {
    val calls: Flow<CallHint>
}
