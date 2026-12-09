package ru.hopes.workouttimer.domain.usecase

import ru.hopes.workouttimer.domain.repository.WorkoutRepository
import javax.inject.Inject
import ru.hopes.workouttimer.domain.model.Workout

class DeleteWorkoutUseCase @Inject constructor(
    private val repo: WorkoutRepository
) {
    suspend operator fun invoke(workout: Workout) {
        repo.deleteWorkout(workout)
    }
}
