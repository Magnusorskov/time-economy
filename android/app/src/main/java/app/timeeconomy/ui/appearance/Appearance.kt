package app.timeeconomy.ui.appearance

import androidx.compose.material3.RadioButton
import androidx.compose.foundation.shape.RoundedCornerShape
import app.timeeconomy.ui.common.LightBackground
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.timeeconomy.data.AppearanceRepository
import app.timeeconomy.ui.common.Appearance
import app.timeeconomy.ui.common.AppCard
import app.timeeconomy.ui.common.BackTopBar
import app.timeeconomy.ui.common.DarkMode
import app.timeeconomy.ui.common.ListHint
import app.timeeconomy.ui.common.Palette
import app.timeeconomy.ui.common.Resource
import app.timeeconomy.ui.common.RowDivider
import app.timeeconomy.ui.common.ScreenPadding
import app.timeeconomy.ui.common.ScreenResourceNotNull
import app.timeeconomy.ui.common.SectionTitle
import androidx.compose.foundation.isSystemInDarkTheme
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

data class AppearanceScreenState(val data: Resource<Data> = Resource.loading()) {
    data class Data(val appearance: Appearance)
}

sealed class AppearanceEvent {
    data class SelectPalette(val palette: Palette) : AppearanceEvent()
    data class SelectMode(val mode: DarkMode) : AppearanceEvent()
    data class SelectBackground(val background: LightBackground) : AppearanceEvent()
}

sealed class AppearanceNavIntent {
    data object GoBack : AppearanceNavIntent()
}

@HiltViewModel
class AppearanceViewModel @Inject constructor(private val repository: AppearanceRepository) : ViewModel() {
    val state: StateFlow<AppearanceScreenState> = repository.appearance
        .map { AppearanceScreenState(Resource.success(AppearanceScreenState.Data(it))) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AppearanceScreenState())

    fun onEvent(event: AppearanceEvent) {
        when (event) {
            is AppearanceEvent.SelectPalette -> repository.setPalette(event.palette)
            is AppearanceEvent.SelectMode -> repository.setMode(event.mode)
            is AppearanceEvent.SelectBackground -> repository.setBackground(event.background)
        }
    }
}

@Composable
fun AppearanceScreen(viewModel: AppearanceViewModel = hiltViewModel(), onNavigate: (AppearanceNavIntent) -> Unit) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    AppearanceScreenContent(state, viewModel::onEvent, onNavigate)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppearanceScreenContent(
    state: AppearanceScreenState,
    onEvent: (AppearanceEvent) -> Unit,
    onNavigate: (AppearanceNavIntent) -> Unit,
) {
    Scaffold(topBar = { BackTopBar("Appearance") { onNavigate(AppearanceNavIntent.GoBack) } }) { padding ->
        ScreenResourceNotNull(state.data, Modifier.padding(padding)) { data ->
            val dark = when (data.appearance.mode) {
                DarkMode.SYSTEM -> isSystemInDarkTheme()
                DarkMode.LIGHT -> false
                DarkMode.DARK -> true
            }
            Column(Modifier.padding(padding).verticalScroll(rememberScrollState()).padding(bottom = 32.dp)) {
                SectionTitle("Mode")
                SingleChoiceSegmentedButtonRow(ScreenPadding.fillMaxWidth()) {
                    DarkMode.entries.forEachIndexed { i, mode ->
                        SegmentedButton(
                            selected = data.appearance.mode == mode,
                            onClick = { onEvent(AppearanceEvent.SelectMode(mode)) },
                            shape = SegmentedButtonDefaults.itemShape(i, DarkMode.entries.size),
                        ) { Text(mode.label) }
                    }
                }
                SectionTitle("Light background")
                AppCard(ScreenPadding) {
                    LightBackground.entries.forEachIndexed { i, b ->
                        if (i > 0) RowDivider(inset = 16.dp)
                        BackgroundRow(b, selected = b == data.appearance.background) { onEvent(AppearanceEvent.SelectBackground(b)) }
                    }
                }
                SectionTitle("Colour theme")
                AppCard(ScreenPadding) {
                    Palette.entries.forEachIndexed { i, p ->
                        if (i > 0) RowDivider(inset = 16.dp)
                        PaletteRow(p, dark, selected = p == data.appearance.palette) { onEvent(AppearanceEvent.SelectPalette(p)) }
                    }
                }
            }
        }
    }
}

@Composable
private fun PaletteRow(palette: Palette, dark: Boolean, selected: Boolean, onClick: () -> Unit) {
    val swatches = if (dark) listOf(palette.earnDark, palette.spendDark, palette.nightDark)
    else listOf(palette.earnLight, palette.spendLight, palette.nightLight)
    Row(
        Modifier
            .fillMaxWidth()
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy((-8).dp)) {
            swatches.forEach { c ->
                Box(
                    Modifier.size(28.dp).clip(CircleShape).background(c)
                        .border(2.dp, MaterialTheme.colorScheme.surfaceContainer, CircleShape),
                )
            }
        }
        Text(palette.label, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
        if (selected) Icon(Icons.Default.Check, contentDescription = "Selected", tint = swatches[0])
    }
}

@Composable
private fun BackgroundRow(background: LightBackground, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // The ground with a card on it, as on the Today screen.
        Box(
            Modifier.size(width = 44.dp, height = 32.dp).clip(RoundedCornerShape(8.dp)).background(background.ground)
                .border(1.dp, background.line, RoundedCornerShape(8.dp)),
            contentAlignment = Alignment.Center,
        ) { Box(Modifier.size(width = 26.dp, height = 14.dp).clip(RoundedCornerShape(4.dp)).background(background.card)) }
        Text(background.label, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
        if (selected) Icon(Icons.Default.Check, contentDescription = "Selected", tint = MaterialTheme.colorScheme.primary)
    }
}
