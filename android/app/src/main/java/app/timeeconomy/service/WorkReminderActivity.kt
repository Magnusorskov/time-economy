package app.timeeconomy.service

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import app.timeeconomy.core.WorkReminder
import app.timeeconomy.data.AppearanceRepository
import app.timeeconomy.data.EconomyRepository
import app.timeeconomy.data.WorkReminderRepository
import app.timeeconomy.formatMinutes
import app.timeeconomy.ui.common.TimeEconomyTheme
import app.timeeconomy.ui.common.TimeField
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.launch

/** Opened from the "Start work?" notification: start now, or pick how long to wait. */
@AndroidEntryPoint
class WorkReminderActivity : ComponentActivity() {
    @Inject lateinit var appearanceRepository: AppearanceRepository
    @Inject lateinit var economy: EconomyRepository
    @Inject lateinit var reminder: WorkReminderRepository
    @Inject lateinit var controller: SessionController

    @OptIn(ExperimentalLayoutApi::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WorkReminderReceiver.cancel(this)
        setContent {
            val appearance by appearanceRepository.appearance.collectAsStateWithLifecycle()
            val live by economy.live.collectAsStateWithLifecycle()
            val left = live?.snapshot?.unlock?.workLeftMillis ?: 0
            TimeEconomyTheme(appearance) {
                AlertDialog(
                    onDismissRequest = { finish() },
                    title = { Text("Start work?") },
                    text = {
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            if (left > 0) Text("${formatMinutes(left)} left today")
                            Text("Ask again in", style = MaterialTheme.typography.titleSmall)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                WorkReminder.DELAYS.forEach { m ->
                                    AssistChip(onClick = { delay(m) }, label = { Text(delayLabel(m)) })
                                }
                            }
                            TimeField(
                                text = "", minutes = 0, onPick = { if (it > 0) delay(it) },
                                modifier = Modifier.fillMaxWidth(), label = "Other", placeholder = "h:mm",
                                dialogTitle = "Ask again in", duration = true,
                            )
                        }
                    },
                    confirmButton = { Button(onClick = { start() }) { Text("Start work") } },
                    dismissButton = { TextButton(onClick = { finish() }) { Text("Not today") } },
                )
            }
        }
    }

    private fun delay(minutes: Int) {
        reminder.delay(minutes)
        finish()
    }

    private fun start() {
        val work = economy.live.value?.economy?.config?.activities?.firstOrNull { it.work && !it.archived }
        if (work == null) {
            finish()
            return
        }
        lifecycleScope.launch {
            controller.startActivity(work.id)
            finish()
        }
    }

    private fun delayLabel(minutes: Int) = if (minutes % 60 == 0) "${minutes / 60} h" else "$minutes min"
}
