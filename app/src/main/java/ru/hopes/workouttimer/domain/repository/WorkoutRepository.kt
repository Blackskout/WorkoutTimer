package ru.hopes.workouttimer.domain.repository

import kotlinx.coroutines.flow.Flow
import ru.hopes.workouttimer.domain.model.RecordedSet
import ru.hopes.workouttimer.domain.model.Workout
import ru.hopes.workouttimer.domain.model.WorkoutSession

interface WorkoutRepository {
        /** Только заголовки тренировок; упражнения читает getAllWorkoutsWithExercise. */
        fun getAllWorkouts(): Flow<List<Workout>>
        fun getAllWorkoutsWithExercise(): Flow<List<Workout>>
        suspend fun getWorkoutById(id: Int): Workout?
        suspend fun addWorkout(workout: Workout): Int
        suspend fun updateWorkout(workout: Workout)
        suspend fun deleteWorkout(workout: Workout)
        fun searchWorkoutUseCase(query: String): Flow<List<Workout>>
        suspend fun updateLastUseAt(workoutId: Int)
        suspend fun setLastUseAt(workoutId: Int, timestamp: Long)
        suspend fun getLastUseAt(workoutId: Int): Long?
        suspend fun updateExerciseNote(exerciseId: Int, note: String)
        suspend fun updateExerciseWeightAndReps(exerciseId: Int, weight: Double, extraWeight: Double, reps: Int)
        suspend fun finishWorkoutSession(
            workoutId: Int,
            startedAt: Long,
            finishedAt: Long,
            durationMillis: Long,
            sets: List<RecordedSet>
        )
        fun getSessionsForWorkout(workoutId: Int): Flow<List<WorkoutSession>>
        fun getLastSessionDurations(): Flow<Map<Int, Long>>
}
