package com.obes.app

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.obes.app.data.background.OPEN_GRADES
import com.obes.app.data.background.OPEN_EXAMS
import com.obes.app.data.background.ACCOUNT_SLOT
import com.obes.app.domain.academic.AccountSlot
import com.obes.app.ui.ObesNavigation
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.receiveAsFlow

internal data class NotificationDestination(val slot: AccountSlot, val exams: Boolean)

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    private val destinations = Channel<NotificationDestination>(Channel.CONFLATED)
    private val notificationDestinations = destinations.receiveAsFlow()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) handleDestination(intent)
        enableEdgeToEdge()
        setContent { ObesNavigation(notificationDestinations = notificationDestinations) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleDestination(intent)
    }

    private fun handleDestination(intent: Intent) {
        if (intent.action == OPEN_GRADES || intent.action == OPEN_EXAMS) {
            val slot = AccountSlot.entries.find { it.name == intent.getStringExtra(ACCOUNT_SLOT) } ?: AccountSlot.PRIMARY
            destinations.trySend(NotificationDestination(slot, intent.action == OPEN_EXAMS))
        }
    }
}
