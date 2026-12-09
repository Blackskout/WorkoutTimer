package ru.hopes.workouttimer.domain.model.export

import ru.hopes.workouttimer.domain.model.Workout
import ru.hopes.workouttimer.domain.model.Exercise

fun Workout.toExport(): ExportWorkout {
    return ExportWorkout(
        name = name,
        lastUseAt = lastUseAt,
        exercises = exercises.map { it.toExport() }
    )
}

fun Exercise.toExport(): ExportExercise {
    return ExportExercise(
        name = name,
        weight = weight,
        sets = sets,
        reps = reps,
        restTimeMillis = timeMillis,
        order = order,
        note = note,
        unit = unit.name,
        extraWeight = extraWeight
    )
}
