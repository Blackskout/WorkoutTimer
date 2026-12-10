package ru.hopes.workouttimer.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import ru.hopes.workouttimer.data.dao.ExerciseDraft
import ru.hopes.workouttimer.data.dao.SessionSetDraft
import ru.hopes.workouttimer.data.dao.WorkoutDao
import ru.hopes.workouttimer.data.entity.ExerciseEntity
import ru.hopes.workouttimer.data.entity.WorkoutEntity
import ru.hopes.workouttimer.data.entity.WorkoutSessionEntity
import ru.hopes.workouttimer.data.mapper.toDomain
import ru.hopes.workouttimer.domain.model.RecordedSet
import ru.hopes.workouttimer.domain.model.Workout
import ru.hopes.workouttimer.domain.model.WorkoutSession
import ru.hopes.workouttimer.domain.repository.WidgetUpdater
import ru.hopes.workouttimer.domain.repository.WorkoutRepository
import javax.inject.Inject

class WorkoutRepositoryImpl @Inject constructor(
    private val dao: WorkoutDao,
    private val widgetUpdater: WidgetUpdater
) : WorkoutRepository {


    override fun getAllWorkouts(): Flow<List<Workout>> {
        return dao.getAllWorkouts().map { rows -> rows.map { Workout(it.id, it.name, emptyList(), it.lastUseAt) } }
    }

    override fun getAllWorkoutsWithExercise(): Flow<List<Workout>> {
        return dao.getAllWorkoutsWithExercises().map { rows -> rows.map { it.toDomain() } }
    }

    override suspend fun getWorkoutById(id: Int): Workout? {
        val withExercises = dao.getAllWorkoutsWithExercises()
            .map { list -> list.find { it.workout.id == id } }
            .firstOrNull()
        return withExercises?.toDomain()
    }

    override suspend fun updateWorkout(workout: Workout) {
        withContext(Dispatchers.IO) {
            dao.updateWorkoutResolvingCatalog(workout.id, workout.name, workout.exerciseDrafts())
        }
        widgetUpdater.requestUpdate()
    }

    override suspend fun deleteWorkout(workout: Workout) {
        withContext(Dispatchers.IO) {
            dao.deleteWorkoutWithExercises(WorkoutEntity(workout.id, workout.name, workout.lastUseAt))
        }
        widgetUpdater.requestUpdate()
    }

    override fun searchWorkoutUseCase(query: String): Flow<List<Workout>> {
        return dao.searchWorkouts(query).map { rows -> rows.map { it.toDomain() } }
    }

    override suspend fun addWorkout(workout: Workout): Int {
        val entity = WorkoutEntity(name = workout.name, lastUseAt = workout.lastUseAt)
        val id = dao.insertWorkoutResolvingCatalog(entity, workout.exerciseDrafts())
        widgetUpdater.requestUpdate()
        return id.toInt()
    }

    private fun Workout.exerciseDrafts() = exercises.map { exercise ->
        ExerciseDraft(
            exercise = ExerciseEntity(
                workoutId = id.toLong(), // DAO устанавливает ID в транзакции.
                name = exercise.name,
                weight = exercise.weight,
                sets = exercise.sets,
                reps = exercise.reps,
                restTimeMillis = exercise.timeMillis,
                orderInWorkout = exercise.order,
                note = exercise.note,
                catalogId = 0L,
                extraWeight = exercise.extraWeight
            ),
            unitIfNew = exercise.unit
        )
    }

    override suspend fun updateLastUseAt(workoutId: Int) {
        dao.updateLastUseAt(workoutId, System.currentTimeMillis())
        widgetUpdater.requestUpdate()
    }

    // Виджет обязан обновиться и здесь: иначе «Отменить пропуск» починит очередь
    // в приложении и оставит на домашнем экране неправильную.
    override suspend fun setLastUseAt(workoutId: Int, timestamp: Long) {
        dao.updateLastUseAt(workoutId, timestamp)
        widgetUpdater.requestUpdate()
    }

    override suspend fun getLastUseAt(workoutId: Int): Long? {
        return dao.getWorkoutById(workoutId)?.lastUseAt
    }

    override suspend fun updateExerciseNote(exerciseId: Int, note: String) {
        withContext(Dispatchers.IO) {
            dao.updateExerciseNote(exerciseId, note)
        }
    }

    override suspend fun updateExerciseWeightAndReps(exerciseId: Int, weight: Double, extraWeight: Double, reps: Int) {
        withContext(Dispatchers.IO) {
            dao.updateExerciseWeightAndReps(exerciseId, weight, extraWeight, reps)
        }
    }

    override suspend fun finishWorkoutSession(
        workoutId: Int,
        startedAt: Long,
        finishedAt: Long,
        durationMillis: Long,
        sets: List<RecordedSet>
    ) {
        dao.finishSession(
            WorkoutSessionEntity(
                workoutId = workoutId.toLong(),
                startedAt = startedAt,
                finishedAt = finishedAt,
                durationMillis = durationMillis
            ),
            sets.map {
                SessionSetDraft(
                    catalogId = it.catalogId,
                    exerciseName = it.exerciseName,
                    weight = it.weight,
                    extraWeight = it.extraWeight,
                    reps = it.reps,
                    unit = it.unit.name
                )
            }
        )
    }

    override fun getSessionsForWorkout(workoutId: Int): Flow<List<WorkoutSession>> {
        return dao.getSessionsForWorkout(workoutId.toLong()).map { sessions -> sessions.map { it.toDomain() } }
    }

    override fun getLastSessionDurations(): Flow<Map<Int, Long>> {
        return dao.getLastSessionDurations().map { list ->
            list.associate { it.workoutId.toInt() to it.durationMillis }
        }
    }
}
