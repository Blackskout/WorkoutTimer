package ru.hopes.workouttimer.presentation.session

import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import ru.hopes.workouttimer.R
import ru.hopes.workouttimer.di.ApplicationScope
import ru.hopes.workouttimer.domain.model.Exercise
import ru.hopes.workouttimer.domain.model.RecordedSet
import ru.hopes.workouttimer.domain.repository.WorkoutRepository
import ru.hopes.workouttimer.domain.usecase.FinishWorkoutSessionUseCase
import ru.hopes.workouttimer.domain.usecase.GetWorkoutByIdUseCase
import ru.hopes.workouttimer.presentation.service.WorkoutAlerts
import ru.hopes.workouttimer.presentation.utils.SoundPlayer
import ru.hopes.workouttimer.presentation.utils.VibrationManager
import ru.hopes.workouttimer.presentation.utils.WakeLockHelper
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Идущая тренировка. Живёт весь процесс, а не экран выполнения: экран можно свернуть,
 * а таймер отдыха, уведомление и учёт простоя продолжают работать. Всё состояние меняется
 * на главном потоке (область — Main.immediate), поэтому поля без синхронизации.
 */
@Singleton
class WorkoutSessionManager @Inject constructor(
    private val notifications: WorkoutNotifications,
    private val soundPlayer: SoundPlayer,
    private val getWorkoutByIdUseCase: GetWorkoutByIdUseCase,
    private val vibrationManager: VibrationManager,
    private val wakeLockHelper: WakeLockHelper,
    private val workoutRepository: WorkoutRepository,
    private val finishWorkoutSessionUseCase: FinishWorkoutSessionUseCase,
    private val workoutAlerts: WorkoutAlerts,
    @ApplicationScope private val scope: CoroutineScope
) {

    private val _session = MutableStateFlow<WorkoutSession>(WorkoutSession.None)
    val session: StateFlow<WorkoutSession> = _session.asStateFlow()

    private val _finishError = MutableStateFlow(false)
    val finishError: StateFlow<Boolean> = _finishError.asStateFlow()

    private val _runningWorkout = MutableStateFlow<RunningWorkout?>(null)

    /** Сводка без тиков: MutableStateFlow не публикует равное значение. */
    val runningWorkout: StateFlow<RunningWorkout?> = _runningWorkout.asStateFlow()

    /** Сессия идёт: Loading, Rest или Active. Error, Finished и None — не идёт. */
    val isRunning: Boolean
        get() = present?.phase?.isRunning == true

    // Дочерняя область текущей сессии: загрузка, таймер, напоминание, записи заметки и веса.
    // Запись завершённой сессии идёт в scope — её не обрывает уход с экрана Finished.
    private var sessionScope: CoroutineScope = newSessionScope()
    private var lastSessionId = 0L

    private var sessionStartedAt = 0L

    internal var lastInteractionAt: Long = 0L
        private set
    internal var excludedIdleMillis: Long = 0L
        private set

    private val _recordedSets = mutableListOf<RecordedSet>()
    internal val recordedSets: List<RecordedSet> get() = _recordedSets

    // Последний подход уже в списке, но сессия не записалась: повторное нажатие
    // пробует записать снова, не добавляя подход второй раз.
    private var finishPending = false
    private var restFinishedWhileSaving = false

    private var timerJob: Job? = null
    private var restFinishAt = 0L
    private var idleReminderJob: Job? = null

    internal val isIdleReminderJobActive: Boolean
        get() = idleReminderJob?.isActive == true

    internal val isRestTimerActive: Boolean
        get() = timerJob?.isActive == true

    private val present: WorkoutSession.Present?
        get() = _session.value as? WorkoutSession.Present

    // Текущий подход закрывает всю тренировку: экран спрашивает подтверждение перед
    // onExerciseFinished(), потому что дальше сессия уйдёт в БД. Конец — когда все остальные
    // упражнения сделаны, а не когда дошли до конца списка: по шторке можно прыгать.
    val isLastSetOfWorkout: Boolean
        get() {
            val current = present ?: return false
            val phase = current.phase as? WorkoutExecutionState.Active ?: return false
            return phase.currentSet == phase.totalSets && current.nextUnfinishedIndex() == null
        }

    fun dismissFinishError() {
        _finishError.value = false
    }

    /**
     * Начинает сессию и возвращает её sessionId. Идущую сессию (любой тренировки) не трогает
     * и возвращает её sessionId: экран выполнения зовёт start из LaunchedEffect, а тот
     * перезапускается при пересоздании активности (тема, шрифт, язык).
     */
    fun start(workoutId: Int): Long {
        present?.let { current -> if (current.phase.isRunning) return current.sessionId }
        resetSessionScope()
        _recordedSets.clear()
        finishPending = false
        _finishError.value = false
        val sessionId = ++lastSessionId
        setSession(
            WorkoutSession.Present(
                sessionId = sessionId,
                workoutId = workoutId,
                workoutName = "",
                exercises = emptyList(),
                exerciseIndex = 0,
                phase = WorkoutExecutionState.Loading
            )
        )
        sessionScope.launch {
            val workout = getWorkoutByIdUseCase(workoutId)
            if (workout != null && workout.exercises.isNotEmpty()) {
                val exercises = workout.exercises.sortedBy { it.order }.map { SessionExercise(it) }
                sessionStartedAt = System.currentTimeMillis()
                lastInteractionAt = sessionStartedAt
                excludedIdleMillis = 0L
                _recordedSets.clear()
                finishPending = false
                val first = exercises[0].exercise
                setSession(
                    WorkoutSession.Present(
                        sessionId = sessionId,
                        workoutId = workoutId,
                        workoutName = workout.name,
                        exercises = exercises,
                        exerciseIndex = 0,
                        phase = WorkoutExecutionState.Active(
                            exercise = first,
                            currentSet = 1,
                            totalSets = first.sets
                        )
                    )
                )
                scheduleIdleReminderIfActive()
            } else {
                updatePresent { it.copy(phase = WorkoutExecutionState.Error) }
            }
        }
        return sessionId
    }

    /** Выход без сохранения: всё, что раньше делал уход с экрана, плюс сброс состояния. */
    fun abandon() {
        if (present?.isFinishing == true) return
        endSession()
    }

    /**
     * Закрыть сессию [sessionId], если она не идёт: Loading, Error или Finished. Идущую
     * (свёрнутую) тренировку и чужую, более новую сессию не трогает.
     */
    fun close(sessionId: Long) {
        val current = present ?: return
        if (current.sessionId != sessionId || current.phase.isInProgress) return
        endSession()
    }

    // В БД ничего не пишется. Запись завершения идёт в scope и не отменяется: пользователь
    // уже подтвердил завершение; её корутина сверит sessionId и состояние не тронет.
    // «Отдых завершён» и «Вы всё ещё тренируетесь?» снимаются: тренировки, к которой они зовут, больше нет.
    private fun endSession() {
        resetSessionScope()
        wakeLockHelper.release()
        notifications.stopNotification()
        workoutAlerts.dismiss()
        soundPlayer.release()
        _recordedSets.clear()
        finishPending = false
        setSession(WorkoutSession.None)
        _finishError.value = false
    }

    /** Отменяет таймер, напоминание, загрузку и незаконченные записи заметки и веса. */
    private fun resetSessionScope() {
        sessionScope.cancel()
        sessionScope = newSessionScope()
    }

    fun skipRest() {
        if (present?.isFinishing == true) return
        registerInteraction()
        timerJob?.cancel()
        wakeLockHelper.release()
        notifications.stopNotification()
        updatePresent { current ->
            val phase = current.phase
            if (phase is WorkoutExecutionState.Rest) {
                current.copy(
                    phase = WorkoutExecutionState.Active(
                        exercise = phase.exercise,
                        currentSet = phase.currentSet,
                        totalSets = phase.totalSets,
                        weight = phase.exercise.weight,
                        reps = phase.exercise.reps
                    ),
                    restOver = false
                )
            } else {
                current
            }
        }
        scheduleIdleReminderIfActive()
    }

    private fun startRestTimer() {
        val rest = present?.phase as? WorkoutExecutionState.Rest ?: return
        runRestTimer(rest, System.currentTimeMillis() + rest.restTimeMillis, isExtension = false)
    }

    /** Кнопка «+30 с» в уведомлении: продлевает идущий отдых. */
    fun addRestTime(extraMillis: Long = EXTRA_REST_MILLIS) {
        if (present?.isFinishing == true || !isRestTimerActive) return
        val rest = present?.phase as? WorkoutExecutionState.Rest ?: return
        registerInteraction()
        val finishTime = restFinishAt + extraMillis
        val extended = rest.copy(
            restTimeMillis = finishTime - System.currentTimeMillis(),
            totalRestTimeMillis = rest.totalRestTimeMillis + extraMillis
        )
        updatePresent { it.copy(phase = extended) }
        runRestTimer(extended, finishTime, isExtension = true)
    }

    // Уведомление считает само (хронометр до finishTime), поэтому его трогают только при
    // старте и продлении, а не каждую секунду.
    private fun runRestTimer(rest: WorkoutExecutionState.Rest, finishTime: Long, isExtension: Boolean) {
        timerJob?.cancel()
        restFinishAt = finishTime
        wakeLockHelper.acquire(finishTime - System.currentTimeMillis())

        if (isExtension) {
            notifications.updateNotification(rest.exercise.name, rest.currentSet, rest.totalSets, finishTime)
        } else {
            notifications.startNotification(rest.exercise.name, rest.currentSet, rest.totalSets, finishTime)
        }

        timerJob = sessionScope.launch {
            countdownFlow(finishTime)
                .onCompletion { cause ->
                    if (cause == null) {
                        onRestFinished()
                    } else if (timerJob?.isActive != true) {
                        // Продление уже запустило новый отсчёт со своим локом — его не трогаем.
                        wakeLockHelper.release()
                    }
                }
                .collect { timeLeft ->
                    updatePresent { current ->
                        val phase = current.phase
                        if (phase is WorkoutExecutionState.Rest) {
                            current.copy(phase = phase.copy(restTimeMillis = timeLeft))
                        } else {
                            current
                        }
                    }
                }
        }
    }

    private fun countdownFlow(finishTime: Long): Flow<Long> = flow {
        while (true) {
            val remaining = finishTime - System.currentTimeMillis()
            if (remaining <= 0) {
                emit(0L)
                break
            }
            emit(remaining)
            delay(200)
        }
    }

    internal fun onRestFinished() {
        val current = present ?: return
        val previous = current.phase as? WorkoutExecutionState.Rest ?: return
        if (current.isFinishing) {
            restFinishedWhileSaving = true
            return
        }
        timerJob?.cancel()
        notifications.stopNotification()
        wakeLockHelper.release()

        soundPlayer.playSound(R.raw.timer)
        vibrationManager.vibrate()
        if (!workoutAlerts.isAppInForeground()) {
            notifications.showRestFinishedNotification(
                exerciseName = previous.exercise.name,
                currentSet = previous.currentSet,
                totalSets = previous.totalSets,
                isTransition = previous.isTransition
            )
        }

        updatePresent { current ->
            val phase = current.phase
            if (phase is WorkoutExecutionState.Rest) {
                current.copy(
                    phase = WorkoutExecutionState.Active(
                        exercise = phase.exercise,
                        currentSet = phase.currentSet,
                        totalSets = phase.totalSets
                    ),
                    restOver = true
                )
            } else {
                current
            }
        }
        scheduleIdleReminderIfActive()
    }

    fun onExerciseFinished() {
        if (present?.isFinishing == true) return
        registerInteraction()
        val current = present ?: return
        val phase = current.phase as? WorkoutExecutionState.Active ?: return
        // Подход снимается до перехода: на последнем подходе moveToNextExercise
        // сразу пишет сессию, и снимать будет уже поздно.
        val set = RecordedSet(
            catalogId = phase.exercise.catalogId,
            exerciseName = phase.exercise.name,
            weight = phase.weight,
            extraWeight = phase.extraWeight,
            reps = phase.reps,
            unit = phase.exercise.unit
        )
        val undo = UndoSet(
            exerciseIndex = current.exerciseIndex,
            doneSetsBefore = current.exercises[current.exerciseIndex].doneSets,
            phase = phase,
            recordedSetsBefore = _recordedSets.toList(),
            finishPendingBefore = finishPending
        )
        // Повтор после сбоя записи: последний подход уже в списке — заменяем
        // его текущими значениями (плитку могли поправить), а не дублируем. Флаг снимается
        // сразу: если после сбоя добавили упражнение, его подходы должны дописываться.
        if (finishPending && _recordedSets.isNotEmpty()) {
            _recordedSets[_recordedSets.lastIndex] = set
            finishPending = false
        } else {
            _recordedSets += set
        }
        val updated = current.withSetDone(phase.currentSet).copy(undo = undo)
        if (moveWithinSuperset(updated)) return
        if (phase.currentSet < phase.totalSets) {
            setSession(
                updated.copy(
                    phase = WorkoutExecutionState.Rest(
                        exercise = phase.exercise,
                        currentSet = phase.currentSet + 1,
                        totalSets = phase.totalSets,
                        restTimeMillis = phase.exercise.timeMillis,
                        totalRestTimeMillis = phase.exercise.timeMillis
                    ),
                    restOver = false
                )
            )
            startRestTimer()
            scheduleIdleReminderIfActive()
        } else {
            moveToNextExercise(updated)
        }
    }

    /**
     * Чередование пары: после ведущего — короткий переход ко второму, после второго — отдых
     * (больший из двух) и снова ведущий. Если напарник уже сделан, пары как бы нет: false,
     * дальше обычный порядок.
     */
    private fun moveWithinSuperset(current: WorkoutSession.Present): Boolean {
        val index = current.exerciseIndex
        val pair = current.supersetOf(index) ?: return false
        val partnerIndex = if (index == pair.lead) pair.second else pair.lead
        val partner = current.exercises[partnerIndex]
        if (!partner.hasRemainingSets) return false
        val isTransition = index == pair.lead
        val restMillis = if (isTransition) {
            TRANSITION_MILLIS
        } else {
            maxOf(current.exercises[index].exercise.timeMillis, partner.exercise.timeMillis)
        }
        setSession(
            current.copy(
                exerciseIndex = partnerIndex,
                phase = WorkoutExecutionState.Rest(
                    exercise = partner.exercise,
                    currentSet = partner.nextSet,
                    totalSets = partner.exercise.sets,
                    restTimeMillis = restMillis,
                    totalRestTimeMillis = restMillis,
                    isTransition = isTransition
                ),
                restOver = false
            )
        )
        startRestTimer()
        scheduleIdleReminderIfActive()
        return true
    }

    private fun moveToNextExercise(current: WorkoutSession.Present) {
        val nextIndex = current.nextUnfinishedIndex()
        if (nextIndex != null) {
            val row = current.exercises[nextIndex]
            val next = row.exercise
            setSession(
                current.copy(
                    exerciseIndex = nextIndex,
                    phase = WorkoutExecutionState.Rest(
                        exercise = next,
                        currentSet = row.nextSet,
                        totalSets = next.sets,
                        restTimeMillis = next.timeMillis,
                        totalRestTimeMillis = next.timeMillis
                    ),
                    restOver = false
                )
            )
            startRestTimer()
            scheduleIdleReminderIfActive()
        } else {
            finishSession(current)
        }
    }

    private fun finishSession(current: WorkoutSession.Present, skippedIndex: Int? = null) {
        restFinishedWhileSaving = false
        val sessionId = current.sessionId
        val workoutId = current.workoutId
        // isFinishing поднимается синхронно, до записи: второй тап его уже видит.
        // Сессия уходит в БД — вернуть подход уже нельзя (экран спрашивал подтверждение).
        setSession(current.copy(
            isFinishing = true,
            restOver = false,
            undo = if (skippedIndex == null) null else current.undo
        ))
        if (skippedIndex == null) finishPending = true
        val startedAt = sessionStartedAt
        val sets = _recordedSets.toList()
        val shouldSave = skippedIndex == null || sets.isNotEmpty()
        scope.launch {
            val finishedAt = System.currentTimeMillis()
            val durationMillis = (finishedAt - startedAt - excludedIdleMillis).coerceAtLeast(0L)
            try {
                if (shouldSave) {
                    finishWorkoutSessionUseCase(
                        workoutId = workoutId,
                        startedAt = startedAt,
                        finishedAt = finishedAt,
                        durationMillis = durationMillis,
                        sets = sets
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Подходы остаются в памяти, экран — на последнем подходе:
                // повторное «Закончить подход» попробует записать ещё раз.
                Log.e(TAG, "Не удалось записать завершённую тренировку", e)
                // Сессию за это время закрыли или начали новую — её состояние не трогаем.
                if (present?.sessionId != sessionId) return@launch
                updatePresent { it.copy(isFinishing = false) }
                _finishError.value = true
                // Экран остался Active — заново взводим напоминание о простое.
                if (restFinishedWhileSaving) onRestFinished() else scheduleIdleReminderIfActive()
                return@launch
            }
            if (present?.sessionId == sessionId) {
                finishPending = false
                // Finished — раньше updateLastUseAt(): тот дёргает перерисовку виджета (биндер,
                // DataStore, композиция Glance), и экран ждал бы её. Порядок «сессия раньше
                // updateLastUseAt()» сохраняется: виджет берёт длительность из последней сессии.
                if (skippedIndex != null && present?.phase is WorkoutExecutionState.Rest) {
                    timerJob?.cancel()
                    wakeLockHelper.release()
                    notifications.stopNotification()
                }
                updatePresent { latest ->
                    val completed = if (skippedIndex == null) latest else latest.withExerciseSkipped(skippedIndex, true)
                    completed.copy(
                        phase = WorkoutExecutionState.Finished(durationMillis),
                        isFinishing = false,
                        restOver = false,
                        undo = null
                    )
                }
                scheduleIdleReminderIfActive()
            }
            if (shouldSave) workoutRepository.updateLastUseAt(workoutId)
        }
    }

    /**
     * «Вернуть подход»: случайное «Закончить подход» отменяется — тот же подход снова Active,
     * отдых снят, подход вычеркнут из памяти. Список упражнений, заметки, веса и пары,
     * изменённые за отдых, остаются: меняются только позиция, счётчик упражнения и фаза.
     * Доступно, пока не закрыли следующий подход и не перешли по шторке.
     * Возвращает false, если откатывать нечего (тогда «Подход возвращён» не показывается).
     */
    fun undoLastSet(): Boolean {
        val current = present ?: return false
        if (current.isFinishing || !current.phase.isInProgress) return false
        val undo = current.undo ?: return false
        val row = current.exercises.getOrNull(undo.exerciseIndex) ?: return false
        registerInteraction()
        timerJob?.cancel()
        wakeLockHelper.release()
        notifications.stopNotification()
        _recordedSets.clear()
        _recordedSets += undo.recordedSetsBefore
        finishPending = undo.finishPendingBefore
        val exercises = current.exercises.toMutableList().apply {
            set(undo.exerciseIndex, row.copy(doneSets = undo.doneSetsBefore))
        }
        setSession(
            current.copy(
                exercises = exercises,
                exerciseIndex = undo.exerciseIndex,
                // Числа плиток — те, что были на экране у этого подхода.
                phase = undo.phase.copy(exercise = row.exercise, totalSets = row.exercise.sets),
                restOver = false,
                undo = null
            )
        )
        scheduleIdleReminderIfActive()
        return true
    }

    /** Переход по шторке выбора упражнения: без сброса идущего отдыха. */
    fun moveToExercise(index: Int) {
        val current = present ?: return
        if (index == current.exerciseIndex) return
        val target = current.exercises.getOrNull(index) ?: return
        if (current.isFinishing || !current.phase.isInProgress || target.isSkipped) return
        registerInteraction()
        selectExercise(current, index)
    }

    /** Возвращает true, если вместо пропуска нужно показать подтверждение завершения. */
    fun skipExercise(index: Int, confirmFinish: Boolean = false): Boolean {
        val current = present ?: return false
        if (current.isFinishing || !current.phase.isInProgress) return false
        if (current.exercises.getOrNull(index)?.hasRemainingSets != true) return false

        val updated = current.withExerciseSkipped(index, true)
        val next = updated.nextUnfinishedIndex()
        if (next == null && !updated.exercises[updated.exerciseIndex].hasRemainingSets) {
            if (!confirmFinish) return true
            registerInteraction()
            // До успешной записи сохраняем исходное состояние: при сбое можно повторить пропуск.
            finishSession(current, skippedIndex = index)
            return false
        }

        registerInteraction()
        if (index == current.exerciseIndex && next != null) {
            selectExercise(updated, next)
        } else {
            setSession(updated.copy(undo = updated.undo?.takeUnless { it.exerciseIndex == index }))
            scheduleIdleReminderIfActive()
        }
        return false
    }

    fun restoreExercise(index: Int) {
        val current = present ?: return
        if (current.isFinishing || !current.phase.isInProgress) return
        if (current.exercises.getOrNull(index)?.isSkipped != true) return
        registerInteraction()
        setSession(current.withExerciseSkipped(index, false))
        scheduleIdleReminderIfActive()
    }

    private fun WorkoutSession.Present.withExerciseSkipped(index: Int, skipped: Boolean): WorkoutSession.Present {
        val updated = exercises.toMutableList()
        updated[index] = updated[index].copy(isSkipped = skipped)
        return copy(exercises = updated)
    }

    private fun selectExercise(current: WorkoutSession.Present, index: Int) {
        val target = current.exercises[index]
        // Ушли с последнего подхода — следующий закрытый подход записывается заново.
        finishPending = false
        val rest = current.phase as? WorkoutExecutionState.Rest
        val nextPhase = rest?.copy(
            exercise = target.exercise,
            currentSet = target.nextSet,
            totalSets = target.exercise.sets
        ) ?: WorkoutExecutionState.Active(
            exercise = target.exercise,
            currentSet = target.nextSet,
            totalSets = target.exercise.sets
        )
        setSession(
            current.copy(
                exerciseIndex = index,
                phase = nextPhase,
                restOver = false,
                // Позиция выбрана руками — откат к прошлому подходу её бы молча перебил.
                undo = null
            )
        )
        if (rest != null && index != current.exerciseIndex) {
            notifications.updateNotification(target.exercise.name, target.nextSet, target.exercise.sets, restFinishAt)
        }
        scheduleIdleReminderIfActive()
    }

    /**
     * Суперсет на сегодня: текущее упражнение ведёт, [index] идёт вторым. Текущие индекс и фаза
     * не меняются — чередование начнётся с ближайшего подхода. Отказ, если упражнение то же,
     * одно из двух сделано или уже в паре.
     */
    fun pairWith(index: Int): Boolean {
        val current = present ?: return false
        if (current.isFinishing || !current.phase.isInProgress) return false
        val lead = current.exerciseIndex
        val target = current.exercises.getOrNull(index) ?: return false
        if (index == lead || !target.hasRemainingSets || !current.exercises[lead].hasRemainingSets) return false
        if (current.supersetOf(lead) != null || current.supersetOf(index) != null) return false
        registerInteraction()
        setSession(current.copy(supersets = current.supersets + Superset(lead = lead, second = index)))
        return true
    }

    /** Разъединить пару текущего упражнения; идущий переход доигрывается как есть. */
    fun unpair() {
        val current = present ?: return
        if (current.isFinishing) return
        val pair = current.supersetOf(current.exerciseIndex) ?: return
        registerInteraction()
        setSession(current.copy(supersets = current.supersets - pair))
    }

    /**
     * «+ в сегодняшнюю»: копия упражнения другой тренировки в конец сессии, только на сегодня.
     * Тренировка в БД не меняется. Одна копия на исходную строку (exercise.id сохраняется в
     * копии) — от двойного тапа. Текущие индекс и фаза не трогаются; это действие сессии.
     */
    fun addExerciseToday(exercise: Exercise): AddResult {
        val current = present ?: return AddResult.NO_SESSION
        if (current.isFinishing || !current.phase.isInProgress) return AddResult.NO_SESSION
        if (current.exercises.any { it.addedToday && it.exercise.id == exercise.id }) {
            return AddResult.ALREADY_ADDED
        }
        registerInteraction()
        setSession(current.copy(exercises = current.exercises + SessionExercise(exercise.copy(), addedToday = true)))
        return AddResult.ADDED
    }

    /**
     * Заметка: для строки шаблона — сначала БД, потом состояние, как было; у добавленного
     * упражнения exercise.id — строка чужой тренировки, его правка живёт только в сессии.
     */
    fun updateExerciseNote(index: Int, note: String) {
        if (present?.isFinishing == true) return
        registerInteraction()
        val row = present?.exercises?.getOrNull(index) ?: return
        if (row.addedToday) {
            applyNote(index, note)
            return
        }
        // Индекс, взятый до записи, остаётся верным: список только дописывается,
        // а смена сессии отменяет эту корутину вместе с sessionScope.
        sessionScope.launch {
            workoutRepository.updateExerciseNote(row.exercise.id, note)
            applyNote(index, note)
        }
    }

    private fun applyNote(index: Int, note: String) {
        updatePresent { current ->
            val row = current.exercises.getOrNull(index) ?: return@updatePresent current
            val updated = row.exercise.copy(note = note)
            val exercises = current.exercises.toMutableList().apply { set(index, row.copy(exercise = updated)) }
            val phase = current.phase
            val newPhase = when {
                index != current.exerciseIndex -> phase
                phase is WorkoutExecutionState.Active -> phase.copy(exercise = updated)
                phase is WorkoutExecutionState.Rest -> phase.copy(exercise = updated)
                else -> phase
            }
            current.copy(exercises = exercises, phase = newPhase)
        }
    }

    fun updateExerciseWeightAndReps(index: Int, weight: Double, extraWeight: Double, reps: Int) {
        val current = present ?: return
        if (current.isFinishing) return
        registerInteraction()
        val row = current.exercises.getOrNull(index) ?: return
        val updated = row.exercise.copy(weight = weight, extraWeight = extraWeight, reps = reps)
        val exercises = current.exercises.toMutableList().apply { set(index, row.copy(exercise = updated)) }

        // Сначала состояние, потом база: «Закончить подход» сразу после правки
        // должен записать новые значения, а не ждать окончания записи.
        // Плитки в Active берут числа из weight/extraWeight/reps фазы, а не из
        // exercise, поэтому одного обновления упражнения им мало. Во время отдыха
        // текущее упражнение — упражнение следующего подхода.
        val phase = current.phase
        val newPhase = when {
            index != current.exerciseIndex -> phase
            phase is WorkoutExecutionState.Active ->
                phase.copy(exercise = updated, weight = weight, extraWeight = extraWeight, reps = reps)
            phase is WorkoutExecutionState.Rest -> phase.copy(exercise = updated)
            else -> phase
        }
        setSession(current.copy(exercises = exercises, phase = newPhase))
        // Правка добавленного упражнения не трогает шаблон чужой тренировки.
        if (!row.addedToday) {
            sessionScope.launch {
                workoutRepository.updateExerciseWeightAndReps(row.exercise.id, weight, extraWeight, reps)
            }
        }
    }

    /**
     * Прошло и примерно осталось — для долгого нажатия на экране. Прошедшее считается как
     * сохраняемая длительность: без простоя, включая текущий незакрытый промежуток сверх порога.
     * Само нажатие действием не считается. null — тренировка не идёт.
     */
    fun workoutEta(now: Long = System.currentTimeMillis()): WorkoutEta? {
        val current = present ?: return null
        if (!current.phase.isInProgress || sessionStartedAt == 0L) return null
        val gapExcess = (now - lastInteractionAt - IDLE_EXCLUSION_THRESHOLD_MILLIS).coerceAtLeast(0L)
        val elapsed = (now - sessionStartedAt - excludedIdleMillis - gapExcess).coerceAtLeast(0L)
        return workoutEtaOf(current.exercises, current.exerciseIndex, current.phase, elapsed, _recordedSets.size)
    }

    /** Действие сессии для учёта простоя. Без аргумента — «сейчас»; [now] задают тесты. */
    fun registerInteraction(now: Long = System.currentTimeMillis()) {
        if (present?.isFinishing == true) return
        if (lastInteractionAt != 0L) {
            val gap = now - lastInteractionAt
            if (gap > IDLE_EXCLUSION_THRESHOLD_MILLIS) {
                excludedIdleMillis += gap - IDLE_EXCLUSION_THRESHOLD_MILLIS
            }
        }
        lastInteractionAt = now
        // Пользователь уже здесь — звать его к тренировке незачем.
        workoutAlerts.dismiss()
    }

    private fun scheduleIdleReminderIfActive() {
        idleReminderJob?.cancel()
        if (present?.phase is WorkoutExecutionState.Active) {
            idleReminderJob = sessionScope.launch {
                delay(IDLE_REMINDER_DELAY_MILLIS)
                showIdleReminderNotification()
            }
        }
    }

    private fun WorkoutSession.Present.withSetDone(setNumber: Int): WorkoutSession.Present {
        val row = exercises[exerciseIndex]
        if (setNumber <= row.doneSets) return this
        val list = exercises.toMutableList().apply { set(exerciseIndex, row.copy(doneSets = setNumber)) }
        return copy(exercises = list)
    }

    /** Следующее несделанное после текущего, с переходом в начало списка; текущее не в счёт. */
    private fun WorkoutSession.Present.nextUnfinishedIndex(): Int? {
        val after = (exerciseIndex + 1..exercises.lastIndex) + (0 until exerciseIndex)
        return after.firstOrNull { exercises[it].hasRemainingSets }
    }

    private fun setSession(value: WorkoutSession) {
        _session.value = value
        _runningWorkout.value = runningWorkoutOf(value)
    }

    private inline fun updatePresent(transform: (WorkoutSession.Present) -> WorkoutSession.Present) {
        val current = present ?: return
        setSession(transform(current))
    }

    private fun newSessionScope(): CoroutineScope =
        CoroutineScope(scope.coroutineContext + SupervisorJob(scope.coroutineContext.job))

    private fun showIdleReminderNotification() {
        val phase = present?.phase as? WorkoutExecutionState.Active ?: return
        notifications.showIdleReminderNotification(phase.exercise.name, phase.currentSet, phase.totalSets)
    }

    companion object {
        private const val TAG = "WorkoutSessionManager"
        internal const val IDLE_EXCLUSION_THRESHOLD_MILLIS = 10 * 60 * 1000L
        internal const val IDLE_REMINDER_DELAY_MILLIS = 5 * 60 * 1000L

        /** Переход внутри суперсета: дойти до второго тренажёра. */
        internal const val TRANSITION_MILLIS = 20_000L

        /** Шаг кнопки «+30 с» в уведомлении. */
        internal const val EXTRA_REST_MILLIS = 30_000L
    }
}
