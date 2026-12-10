package ru.hopes.workouttimer.presentation.screen.workoutExecution

import android.content.res.Resources
import android.os.SystemClock
import ru.hopes.workouttimer.presentation.session.SessionExercise
import ru.hopes.workouttimer.presentation.session.WorkoutExecutionState
import ru.hopes.workouttimer.presentation.session.WorkoutSessionManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.HourglassEmpty
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import ru.hopes.workouttimer.presentation.service.openTimerNotificationSettings
import ru.hopes.workouttimer.presentation.service.timerNotificationBlock
import ru.hopes.workouttimer.R
import ru.hopes.workouttimer.domain.model.Exercise
import ru.hopes.workouttimer.domain.model.ExerciseUnit
import ru.hopes.workouttimer.presentation.components.music.MusicSection
import ru.hopes.workouttimer.presentation.ui.components.AppBottomSheet
import ru.hopes.workouttimer.presentation.ui.components.EmptyState
import ru.hopes.workouttimer.presentation.ui.components.EyebrowLabel
import ru.hopes.workouttimer.presentation.ui.components.PrimaryButton
import ru.hopes.workouttimer.presentation.ui.components.ProgressSegments
import ru.hopes.workouttimer.presentation.ui.components.RestRing
import ru.hopes.workouttimer.presentation.ui.components.SectionHeader
import ru.hopes.workouttimer.presentation.ui.components.StatTile
import ru.hopes.workouttimer.presentation.ui.theme.ScreenPadding
import ru.hopes.workouttimer.presentation.ui.theme.WorkoutTimerTheme
import ru.hopes.workouttimer.presentation.utils.DateFormatter
import ru.hopes.workouttimer.presentation.utils.formatLoad
import ru.hopes.workouttimer.presentation.utils.setFormat
import ru.hopes.workouttimer.presentation.utils.toCorrectNum

@Composable
fun WorkoutExecutionScreen(
    workoutId: Int,
    onMinimize: () -> Unit,
    onLeave: () -> Unit,
    /** Под экраном есть запись стека: обычное «Назад» можно отдать навигации. */
    hasScreenBelow: Boolean = true,
    viewModel: WorkoutExecutionViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsState()
    val chrome by viewModel.chrome.collectAsState()

    // Диалог заметки и шторка веса запоминают позицию упражнения в сессии, а не сам
    // Exercise: значения полей берутся из текущего снимка. Открываются они только для
    // текущего упражнения (в Rest — упражнения следующего подхода).
    var noteIndex by remember { mutableStateOf<Int?>(null) }
    var weightSheetIndex by remember { mutableStateOf<Int?>(null) }
    var weightSheetFocus by remember { mutableStateOf(WeightRepsFocus.WEIGHT) }
    var showExitDialog by remember { mutableStateOf(false) }
    var showFinishDialog by remember { mutableStateOf(false) }
    var skipAndFinishIndex by remember { mutableStateOf<Int?>(null) }
    var showExercisePicker by remember { mutableStateOf(false) }
    var showSupersetPicker by remember { mutableStateOf(false) }
    var menuExpanded by remember { mutableStateOf(false) }

    // Идёт тренировка — «Назад» и стрелка сворачивают её без диалога. В Loading, Error и
    // Finished сворачивать нечего: уход закрывает сессию (onCleared → close).
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val isResting = uiState is WorkoutExecutionState.Rest
    var notificationBlock by remember(context, isResting) {
        mutableStateOf(if (isResting) context.timerNotificationBlock() else null)
    }
    DisposableEffect(lifecycle, context, isResting) {
        val observer = LifecycleEventObserver { _, event ->
            if (isResting && event == Lifecycle.Event.ON_RESUME) {
                notificationBlock = context.timerNotificationBlock()
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }

    val isLive = uiState is WorkoutExecutionState.Active || uiState is WorkoutExecutionState.Rest

    // start() идемпотентен: при пересоздании активности и при возврате в свёрнутую
    // тренировку сессия не сбрасывается.
    LaunchedEffect(workoutId) {
        viewModel.start(workoutId)
    }

    // Пока тренировка идёт и экран открыт, он не гаснет: телефон лежит на скамье, а
    // таймер отдыха и кнопка подхода должны быть видны без разблокировки.
    val view = LocalView.current
    DisposableEffect(view, isLive) {
        view.keepScreenOn = isLive
        onDispose { view.keepScreenOn = false }
    }

    // Обычное сворачивание — pop, его делает навигация (с анимацией жеста). Перехват — только
    // при записи завершения (тогда «Назад» поглощается) и когда под экраном пусто.
    BackHandler(enabled = interceptsBack(isLive, chrome.isFinishing, hasScreenBelow)) {
        if (!chrome.isFinishing) onMinimize()
    }

    val snackbarHostState = remember { SnackbarHostState() }
    val snackbarScope = rememberCoroutineScope()
    val resources = LocalResources.current
    val haptic = LocalHapticFeedback.current
    val finishError by viewModel.finishError.collectAsState()
    val finishErrorText = stringResource(R.string.execution_finish_error)
    LaunchedEffect(finishError) {
        if (finishError) {
            snackbarHostState.showSnackbar(finishErrorText)
            viewModel.dismissFinishError()
        }
    }

    val finishedState = uiState as? WorkoutExecutionState.Finished
    if (finishedState != null) {
        FinishedContent(
            workoutName = chrome.workoutName,
            durationMillis = finishedState.durationMillis,
            onDone = onLeave
        )
        return
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background
    ) { paddingValues ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                val currentState = uiState
                val currentExercise = when (currentState) {
                    is WorkoutExecutionState.Active -> currentState.exercise
                    is WorkoutExecutionState.Rest -> currentState.exercise
                    else -> null
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = ScreenPadding, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(enabled = !chrome.isFinishing, onClick = {
                        when {
                            !isLive -> onLeave()
                            !chrome.isFinishing -> onMinimize()
                        }
                    }) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(
                                if (isLive) R.string.execution_minimize else R.string.common_back
                            ),
                            tint = MaterialTheme.colorScheme.onSurface
                        )
                    }
                    Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.Center) {
                        if (currentExercise != null) {
                            ExerciseChip(
                                name = currentExercise.name,
                                position = chrome.currentExerciseNumber,
                                total = chrome.totalExercises,
                                enabled = !chrome.isFinishing,
                                onClick = { showExercisePicker = true }
                            )
                        } else {
                            Text(
                                text = chrome.workoutName.ifEmpty { stringResource(R.string.execution_workout_fallback) },
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                    // «Назад» больше не выходит — выход без сохранения переехал в меню.
                    if (isLive && !chrome.isFinishing) {
                        Box {
                            IconButton(onClick = { menuExpanded = true }) {
                                Icon(
                                    Icons.Default.MoreVert,
                                    contentDescription = stringResource(R.string.execution_more),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
                                // Откат случайного «Закончить подход» — в меню, а не рядом с главной
                                // кнопкой: там по нему легко промахнуться, целясь в «Закончить подход».
                                val undoSet = chrome.undoSetNumber
                                if (undoSet != null) {
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.execution_undo_set, undoSet)) },
                                        leadingIcon = { Icon(Icons.AutoMirrored.Filled.Undo, contentDescription = null) },
                                        onClick = {
                                            menuExpanded = false
                                            if (viewModel.undoLastSet()) {
                                                snackbarScope.launch {
                                                    snackbarHostState.currentSnackbarData?.dismiss()
                                                    snackbarHostState.showSnackbar(
                                                        resources.getString(R.string.execution_undo_set_done, undoSet)
                                                    )
                                                }
                                            }
                                        }
                                    )
                                }
                                if (chrome.partnerOf(chrome.exerciseIndex) != null) {
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.execution_superset_unpair)) },
                                        onClick = {
                                            menuExpanded = false
                                            viewModel.unpair()
                                        }
                                    )
                                } else if (chrome.supersetCandidates.isNotEmpty()) {
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.execution_superset_with)) },
                                        onClick = {
                                            menuExpanded = false
                                            showSupersetPicker = true
                                        }
                                    )
                                }
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.execution_exit_without_saving)) },
                                    onClick = {
                                        menuExpanded = false
                                        showExitDialog = true
                                    }
                                )
                            }
                        }
                    } else {
                        Box(modifier = Modifier.size(48.dp))
                    }
                }

                if (currentExercise != null && chrome.totalExercises > 0) {
                    ProgressSegments(
                        done = chrome.exercises.map { it.isDone },
                        skipped = chrome.exercises.map { it.isSkipped },
                        currentIndex = chrome.exerciseIndex,
                        modifier = Modifier.padding(horizontal = ScreenPadding, vertical = 8.dp)
                    )
                }

                // Долгое нажатие на свободное место (и на кольцо отдыха) — сколько прошло и осталось.
                // Плитки и заметка ловят нажатие сами: их down уже поглощён, сюда оно не доходит.
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .pointerInput(Unit) {
                            detectTapGestures(onLongPress = {
                                val eta = viewModel.workoutEta() ?: return@detectTapGestures
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                // Остаток округляется до минуты: «≈ 0 мин» на последнем подходе бессмысленно.
                                val text = resources.getString(
                                    R.string.execution_eta,
                                    resources.durationText(eta.elapsedMillis),
                                    resources.durationText(eta.remainingMillis.roundUpToMinute()),
                                    resources.getQuantityString(
                                        R.plurals.preview_sets, eta.remainingSets, eta.remainingSets
                                    )
                                )
                                snackbarScope.launch {
                                    snackbarHostState.currentSnackbarData?.dismiss()
                                    snackbarHostState.showSnackbar(text)
                                }
                            })
                        }
                ) {
                    when (currentState) {
                        is WorkoutExecutionState.Loading -> LoadingContent()

                        is WorkoutExecutionState.Error -> EmptyState(
                            icon = Icons.Default.ErrorOutline,
                            title = stringResource(R.string.execution_load_error_title),
                            subtitle = stringResource(R.string.execution_load_error_subtitle),
                            actionText = stringResource(R.string.execution_retry),
                            onAction = { viewModel.retry(workoutId) }
                        )

                        is WorkoutExecutionState.Active -> ActiveContent(
                            state = currentState,
                            editsEnabled = !chrome.isFinishing,
                            onEditNote = { noteIndex = chrome.exerciseIndex },
                            onEditWeightAndReps = { focus ->
                                weightSheetFocus = focus
                                weightSheetIndex = chrome.exerciseIndex
                            }
                        )

                        is WorkoutExecutionState.Rest -> RestContent(
                            state = currentState,
                            editsEnabled = !chrome.isFinishing,
                            onEditNote = { noteIndex = chrome.exerciseIndex },
                            onEditWeightAndReps = { focus ->
                                weightSheetFocus = focus
                                weightSheetIndex = chrome.exerciseIndex
                            }
                        )

                        is WorkoutExecutionState.Finished -> Unit
                    }
                }

                if (currentState is WorkoutExecutionState.Active ||
                    currentState is WorkoutExecutionState.Rest
                ) {
                    // 24 dp, а не плотные 10: строка музыки по тапу сразу открывает плеер, и большой
                    // палец, метящий в главную кнопку, не должен в неё попадать.
                    MusicSection(
                        isResting = currentState is WorkoutExecutionState.Rest,
                        modifier = Modifier.padding(
                            start = ScreenPadding,
                            end = ScreenPadding,
                            bottom = 24.dp
                        )
                    )
                    // Когда кнопка сменила смысл: подход ↔ отдых. Ключ — вид фазы, а не сама фаза:
                    // отдых тикает каждые 200 мс, и отметка не должна сдвигаться от тиков.
                    if (isResting && !chrome.isFinishing) notificationBlock?.let { block ->
                        TextButton(
                            onClick = { context.openTimerNotificationSettings(block) },
                            modifier = Modifier.padding(horizontal = ScreenPadding)
                        ) {
                            Text(stringResource(R.string.execution_enable_timer_notifications))
                        }
                    }
                    val isActivePhase = currentState is WorkoutExecutionState.Active
                    val phaseShownAt = remember(isActivePhase) { SystemClock.uptimeMillis() }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = ScreenPadding, end = ScreenPadding, bottom = 20.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (chrome.isFinishing) {
                            Button(
                                onClick = {},
                                enabled = false,
                                modifier = Modifier.weight(1f)
                            ) {
                                Text(stringResource(R.string.common_saving))
                            }
                        } else if (currentState is WorkoutExecutionState.Active) {
                            PrimaryButton(
                                text = stringResource(R.string.execution_finish_set),
                                onClick = {
                                    if (acceptsPhaseTap(phaseShownAt, SystemClock.uptimeMillis())) {
                                        if (viewModel.isLastSetOfWorkout) {
                                            showFinishDialog = true
                                        } else {
                                            viewModel.onExerciseFinished()
                                        }
                                    }
                                },
                                modifier = Modifier.weight(1f)
                            )
                        } else {
                            val isTransition = (currentState as? WorkoutExecutionState.Rest)?.isTransition == true
                            PrimaryButton(
                                text = stringResource(
                                    if (isTransition) R.string.execution_skip_transition else R.string.execution_skip_rest
                                ),
                                onClick = {
                                    if (acceptsPhaseTap(phaseShownAt, SystemClock.uptimeMillis())) viewModel.skipRest()
                                },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }
            // Подсказки — сверху, под строкой заголовка: снизу они закрывали главную кнопку.
            SnackbarHost(
                snackbarHostState,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 56.dp)
            )
        }
    }

    if (!chrome.isFinishing && showExercisePicker) {
        AppBottomSheet(onDismiss = { showExercisePicker = false }) {
            Text(
                text = stringResource(R.string.execution_exercises),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(horizontal = ScreenPadding, vertical = 8.dp)
            )
            chrome.exercises.forEachIndexed { index, row ->
                val partner = chrome.partnerOf(index)?.takeUnless { chrome.exercises[it].isSkipped }
                ExercisePickerRow(
                    row = row,
                    position = index + 1,
                    isCurrent = index == chrome.exerciseIndex,
                    partnerPosition = partner?.plus(1),
                    onSelect = {
                        viewModel.moveToExercise(index)
                        showExercisePicker = false
                    },
                    onToggleSkip = {
                        if (row.isSkipped) {
                            viewModel.restoreExercise(index)
                        } else if (viewModel.skipExercise(index)) {
                            skipAndFinishIndex = index
                        }
                    }
                )
            }
        }
    }

    if (!chrome.isFinishing && showSupersetPicker) {
        val lead = chrome.exercises.getOrNull(chrome.exerciseIndex)
        AppBottomSheet(onDismiss = { showSupersetPicker = false }) {
            Text(
                text = stringResource(R.string.execution_superset_pick_title),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(horizontal = ScreenPadding, vertical = 8.dp)
            )
            if (lead != null) {
                Text(
                    text = stringResource(
                        R.string.execution_superset_pick_hint,
                        lead.exercise.name,
                        (WorkoutSessionManager.TRANSITION_MILLIS / 1000).toInt()
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = ScreenPadding, vertical = 4.dp)
                )
            }
            chrome.supersetCandidates.forEach { index ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            viewModel.pairWith(index)
                            showSupersetPicker = false
                        }
                        .padding(horizontal = ScreenPadding, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "${index + 1}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        text = chrome.exercises[index].exercise.name,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }

    val weightSheetExercise = weightSheetIndex?.let { chrome.exercises.getOrNull(it)?.exercise }
    if (!chrome.isFinishing && weightSheetIndex != null && weightSheetExercise != null) {
        val index = weightSheetIndex ?: 0
        AppBottomSheet(onDismiss = { weightSheetIndex = null }) {
            WeightRepsSheetContent(
                exerciseName = weightSheetExercise.name,
                unit = weightSheetExercise.unit,
                weight = weightSheetExercise.weight,
                extraWeight = weightSheetExercise.extraWeight,
                reps = weightSheetExercise.reps,
                focus = weightSheetFocus,
                onApply = { weight, extraWeight, reps ->
                    viewModel.updateExerciseWeightAndReps(index, weight, extraWeight, reps)
                    weightSheetIndex = null
                }
            )
        }
    }

    val noteExercise = noteIndex?.let { chrome.exercises.getOrNull(it)?.exercise }
    if (!chrome.isFinishing && noteIndex != null && noteExercise != null) {
        val index = noteIndex ?: 0
        NoteEditDialog(
            exercise = noteExercise,
            onDismiss = { noteIndex = null },
            onSave = { note ->
                viewModel.updateExerciseNote(index, note)
                noteIndex = null
            }
        )
    }

    if (!chrome.isFinishing && showExitDialog) {
        AlertDialog(
            onDismissRequest = { showExitDialog = false },
            title = { Text(stringResource(R.string.execution_exit_title)) },
            text = { Text(stringResource(R.string.execution_exit_message)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        showExitDialog = false
                        // Сначала уходим, потом сбрасываем: уходящий экран держит последний кадр
                        // (ViewModel не отдаёт None), и onCleared застанет уже None — close() пустой.
                        onMinimize()
                        viewModel.abandon()
                    },
                    // Выход теряет несохранённое — кнопка в цвете ошибки, «Отмена» нейтральна.
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)
                ) { Text(stringResource(R.string.common_exit)) }
            },
            dismissButton = {
                TextButton(onClick = { showExitDialog = false }) { Text(stringResource(R.string.common_cancel)) }
            }
        )
    }

    skipAndFinishIndex?.let { index ->
        val exercise = chrome.exercises[index].exercise
        AlertDialog(
            onDismissRequest = { skipAndFinishIndex = null },
            title = { Text(stringResource(R.string.execution_skip_last_title)) },
            text = { Text(stringResource(R.string.execution_skip_last_message, exercise.name)) },
            confirmButton = {
                TextButton(onClick = {
                    skipAndFinishIndex = null
                    showExercisePicker = false
                    viewModel.confirmSkipAndFinish(index)
                }) { Text(stringResource(R.string.execution_skip_last_confirm)) }
            },
            dismissButton = {
                TextButton(onClick = { skipAndFinishIndex = null }) { Text(stringResource(R.string.common_cancel)) }
            }
        )
    }

    if (!chrome.isFinishing && showFinishDialog) {
        AlertDialog(
            onDismissRequest = { showFinishDialog = false },
            title = { Text(stringResource(R.string.execution_finish_title)) },
            text = { Text(stringResource(R.string.execution_finish_message)) },
            confirmButton = {
                TextButton(onClick = {
                    showFinishDialog = false
                    viewModel.onExerciseFinished()
                }) { Text(stringResource(R.string.execution_finish_confirm)) }
            },
            dismissButton = {
                TextButton(onClick = { showFinishDialog = false }) { Text(stringResource(R.string.common_cancel)) }
            }
        )
    }
}

@Composable
private fun ExercisePickerRow(
    row: SessionExercise,
    position: Int,
    isCurrent: Boolean,
    partnerPosition: Int?,
    onSelect: () -> Unit,
    onToggleSkip: () -> Unit
) {
    var showActions by remember { mutableStateOf(false) }
    val secondary = MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = ScreenPadding),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            modifier = Modifier
                .weight(1f)
                .clickable(enabled = !row.isSkipped, onClick = onSelect)
                .heightIn(min = 48.dp)
                .padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = position.toString(),
                style = MaterialTheme.typography.labelSmall,
                color = secondary,
                modifier = Modifier.size(20.dp)
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = row.exercise.name,
                    style = MaterialTheme.typography.titleMedium,
                    color = when {
                        row.isSkipped || row.isDone -> secondary
                        isCurrent -> MaterialTheme.colorScheme.primary
                        else -> MaterialTheme.colorScheme.onSurface
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                val status = when {
                    row.isSkipped -> R.string.execution_exercise_skipped
                    isCurrent -> R.string.execution_exercise_current
                    row.isDone -> R.string.execution_exercise_done
                    else -> null
                }
                val statusText = listOfNotNull(
                    status?.let { stringResource(it) },
                    if (isCurrent && row.isDone) stringResource(R.string.execution_exercise_done) else null,
                    if (row.addedToday) stringResource(R.string.execution_added_today) else null
                ).joinToString(" · ")
                if (statusText.isNotEmpty()) {
                    Text(statusText, style = MaterialTheme.typography.labelSmall, color = secondary)
                }
            }
            if (!row.isSkipped && partnerPosition != null) {
                Text(
                    text = stringResource(R.string.execution_superset_label, partnerPosition),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(start = 8.dp)
                )
            }
            Text(
                text = "${row.doneSets}/${row.exercise.sets}",
                style = MaterialTheme.typography.labelMedium,
                color = secondary,
                modifier = Modifier.padding(start = 8.dp)
            )
        }
        if (!row.isDone) {
            Box {
                IconButton(onClick = { showActions = true }, modifier = Modifier.size(48.dp)) {
                    Icon(
                        Icons.Default.MoreVert,
                        contentDescription = stringResource(R.string.execution_exercise_actions, row.exercise.name),
                        tint = secondary
                    )
                }
                DropdownMenu(expanded = showActions, onDismissRequest = { showActions = false }) {
                    val action = if (row.isSkipped) R.string.execution_exercise_restore else R.string.execution_exercise_skip_today
                    DropdownMenuItem(
                        text = { Text(stringResource(action)) },
                        onClick = {
                            showActions = false
                            onToggleSkip()
                        }
                    )
                }
            }
        }
    }
}

private fun Long.roundUpToMinute(): Long = (this + 59_999L) / 60_000L * 60_000L

/** «1 ч 5 мин» или «42 мин» — как [DateFormatter.formatDurationToString], но из Resources. */
private fun Resources.durationText(millis: Long): String {
    val (hours, minutes) = DateFormatter.hoursMinutesOf(millis)
    return if (hours > 0) {
        getString(R.string.duration_hours_minutes, hours, minutes)
    } else {
        getString(R.string.duration_minutes, minutes)
    }
}

@Composable
private fun ExerciseChip(
    name: String,
    position: Int,
    total: Int,
    enabled: Boolean,
    onClick: () -> Unit
) {
    val shape = MaterialTheme.shapes.large
    Row(
        modifier = Modifier
            .clip(shape)
            .background(MaterialTheme.colorScheme.surface)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .heightIn(min = 48.dp)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = name,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false)
        )
        Text(
            text = " · $position/$total",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Icon(
            Icons.Default.ExpandMore,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(18.dp)
        )
    }
}

@Composable
internal fun ActiveContent(
    state: WorkoutExecutionState.Active,
    onEditNote: (Exercise) -> Unit,
    /** Тап по плитке веса или повторов: шторка подсвечивает свои барабаны. */
    onEditWeightAndReps: (WeightRepsFocus) -> Unit,
    editsEnabled: Boolean = true
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = ScreenPadding),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        EyebrowLabel(
            text = stringResource(R.string.execution_set_of, state.currentSet, state.totalSets),
            modifier = Modifier.padding(top = 18.dp)
        )
        Text(
            text = state.exercise.name,
            style = MaterialTheme.typography.headlineMedium,
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 10.dp)
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 22.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            when (state.exercise.unit) {
                ExerciseUnit.KG -> StatTile(
                    value = state.weight.toCorrectNum(),
                    unit = stringResource(R.string.common_unit_kg),
                    modifier = Modifier.weight(1f),
                    onClick = if (editsEnabled) ({ onEditWeightAndReps(WeightRepsFocus.WEIGHT) }) else null
                )

                ExerciseUnit.PLATE -> StatTile(
                    value = state.weight.toCorrectNum(),
                    unit = if (state.extraWeight > 0.0) {
                        stringResource(R.string.unit_plate_with_extra, state.extraWeight.toCorrectNum())
                    } else {
                        stringResource(R.string.unit_name_plate)
                    },
                    modifier = Modifier.weight(1f),
                    onClick = if (editsEnabled) ({ onEditWeightAndReps(WeightRepsFocus.WEIGHT) }) else null
                )

                // Без веса плитки нагрузки нет: повторы занимают всю ширину.
                ExerciseUnit.BODYWEIGHT -> Unit
            }
            StatTile(
                value = state.reps.toString(),
                unit = stringResource(R.string.common_unit_reps),
                modifier = Modifier.weight(1f),
                onClick = if (editsEnabled) ({ onEditWeightAndReps(WeightRepsFocus.REPS) }) else null
            )
        }
        NoteBlock(
            note = state.exercise.note,
            onEdit = { onEditNote(state.exercise) },
            enabled = editsEnabled,
            modifier = Modifier.padding(top = 14.dp)
        )
    }
}

@Composable
private fun RestContent(
    state: WorkoutExecutionState.Rest,
    onEditNote: (Exercise) -> Unit,
    /** Тап по плитке веса или повторов: шторка подсвечивает свои барабаны. */
    onEditWeightAndReps: (WeightRepsFocus) -> Unit,
    editsEnabled: Boolean = true
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = ScreenPadding),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        EyebrowLabel(
            text = stringResource(
                if (state.isTransition) R.string.execution_transition_next_set else R.string.execution_rest_next_set,
                state.currentSet
            ),
            modifier = Modifier.padding(top = 18.dp)
        )
        RestRing(
            timeLeftMillis = state.restTimeMillis,
            totalTimeMillis = state.totalRestTimeMillis,
            modifier = Modifier.padding(top = 14.dp)
        )
        Text(
            text = state.exercise.name,
            style = MaterialTheme.typography.headlineMedium,
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 14.dp)
        )
        // Отдых — самый удобный момент, чтобы поправить вес на следующий подход,
        // поэтому строка ведёт в тот же лист, что и плитки в Active.
        val load = formatLoad(state.exercise.unit, state.exercise.weight, state.exercise.extraWeight, setFormat())
        // Кнопка не ниже 48 dp и с карандашом, как у плиток: строку легко нажать и видно,
        // что она нажимается.
        Row(
            modifier = Modifier
                .padding(top = 2.dp)
                .heightIn(min = 48.dp)
                .clip(MaterialTheme.shapes.small)
                .clickable(enabled = editsEnabled, role = Role.Button) { onEditWeightAndReps(WeightRepsFocus.WEIGHT) }
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = if (load != null) {
                    pluralStringResource(
                        R.plurals.execution_rest_weight_reps, state.exercise.reps, load, state.exercise.reps
                    )
                } else {
                    pluralStringResource(R.plurals.execution_rest_reps, state.exercise.reps, state.exercise.reps)
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Icon(
                Icons.Default.Edit,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .padding(start = 6.dp)
                    .size(14.dp)
            )
        }
        NoteBlock(
            note = state.exercise.note,
            onEdit = { onEditNote(state.exercise) },
            enabled = editsEnabled,
            modifier = Modifier.padding(top = 14.dp)
        )
    }
}

@Composable
private fun NoteBlock(
    note: String,
    onEdit: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.small)
            .background(MaterialTheme.colorScheme.surface)
            .padding(12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SectionHeader(text = stringResource(R.string.common_note), modifier = Modifier.weight(1f))
            IconButton(onClick = onEdit, enabled = enabled) {
                Icon(
                    Icons.Default.Edit,
                    contentDescription = stringResource(R.string.execution_edit_note),
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(16.dp)
                )
            }
        }
        Text(
            text = note.ifBlank { stringResource(R.string.execution_no_notes) },
            style = MaterialTheme.typography.bodyMedium,
            color = if (note.isBlank()) {
                MaterialTheme.colorScheme.onSurfaceVariant
            } else {
                MaterialTheme.colorScheme.onSurface
            },
            modifier = Modifier.padding(top = 4.dp)
        )
    }
}

@Composable
private fun FinishedContent(
    workoutName: String,
    durationMillis: Long,
    onDone: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(ScreenPadding),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        EyebrowLabel(text = stringResource(R.string.common_done))
        Text(
            text = DateFormatter.formatDurationCompact(durationMillis),
            style = MaterialTheme.typography.displayLarge,
            color = MaterialTheme.colorScheme.onBackground,
            modifier = Modifier.padding(top = 10.dp)
        )
        Text(
            text = workoutName.ifEmpty { stringResource(R.string.execution_workout_fallback) },
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 8.dp)
        )
        Box(modifier = Modifier.height(36.dp))
        PrimaryButton(text = stringResource(R.string.execution_to_home), onClick = onDone)
    }
}

@Composable
private fun LoadingContent() {
    // Спека Часть 3 требует Loading/Error через EmptyState — раньше здесь
    // был голый спиннер, из состояний соответствовал только Error.
    EmptyState(
        icon = Icons.Default.HourglassEmpty,
        title = stringResource(R.string.execution_loading_title),
        subtitle = stringResource(R.string.execution_loading_subtitle)
    )
}

@Composable
private fun NoteEditDialog(
    exercise: Exercise,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit
) {
    var noteText by remember { mutableStateOf(exercise.note) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.execution_note_dialog_title)) },
        text = {
            OutlinedTextField(
                value = noteText,
                onValueChange = { noteText = it },
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text(stringResource(R.string.execution_note_placeholder)) },
                minLines = 3,
                maxLines = 6
            )
        },
        confirmButton = {
            TextButton(onClick = { onSave(noteText) }) { Text(stringResource(R.string.common_save)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) }
        }
    )
}

private val previewExercise = Exercise(
    id = 1,
    name = "Жим лёжа",
    weight = 80.0,
    sets = 4,
    reps = 8,
    timeMillis = 90_000L,
    order = 0,
    note = "Держать локти ближе к корпусу"
)

@Preview(backgroundColor = 0xFF0B0B0F, showBackground = true)
@Composable
private fun ActiveContentPreview() {
    WorkoutTimerTheme {
        ActiveContent(
            state = WorkoutExecutionState.Active(
                exercise = previewExercise,
                currentSet = 2,
                totalSets = 4,
                weight = 80.0,
                reps = 8
            ),
            onEditNote = {},
            onEditWeightAndReps = {}
        )
    }
}

@Preview(backgroundColor = 0xFF0B0B0F, showBackground = true)
@Composable
private fun RestContentPreview() {
    WorkoutTimerTheme {
        RestContent(
            state = WorkoutExecutionState.Rest(
                exercise = previewExercise,
                currentSet = 3,
                totalSets = 4,
                restTimeMillis = 45_000L,
                totalRestTimeMillis = 90_000L
            ),
            onEditNote = {},
            onEditWeightAndReps = {}
        )
    }
}

@Preview(backgroundColor = 0xFF0B0B0F, showBackground = true)
@Composable
private fun FinishedContentPreview() {
    WorkoutTimerTheme {
        FinishedContent(
            workoutName = "Верх тела",
            durationMillis = 2_715_000L,
            onDone = {}
        )
    }
}
