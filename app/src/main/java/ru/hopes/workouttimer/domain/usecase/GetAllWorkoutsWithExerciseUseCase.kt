package ru.hopes.workouttimer.domain.usecase

import kotlinx.coroutines.flow.Flow
import ru.hopes.workouttimer.domain.repository.WorkoutRepository
import javax.inject.Inject
import ru.hopes.workouttimer.domain.model.Workout

class GetAllWorkoutsWithExerciseUseCase @Inject constructor(
    private val repo: WorkoutRepository
) {
    operator fun invoke(): Flow<List<Workout>> {
        return repo.getAllWorkoutsWithExercise()
    }
}

