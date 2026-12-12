package ru.hopes.workouttimer.presentation.screen.creation

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import ru.hopes.workouttimer.domain.model.CatalogExercise
import ru.hopes.workouttimer.domain.model.Exercise
import ru.hopes.workouttimer.domain.model.ExerciseUnit
import ru.hopes.workouttimer.domain.model.Workout
import ru.hopes.workouttimer.domain.model.exerciseNameKey
import ru.hopes.workouttimer.domain.usecase.AddWorkoutUseCase
import ru.hopes.workouttimer.domain.usecase.GetWorkoutByIdUseCase
import ru.hopes.workouttimer.domain.usecase.ObserveCatalogUseCase
import ru.hopes.workouttimer.domain.usecase.UpdateWorkoutUseCase
import javax.inject.Inject

@HiltViewModel
class CreateWorkoutViewModel @Inject constructor(
    private val addWorkoutUseCase: AddWorkoutUseCase,
    private val getWorkoutByIdUseCase: GetWorkoutByIdUseCase,
    private val updateWorkoutUseCase: UpdateWorkoutUseCase,
    observeCatalogUseCase: ObserveCatalogUseCase
) : ViewModel() {

    private val _state = MutableStateFlow(CreateWorkoutState())
    val state = _state.asStateFlow()

    private var editingWorkoutId: Int? = null
    private var editingLastUseAt: Long? = null

    private companion object {
        const val TAG = "CreateWorkoutVM"
    }

    /** Слепок состояния после загрузки — с ним сравнивается текущее при выходе. */
    private var savedSnapshot: CreateWorkoutState = CreateWorkoutState()

    init {
        // Справочник — не правка: hasUnsavedChanges сравнивает только название и упражнения.
        observeCatalogUseCase()
            .onEach { catalog -> _state.update { it.copy(catalog = catalog) } }
            // Без подсказок редактор работает; падать из-за них нельзя.
            .catch { e -> Log.e(TAG, "Справочник упражнений не прочитан", e) }
            .launchIn(viewModelScope)
    }

    fun processCommand(command: CreateWorkoutCommand) {
        if (_state.value.isSaving || _state.value.isFinished) return
        when (command) {
            is CreateWorkoutCommand.ChangeWorkoutName -> {
                _state.update { it.copy(workoutName = command.name) }
            }

            is CreateWorkoutCommand.AddExercise -> {
                _state.update { state ->
                    val exercises = state.exercises
                    state.copy(
                        exercises = exercises + ExerciseItem(
                            id = (exercises.maxOfOrNull { it.id } ?: 0) + 1,
                            name = "",
                            weight = 0.0,
                            sets = 4,
                            reps = 12,
                            restTimeSeconds = 120,
                            note = ""
                        )
                    )
                }
            }

            is CreateWorkoutCommand.RemoveExercise -> {
                _state.update {
                    it.copy(exercises = it.exercises.filter { ex -> ex.id != command.id })
                }
            }

            is CreateWorkoutCommand.CloseExercise -> {
                // Упражнение без названия при сохранении всё равно отбрасывается; оставь мы его
                // в списке — пустая строка висела бы в редакторе и звала диалог «выйти без сохранения».
                _state.update {
                    it.copy(exercises = it.exercises.filterNot { ex -> ex.id == command.id && ex.name.isBlank() })
                }
            }

            is CreateWorkoutCommand.UpdateExercise -> {
                _state.update {
                    it.copy(
                        exercises = it.exercises.map { ex ->
                            if (ex.id == command.id) command.exercise else ex
                        }
                    )
                }
            }

            is CreateWorkoutCommand.MoveExercise -> {
                _state.update { state ->
                    val items = state.exercises
                    if (command.from !in items.indices || command.to !in items.indices) {
                        return@update state
                    }
                    val reordered = items.toMutableList().apply {
                        add(command.to, removeAt(command.from))
                    }
                    // order здесь не трогаем: он присваивается при сохранении
                    // через mapIndexed, поэтому порядок списка и есть порядок упражнений.
                    state.copy(exercises = reordered)
                }
            }

            is CreateWorkoutCommand.UpdateExerciseNote -> {
                _state.update {
                    it.copy(
                        exercises = it.exercises.map { ex ->
                            if (ex.id == command.id) ex.copy(note = command.note) else ex
                        }
                    )
                }
            }

            CreateWorkoutCommand.Save -> save(start = false)
            CreateWorkoutCommand.SaveAndStart -> if (editingWorkoutId == null) save(start = true)

            CreateWorkoutCommand.DismissSaveError -> {
                _state.update { it.copy(saveFailed = false) }
            }

            CreateWorkoutCommand.Back -> {
                _state.update { it.copy(isFinished = true) }
            }
        }

        if (command != CreateWorkoutCommand.Save && command != CreateWorkoutCommand.SaveAndStart && command != CreateWorkoutCommand.Back) {
            _state.update { current ->
                val changed = current.workoutName != savedSnapshot.workoutName ||
                        current.exercises != savedSnapshot.exercises
                if (current.hasUnsavedChanges == changed) current else current.copy(hasUnsavedChanges = changed)
            }
        }
    }

    private fun save(start: Boolean) {
        val snapshot = _state.value
        if (!snapshot.isSaveEnabled) return
        _state.update { it.copy(isSaving = true, saveFailed = false) }
        val existingId = editingWorkoutId
        viewModelScope.launch {
            val workout = Workout(
                id = existingId ?: 0,
                name = snapshot.workoutName,
                lastUseAt = editingLastUseAt ?: 0L,
                exercises = snapshot.exercises.filter { it.name.isNotBlank() }.mapIndexed { index, exercise ->
                    Exercise(
                        name = exercise.name,
                        weight = exercise.weight,
                        sets = exercise.sets,
                        reps = exercise.reps,
                        timeMillis = exercise.restTimeSeconds * 1000L,
                        order = index + 1,
                        note = exercise.note,
                        unit = snapshot.unitOf(exercise),
                        extraWeight = exercise.extraWeight
                    )
                }
            )
            val insertedId: Int? = try {
                if (existingId == null) {
                    addWorkoutUseCase(workout)
                } else {
                    updateWorkoutUseCase(workout)
                    null
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Не удалось сохранить тренировку", e)
                _state.update { it.copy(isSaving = false, saveFailed = true) }
                return@launch
            }
            _state.update {
                it.copy(isSaving = false, isFinished = true, startWorkoutId = insertedId.takeIf { start })
            }
        }
    }

    fun loadWorkout(workoutId: Int) {
        viewModelScope.launch {
            val workout = getWorkoutByIdUseCase(workoutId)
            workout?.let { w ->
                editingWorkoutId = w.id
                editingLastUseAt = w.lastUseAt
                // copy, а не новое состояние: справочник мог прийти раньше тренировки,
                // и без него в режиме правки пропали бы подсказки и единицы.
                _state.update {
                    it.copy(
                        workoutName = w.name,
                        exercises = w.exercises.map { ex ->
                            ExerciseItem(
                                id = ex.id,
                                name = ex.name,
                                weight = ex.weight,
                                sets = ex.sets,
                                reps = ex.reps,
                                restTimeSeconds = (ex.timeMillis / 1000).toInt(),
                                note = ex.note,
                                extraWeight = ex.extraWeight,
                                unitIfNew = ex.unit
                            )
                        },
                        isFinished = false,
                        hasUnsavedChanges = false,
                        saveFailed = false
                    )
                }
                savedSnapshot = _state.value
            }
        }
    }
}

sealed interface CreateWorkoutCommand {
    data class ChangeWorkoutName(val name: String) : CreateWorkoutCommand
    data class UpdateExercise(val id: Int, val exercise: ExerciseItem) : CreateWorkoutCommand
    data class AddExercise(val dummy: Unit = Unit) : CreateWorkoutCommand
    data class RemoveExercise(val id: Int) : CreateWorkoutCommand
    /** Лист упражнения закрыт: безымянное упражнение убирается. */
    data class CloseExercise(val id: Int) : CreateWorkoutCommand
    data class MoveExercise(val from: Int, val to: Int) : CreateWorkoutCommand
    data class UpdateExerciseNote(val id: Int, val note: String) : CreateWorkoutCommand
    data object SaveAndStart : CreateWorkoutCommand
    data object Save : CreateWorkoutCommand
    data object DismissSaveError : CreateWorkoutCommand
    data object Back : CreateWorkoutCommand
}

/**
 * Упражнение в редакторе. catalogId сюда не протаскивается — связь находится при
 * сохранении по ключу названия. extraWeight протаскивается: без него сохранение
 * обнуляло бы добавку к плите.
 */
data class ExerciseItem(
    val id: Int,
    val name: String,
    val weight: Double,
    val sets: Int,
    val reps: Int,
    val restTimeSeconds: Int,
    val note: String = "",
    val extraWeight: Double = 0.0,
    val unitIfNew: ExerciseUnit = ExerciseUnit.KG
)

data class CreateWorkoutState(
    val workoutName: String = "",
    val exercises: List<ExerciseItem> = emptyList(),
    val isFinished: Boolean = false,
    val isSaving: Boolean = false,
    val startWorkoutId: Int? = null,
    val hasUnsavedChanges: Boolean = false,
    val saveFailed: Boolean = false,
    val catalog: List<CatalogExercise> = emptyList()
) {
    val conflictingExerciseIds: Set<Int> by lazy {
        val existingKeys = catalog.mapTo(mutableSetOf()) { exerciseNameKey(it.name) }
        exercises.filter { it.name.isNotBlank() }
            .groupBy { exerciseNameKey(it.name) }
            .filter { (key, rows) ->
                key !in existingKeys && rows.any { it.unitIfNew != rows.first().unitIfNew }
            }
            .values.flatten().mapTo(mutableSetOf()) { it.id }
    }

    val isSaveEnabled: Boolean
        get() = !isSaving && !isFinished && workoutName.isNotBlank() &&
            exercises.any { it.name.isNotBlank() } && conflictingExerciseIds.isEmpty()

    fun suggestionsFor(item: ExerciseItem): List<CatalogExercise> = exerciseSuggestions(item.name, catalog)

    fun unitOf(item: ExerciseItem): ExerciseUnit = catalogUnitForName(item.name, catalog) ?: item.unitIfNew
}
