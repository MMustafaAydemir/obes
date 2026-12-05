package com.obes.app

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.obes.app.data.background.OPEN_GRADES
import com.obes.app.data.background.ACCOUNT_SLOT
import com.obes.app.domain.academic.AccountSlot
import com.obes.app.ui.ObesNavigation
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.receiveAsFlow

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    private val gradeLaunches = Channel<AccountSlot>(Channel.CONFLATED)
    private val gradeDestinations = gradeLaunches.receiveAsFlow()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) handleDestination(intent)
        enableEdgeToEdge()
        setContent { ObesNavigation(gradeDestinations = gradeDestinations) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleDestination(intent)
    }

    private fun handleDestination(intent: Intent) {
        if (intent.action == OPEN_GRADES) {
            val slot = AccountSlot.entries.find { it.name == intent.getStringExtra(ACCOUNT_SLOT) } ?: AccountSlot.PRIMARY
            gradeLaunches.trySend(slot)
        }
    }
}
