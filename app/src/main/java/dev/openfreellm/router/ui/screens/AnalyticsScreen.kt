package dev.openfreellm.router.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.openfreellm.router.data.model.RequestLogEntry
import dev.openfreellm.router.ui.MainViewModel
import dev.openfreellm.router.ui.theme.*
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun AnalyticsScreen(vm: MainViewModel) {
    val allLogs by vm.logs.collectAsState()
    var windowDays by remember { mutableStateOf(7) }

    val now = System.currentTimeMillis()
    val filtered = remember(allLogs, windowDays) {
        val cutoff = now - windowDays * 86_400_000L
        allLogs.filter { it.timestampMs >= cutoff }
    }

    val totalReqs = filtered.size
    val successCount = filtered.count { it.success }
    val successRate = if (totalReqs == 0) 0.0 else (successCount * 100.0) / totalReqs
    val inputTokens = filtered.sumOf { it.promptTokens.toLong() }
    val outputTokens = filtered.sumOf { it.completionTokens.toLong() }
    val latencies = filtered.filter { it.success && it.latencyMs > 0 }.map { it.latencyMs }.sorted()
    val avgLatency = latencies.average().takeIf { !it.isNaN() }?.toLong() ?: 0L
    val p95Latency = if (latencies.isEmpty()) 0L else latencies[((latencies.size - 1) * 0.95).toInt()]
    val avgTtft = filtered.filter { it.success && it.ttftMs > 0 }.map { it.ttftMs }.average().takeIf { !it.isNaN() }?.toLong() ?: 0L
    // Estimated commercial API savings (~$0.50 / 1M input + $1.50 / 1M output)
    val estSavingsUsd = (inputTokens / 1_000_000.0) * 0.50 + (outputTokens / 1_000_000.0) * 1.50

    // Bucket into 7 time slots for smooth Bezier line charts matching analytics.png
    val buckets = remember(filtered, windowDays) {
        val n = 7
        val spanMs = windowDays * 86_400_000L
        val startMs = now - spanMs
        val step = (spanMs / n).coerceAtLeast(1L)
        List(n) { i ->
            val bStart = startMs + i * step
            val bEnd = bStart + step
            val inBucket = filtered.filter { it.timestampMs in bStart until bEnd }
            TimeBucket(
                success = inBucket.count { it.success }.toFloat(),
                failures = inBucket.count { !it.success }.toFloat(),
                tokens = inBucket.sumOf { it.totalTokens.toLong() }.toFloat()
            )
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background),
        contentPadding = PaddingValues(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Header + [24h | 7d | 30d | 90d] selector (matches analytics.png)
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Analytics", style = MaterialTheme.typography.headlineSmall)
                    Spacer(Modifier.height(2.dp))
                    Text(
                        "Request volume, latency, token usage, and failures.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Row(
                    modifier = Modifier
                        .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(9.dp))
                        .padding(3.dp),
                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    listOf(1 to "24h", 7 to "7d", 30 to "30d", 90 to "90d").forEach { (days, lbl) ->
                        val sel = windowDays == days
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(if (sel) MaterialTheme.colorScheme.primary else Color.Transparent)
                                .clickable { windowDays = days }
                                .padding(horizontal = 8.dp, vertical = 5.dp)
                        ) {
                            Text(
                                lbl,
                                fontSize = 11.sp,
                                fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Normal,
                                color = if (sel) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }

        // Exact 8-card KPI grid matching analytics.png
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    EditorialKpiCard("REQUESTS", "$totalReqs", Modifier.weight(1f))
                    EditorialKpiCard("SUCCESS RATE", String.format("%.1f%%", successRate), Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    EditorialKpiCard("INPUT TOKENS", formatMetricNum(inputTokens), Modifier.weight(1f))
                    EditorialKpiCard("OUTPUT TOKENS", formatMetricNum(outputTokens), Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    EditorialKpiCard("AVG LATENCY", "$avgLatency ms", Modifier.weight(1f))
                    EditorialKpiCard("P95 LATENCY", "$p95Latency ms", Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    EditorialKpiCard("AVG TTFT", "$avgTtft ms", Modifier.weight(1f))
                    EditorialKpiCard("EST. SAVINGS", String.format("$%.2f", estSavingsUsd), Modifier.weight(1f))
                }
            }
        }

        // Requests over time smooth dual-curve chart (matches analytics.png!)
        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.surface)
                    .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(12.dp))
                    .padding(14.dp)
            ) {
                Text("Requests over time", style = MaterialTheme.typography.titleSmall)
                Spacer(Modifier.height(12.dp))
                SmoothCurveChart(
                    series = listOf(
                        buckets.map { it.success } to MaterialTheme.colorScheme.onSurface,
                        buckets.map { it.failures } to RoseIssue
                    ),
                    gridColor = MaterialTheme.colorScheme.outline
                )
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    ChartLegendDot(RoseIssue, "Failures")
                    Spacer(Modifier.width(14.dp))
                    ChartLegendDot(MaterialTheme.colorScheme.onSurface, "Success")
                }
            }
        }

        // Tokens over time smooth blue curve chart (matches analytics.png!)
        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.surface)
                    .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(12.dp))
                    .padding(14.dp)
            ) {
                Text("Tokens over time", style = MaterialTheme.typography.titleSmall)
                Spacer(Modifier.height(12.dp))
                SmoothCurveChart(
                    series = listOf(
                        buckets.map { it.tokens } to SpeedBlue
                    ),
                    gridColor = MaterialTheme.colorScheme.outline
                )
            }
        }

        // Recent requests log header
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Recent requests (${filtered.size})", style = MaterialTheme.typography.titleSmall)
                if (allLogs.isNotEmpty()) {
                    Text(
                        "Clear logs",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.clickable {
                            vm.store.clearLogs()
                            vm.emitMessage("Cleared logs")
                        }
                    )
                }
            }
        }

        if (filtered.isEmpty()) {
            item {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(10.dp))
                        .padding(16.dp)
                ) {
                    Text(
                        "No requests logged yet in this window. Send a chat in Playground or via the local Gateway.",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        } else {
            items(filtered.take(60), key = { it.id }) { entry ->
                EditorialLogRow(entry)
            }
        }
    }
}

private data class TimeBucket(val success: Float, val failures: Float, val tokens: Float)

@Composable
private fun EditorialKpiCard(label: String, value: String, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surface)
            .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(12.dp))
            .padding(horizontal = 14.dp, vertical = 12.dp)
    ) {
        Text(label, fontSize = 10.sp, letterSpacing = 0.6.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(4.dp))
        Text(value, fontSize = 20.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun SmoothCurveChart(
    series: List<Pair<List<Float>, Color>>,
    gridColor: Color
) {
    val maxVal = series.flatMap { it.first }.maxOrNull()?.coerceAtLeast(1f) ?: 1f
    val dash = PathEffect.dashPathEffect(floatArrayOf(6f, 6f), 0f)

    Canvas(modifier = Modifier.fillMaxWidth().height(130.dp)) {
        // Dashed horizontal gridlines
        for (i in 0..3) {
            val y = size.height * (i / 3f)
            drawLine(
                color = gridColor.copy(alpha = 0.7f),
                start = Offset(0f, y),
                end = Offset(size.width, y),
                strokeWidth = 1f,
                pathEffect = dash
            )
        }

        series.forEach { (points, color) ->
            if (points.size < 2) return@forEach
            val stepX = size.width / (points.size - 1).coerceAtLeast(1)
            val coords = points.mapIndexed { idx, v ->
                val x = idx * stepX
                val y = size.height - ((v / maxVal) * (size.height - 14f)) - 7f
                Offset(x, y)
            }
            val path = Path().apply {
                moveTo(coords.first().x, coords.first().y)
                for (i in 0 until coords.lastIndex) {
                    val p0 = coords[i]
                    val p1 = coords[i + 1]
                    val cx = (p0.x + p1.x) / 2f
                    cubicTo(cx, p0.y, cx, p1.y, p1.x, p1.y)
                }
            }
            drawPath(path = path, color = color, style = Stroke(width = 3.2f, cap = StrokeCap.Round))
        }
    }
}

@Composable
private fun ChartLegendDot(color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(7.dp).clip(CircleShape).background(color))
        Spacer(Modifier.width(5.dp))
        Text(label, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun EditorialLogRow(entry: RequestLogEntry) {
    val timeStr = remember(entry.timestampMs) {
        SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(entry.timestampMs))
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.surface)
            .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(10.dp))
            .padding(10.dp)
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(
                "${entry.platform}/${entry.modelId}",
                fontFamily = FontFamily.Monospace,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Text(
                if (entry.success) "200 · ${entry.latencyMs}ms" else "ERR ${entry.statusCode}",
                fontSize = 11.sp,
                color = if (entry.success) EmeraldHealthy else RoseIssue
            )
        }
        Text(
            "$timeStr · ${entry.strategyUsed} · ${entry.totalTokens} tok" +
                (if (entry.failoverCount > 0) " · ${entry.failoverCount} failover" else ""),
            fontSize = 11.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        if (!entry.errorMessage.isNullOrBlank()) {
            Text(entry.errorMessage, fontSize = 11.sp, color = RoseIssue, maxLines = 2)
        }
    }
}

private fun formatMetricNum(n: Long): String = when {
    n >= 1_000_000 -> String.format("%.1fM", n / 1_000_000.0)
    n >= 1_000 -> String.format("%.1fK", n / 1_000.0)
    else -> n.toString()
}
