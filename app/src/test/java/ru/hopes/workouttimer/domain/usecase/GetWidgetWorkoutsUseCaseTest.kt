package ru.hopes.workouttimer.domain.usecase

import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import ru.hopes.workouttimer.domain.model.Exercise
import ru.hopes.workouttimer.domain.model.Workout

class GetWidgetWorkoutsUseCaseTest {

    private fun workoutWith(
        id: Int,
        name: String,
        lastUseAt: Long,
        exerciseCount: Int = 1
    ) = Workout(id = id, name = name, lastUseAt = lastUseAt,
        exercises = (1..exerciseCount).map { index ->
            Exercise(
                    id = index,
                    name = "Упражнение $index",
                    weight = 10.0,
                    sets = 3,
                    reps = 12,
                    timeMillis = 120_000L,
                    order = index,
                    note = "",
                    catalogId = index.toLong() + 1
                )
        }
    )

    private fun useCase(
        workouts: List<Workout> = emptyList(),
        durations: Map<Int, Long> = emptyMap()
    ): GetWidgetWorkoutsUseCase {
        val getAll = mockk<GetAllWorkoutsWithExerciseUseCase>()
        val getDurations = mockk<GetLastSessionDurationsUseCase>()
        every { getAll() } returns flowOf(workouts)
        every { getDurations() } returns flowOf(durations)
        return GetWidgetWorkoutsUseCase(getAll, getDurations)
    }

    @Test
    fun `sorts workouts by lastUseAt ascending`() = runTest {
        val result = useCase(
            workouts = listOf(
                workoutWith(id = 1, name = "Старая", lastUseAt = 100L),
                workoutWith(id = 2, name = "Свежая", lastUseAt = 300L),
                workoutWith(id = 3, name = "Средняя", lastUseAt = 200L)
            ),
            durations = mapOf(1 to 1_000L, 2 to 1_000L, 3 to 1_000L)
        )().first()

        assertEquals(listOf("Старая", "Средняя", "Свежая"), result.map { it.name })
    }

    @Test
    fun `puts a newly created workout with lastUseAt zero at the front`() = runTest {
        val result = useCase(
            workouts = listOf(
                workoutWith(id = 1, name = "Старая", lastUseAt = 100L),
                workoutWith(id = 2, name = "Новая", lastUseAt = 0L),
                workoutWith(id = 3, name = "Средняя", lastUseAt = 200L)
            ),
            // У «Новой» нет записанной сессии — это ожидаемо для только что созданной
            // тренировки, CreateWorkoutViewModel пишет ей lastUseAt = 0L.
            durations = mapOf(1 to 1_000L, 3 to 1_000L)
        )().first()

        assertEquals(listOf("Новая", "Старая", "Средняя"), result.map { it.name })
    }

    @Test
    fun `does not hoist an old workout without a recorded session above one with a smaller lastUseAt`() = runTest {
        // Регрессия на подход master: сортировка по отсутствию сессии подняла бы
        // «Без сессии» наверх, хотя её lastUseAt больше — а она просто сделана давно,
        // до того как сессии стали записываться, и «не деланной» не является.
        val result = useCase(
            workouts = listOf(
                workoutWith(id = 1, name = "Без сессии", lastUseAt = 50L),
                workoutWith(id = 2, name = "С сессией", lastUseAt = 30L)
            ),
            durations = mapOf(2 to 1_000L)
        )().first()

        assertEquals(listOf("С сессией", "Без сессии"), result.map { it.name })
    }

    @Test
    fun `puts the last session duration on the matching workout`() = runTest {
        val result = useCase(
            workouts = listOf(
                workoutWith(id = 7, name = "Ноги", lastUseAt = 100L),
                workoutWith(id = 9, name = "Спина", lastUseAt = 50L)
            ),
            durations = mapOf(7 to 3_120_000L)
        )().first()

        // После сортировки по возрастанию первой идёт «Спина» (lastUseAt = 50).
        assertEquals("Спина", result[0].name)
        assertNull(result[0].lastDurationMillis)
        assertEquals(3_120_000L, result[1].lastDurationMillis)
    }

    @Test
    fun `counts exercises of each workout`() = runTest {
        val result = useCase(
            workouts = listOf(workoutWith(id = 1, name = "Ноги", lastUseAt = 1L, exerciseCount = 7))
        )().first()

        assertEquals(7, result[0].exerciseCount)
    }

    @Test
    fun `returns an empty list when there are no workouts`() = runTest {
        assertEquals(emptyList<Any>(), useCase()().first())
    }

    @Test
    fun `returns an empty list instead of failing when the source flow throws`() = runTest {
        val getAll = mockk<GetAllWorkoutsWithExerciseUseCase>()
        val getDurations = mockk<GetLastSessionDurationsUseCase>()
        every { getAll() } returns flow { throw IllegalStateException("db is gone") }
        every { getDurations() } returns flowOf(emptyMap())

        val result = GetWidgetWorkoutsUseCase(getAll, getDurations)().first()

        assertEquals(emptyList<Any>(), result)
    }
}
