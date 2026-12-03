package com.talkora.core.notifications

import android.Manifest
import android.app.NotificationManager
import androidx.core.app.NotificationCompat
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import com.talkora.core.testing.InMemorySounds
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test

/** A message notification offers Reply, React and Mark as read; React shows only the quick reactions. */
class ReactActionTest {
    @get:Rule
    val allowed: GrantPermissionRule = GrantPermissionRule.grant(Manifest.permission.POST_NOTIFICATIONS)

    @Test
    fun aMessageCanBeReactedToFromItsNotification() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val notifications = MessageNotifications(context, InMemorySounds())
        notifications.add(MessageNotifications.Incoming("chat-1", "m-1", "u-2", "Nischal", "Are we still on for tonight?", System.currentTimeMillis()))

        val shown = context.getSystemService(NotificationManager::class.java).activeNotifications.single { it.tag == "chat-1" }
        val actions = (0 until NotificationCompat.getActionCount(shown.notification)).map { NotificationCompat.getAction(shown.notification, it)!! }
        assertEquals(listOf("Reply", "React", "Mark as read"), actions.map { it.title.toString() })
        val react = actions[1].remoteInputs!!.single()
        assertEquals(MessageActionReceiver.REACTIONS, react.choices!!.map { it.toString() })
        assertFalse("only the choices, no typing", react.allowFreeFormInput)
    }
}
