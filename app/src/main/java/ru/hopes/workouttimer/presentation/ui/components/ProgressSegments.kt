package ru.hopes.workouttimer.presentation.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import ru.hopes.workouttimer.presentation.ui.theme.WorkoutTimerTheme

@Composable
fun ProgressSegments(
    /** Сделан ли сегмент: по факту, а не по позиции — по шторке можно прыгать. */
    done: List<Boolean>,
    currentIndex: Int,
    modifier: Modifier = Modifier,
    skipped: List<Boolean> = emptyList()
) {
    if (done.isEmpty()) return
    val accent = MaterialTheme.colorScheme.primary
    val track = MaterialTheme.colorScheme.outline
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        done.forEachIndexed { index, isDone ->
            val color = when {
                index == currentIndex -> accent
                isDone -> accent.copy(alpha = 0.5f)
                else -> track
            }
            val shape = RoundedCornerShape(2.dp)
            val segment = Modifier.weight(1f).height(4.dp).clip(shape)
            if (skipped.getOrNull(index) == true) {
                Canvas(segment) {
                    // Пропуск штрихом, ожидание сплошной линией.
                    val dash = 3.dp.toPx()
                    var left = 0f
                    while (left < size.width) {
                        drawRect(
                            color = track,
                            topLeft = androidx.compose.ui.geometry.Offset(left, 0f),
                            size = androidx.compose.ui.geometry.Size(dash.coerceAtMost(size.width - left), size.height)
                        )
                        left += dash * 2
                    }
                }
            } else {
                Row(segment.background(color)) {}
            }
        }
    }
}

@Preview(backgroundColor = 0xFF0B0B0F, showBackground = true)
@Composable
private fun ProgressSegmentsPreview() {
    WorkoutTimerTheme {
        ProgressSegments(
            done = listOf(true, false, true, false, false, false),
            currentIndex = 3,
            modifier = Modifier.padding(18.dp)
        )
    }
}
