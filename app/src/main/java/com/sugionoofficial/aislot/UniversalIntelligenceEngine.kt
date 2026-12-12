package com.sugionoofficial.aislot

import kotlin.math.ln
import kotlin.math.max

/**
 * Offline, game-isolated statistical diagnostics.
 *
 * This engine only analyses observations explicitly supplied by the app.
 * It cannot inspect a remote backend, recover hidden RNG state, or guarantee
 * a future outcome. A conditional forecast is exposed only when a simple
 * first-order Markov model beats a frequency baseline on chronological holdout data.
 */
data class GameObservation(
    val gameId: String,
    val outcome: String,
    val timestampMillis: Long
)

data class IntelligenceReport(
    val gameId: String,
    val sampleCount: Int,
    val outcomeCounts: Map<String, Int>,
    val outcomePercentages: Map<String, Double>,
    val entropyBits: Double,
    val holdoutCount: Int,
    val scoredHoldoutCount: Int,
    val baselineBrierScore: Double?,
    val transitionBrierScore: Double?,
    val relativeBrierImprovement: Double?,
    val forecastPercentages: Map<String, Double>?,
    val status: String,
    val explanation: String
) {
    val hasValidatedForecast: Boolean
        get() = forecastPercentages != null
}

object UniversalIntelligenceEngine {
    private const val MIN_TRAINING_SAMPLES = 100
    private const val MIN_HOLDOUT_SAMPLES = 100
    private const val MIN_TOTAL_SAMPLES = MIN_TRAINING_SAMPLES + MIN_HOLDOUT_SAMPLES + 134
    private const val MIN_TRANSITIONS_PER_STATE = 20
    private const val MIN_RELATIVE_IMPROVEMENT = 0.02
    private const val LAPLACE_ALPHA = 1.0

    fun analyze(
        gameId: String,
        observations: List<GameObservation>
    ): IntelligenceReport {
        val sequence = observations
            .asSequence()
            .filter { it.gameId == gameId && it.outcome.isNotBlank() }
            .sortedBy { it.timestampMillis }
            .toList()

        val counts = sequence.groupingBy { it.outcome }.eachCount().toSortedMap()
        val total = sequence.size
        val percentages = if (total == 0) emptyMap() else counts.mapValues {
            it.value * 100.0 / total
        }
        val entropy = calculateEntropy(counts, total)

        if (total < MIN_TOTAL_SAMPLES) {
            return IntelligenceReport(
                gameId, total, counts, percentages, entropy, 0, 0,
                null, null, null, null,
                "INSUFFICIENT_DATA",
                "Diperlukan minimal $MIN_TOTAL_SAMPLES hasil agar pembagian data kronologis menyediakan set pelatihan dan sedikitnya 100 sampel holdout."
            )
        }

        val splitIndex = (total * 0.70).toInt().coerceIn(MIN_TRAINING_SAMPLES, total - MIN_HOLDOUT_SAMPLES)
        val training = sequence.subList(0, splitIndex)
        val holdout = sequence.subList(splitIndex, total)
        val categories = training.map { it.outcome }.distinct().sorted()

        if (categories.size < 2) {
            return IntelligenceReport(
                gameId, total, counts, percentages, entropy, holdout.size, 0,
                null, null, null, null,
                "NOT_ENOUGH_VARIATION",
                "Data pelatihan hanya memiliki satu kategori hasil; model transisi belum dapat diuji."
            )
        }

        val globalCounts = training.groupingBy { it.outcome }.eachCount()
        val baseline = smoothedDistribution(categories, globalCounts, categories.size)
        val transitionCounts = mutableMapOf<String, MutableMap<String, Int>>()
        for (index in 1 until training.size) {
            val previous = training[index - 1].outcome
            val current = training[index].outcome
            if (previous in categories && current in categories) {
                val row = transitionCounts.getOrPut(previous) { mutableMapOf() }
                row[current] = (row[current] ?: 0) + 1
            }
        }

        var baselineLoss = 0.0
        var transitionLoss = 0.0
        var scored = 0
        for (index in holdout.indices) {
            val actual = holdout[index].outcome
            if (actual !in categories) continue
            val previous = if (index == 0) training.last().outcome else holdout[index - 1].outcome
            val row = transitionCounts[previous]
            if (row == null || row.values.sum() < MIN_TRANSITIONS_PER_STATE) continue

            baselineLoss += multiclassBrier(baseline, actual, categories)
            val conditional = smoothedDistribution(categories, row, categories.size)
            transitionLoss += multiclassBrier(conditional, actual, categories)
            scored++
        }

        if (scored < MIN_HOLDOUT_SAMPLES) {
            return IntelligenceReport(
                gameId, total, counts, percentages, entropy, holdout.size, scored,
                null, null, null, null,
                "VALIDATION_INSUFFICIENT",
                "Data holdout belum cukup untuk menguji pola transisi secara andal."
            )
        }

        val baselineBrier = baselineLoss / scored
        val transitionBrier = transitionLoss / scored
        val improvement = if (baselineBrier <= 0.0) 0.0
            else (baselineBrier - transitionBrier) / baselineBrier

        val latestOutcome = sequence.last().outcome
        val latestRow = transitionCounts[latestOutcome]
        val latestTransitionCount = latestRow?.values?.sum() ?: 0
        val isValidated = improvement >= MIN_RELATIVE_IMPROVEMENT &&
            latestTransitionCount >= MIN_TRANSITIONS_PER_STATE

        val forecast = if (isValidated && latestRow != null) {
            smoothedDistribution(categories, latestRow, categories.size)
                .mapValues { it.value * 100.0 }
        } else null

        return IntelligenceReport(
            gameId = gameId,
            sampleCount = total,
            outcomeCounts = counts,
            outcomePercentages = percentages,
            entropyBits = entropy,
            holdoutCount = holdout.size,
            scoredHoldoutCount = scored,
            baselineBrierScore = baselineBrier,
            transitionBrierScore = transitionBrier,
            relativeBrierImprovement = improvement * 100.0,
            forecastPercentages = forecast,
            status = if (isValidated) "HOLDOUT_SIGNAL_DETECTED" else "NO_VALIDATED_SIGNAL",
            explanation = if (isValidated) {
                "Model transisi mengungguli baseline pada data holdout. Persentase adalah estimasi statistik, bukan kepastian."
            } else {
                "Belum ada bukti out-of-sample yang cukup bahwa urutan hasil membantu memprediksi keluaran berikutnya."
            }
        )
    }

    private fun smoothedDistribution(
        categories: List<String>,
        counts: Map<String, Int>,
        categoryCount: Int
    ): Map<String, Double> {
        val denominator = counts.values.sum() + LAPLACE_ALPHA * categoryCount
        return categories.associateWith { category ->
            ((counts[category] ?: 0) + LAPLACE_ALPHA) / denominator
        }
    }

    private fun multiclassBrier(
        probabilities: Map<String, Double>,
        actual: String,
        categories: List<String>
    ): Double {
        return categories.sumOf { category ->
            val observed = if (category == actual) 1.0 else 0.0
            val error = (probabilities[category] ?: 0.0) - observed
            error * error
        }
    }

    private fun calculateEntropy(counts: Map<String, Int>, total: Int): Double {
        if (total <= 0) return 0.0
        return counts.values.sumOf { count ->
            val probability = count.toDouble() / total
            -probability * (ln(probability) / ln(2.0))
        }
    }
}
