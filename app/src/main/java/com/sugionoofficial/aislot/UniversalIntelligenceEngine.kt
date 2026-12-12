package com.sugionoofficial.aislot

import kotlin.math.ln

/**
 * Offline, game-isolated multi-model diagnostics.
 *
 * Models are compared on chronological holdout observations. No model can
 * inspect a remote backend, recover hidden RNG state, or guarantee outcomes.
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
    val explanation: String,
    val selectedModel: String = "NONE"
) {
    val hasValidatedForecast: Boolean
        get() = forecastPercentages != null
}

object UniversalIntelligenceEngine {
    private const val MIN_TRAINING_SAMPLES = 100
    private const val MIN_HOLDOUT_SAMPLES = 100
    private const val MIN_TOTAL_SAMPLES = MIN_TRAINING_SAMPLES + MIN_HOLDOUT_SAMPLES + 134
    private const val MIN_CONTEXT_TRANSITIONS = 20
    private const val MIN_SCORED_HOLDOUT = 100
    private const val MIN_RELATIVE_IMPROVEMENT = 0.02
    private const val LAPLACE_ALPHA = 1.0

    private data class Candidate(
        val name: String,
        val order: Int,
        val counts: Map<String, Map<String, Int>>
    )

    private data class Score(
        val candidate: Candidate,
        val baselineBrier: Double,
        val modelBrier: Double,
        val scored: Int,
        val latestCounts: Map<String, Int>?
    ) {
        val improvement: Double
            get() = if (baselineBrier <= 0.0) 0.0
            else (baselineBrier - modelBrier) / baselineBrier
    }

    fun analyze(
        gameId: String,
        observations: List<GameObservation>
    ): IntelligenceReport {
        // Filter by profile before any statistics are calculated.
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
            return report(
                gameId, total, counts, percentages, entropy, 0, 0,
                null, null, null, null, "INSUFFICIENT_DATA",
                "Diperlukan minimal $MIN_TOTAL_SAMPLES hasil untuk pelatihan dan pengujian kronologis."
            )
        }

        val splitIndex = (total * 0.70).toInt()
            .coerceIn(MIN_TRAINING_SAMPLES, total - MIN_HOLDOUT_SAMPLES)
        val training = sequence.subList(0, splitIndex)
        val holdout = sequence.subList(splitIndex, total)
        val categories = training.map { it.outcome }.distinct().sorted()

        if (categories.size < 2) {
            return report(
                gameId, total, counts, percentages, entropy, holdout.size, 0,
                null, null, null, null, "NOT_ENOUGH_VARIATION",
                "Data pelatihan hanya memiliki satu kategori hasil."
            )
        }

        val globalCounts = training.groupingBy { it.outcome }.eachCount()
        val baseline = smoothedDistribution(categories, globalCounts)
        val candidates = listOf(
            buildCandidate("MARKOV_1_STEP", 1, training, categories),
            buildCandidate("SEQUENCE_2_STEP", 2, training, categories)
        )

        val scores = candidates.mapNotNull { candidate ->
            scoreCandidate(candidate, training, holdout, categories, baseline)
        }.filter { it.scored >= MIN_SCORED_HOLDOUT }

        if (scores.isEmpty()) {
            return report(
                gameId, total, counts, percentages, entropy, holdout.size, 0,
                null, null, null, null, "VALIDATION_INSUFFICIENT",
                "Belum ada model yang memiliki sedikitnya $MIN_SCORED_HOLDOUT sampel holdout dengan dukungan konteks yang cukup."
            )
        }

        val best = scores.maxByOrNull { it.improvement }!!
        val latestContext = contextKey(sequence, sequence.lastIndex, best.candidate.order)
        val latestCounts = best.candidate.counts[latestContext]
        val latestSupport = latestCounts?.values?.sum() ?: 0
        val validated = best.improvement >= MIN_RELATIVE_IMPROVEMENT &&
            latestSupport >= MIN_CONTEXT_TRANSITIONS

        val forecast = if (validated && latestCounts != null) {
            smoothedDistribution(categories, latestCounts)
                .mapValues { it.value * 100.0 }
        } else null

        val improvementPercent = best.improvement * 100.0
        val explanation = if (validated) {
            "Model ${best.candidate.name} mengungguli baseline pada holdout kronologis sebesar " +
                "${format(improvementPercent)}%. Ini estimasi statistik, bukan kepastian."
        } else {
            "Belum ada bukti out-of-sample yang cukup. Model terbaik: ${best.candidate.name}; " +
                "perbaikan ${format(improvementPercent)}%, dukungan konteks terakhir $latestSupport."
        }

        return report(
            gameId = gameId,
            total = total,
            counts = counts,
            percentages = percentages,
            entropy = entropy,
            holdoutCount = holdout.size,
            scored = best.scored,
            baselineBrier = best.baselineBrier,
            modelBrier = best.modelBrier,
            improvement = improvementPercent,
            forecast = forecast,
            status = if (validated) "HOLDOUT_SIGNAL_DETECTED" else "NO_VALIDATED_SIGNAL",
            explanation = explanation,
            selectedModel = best.candidate.name
        )
    }

    private fun buildCandidate(
        name: String,
        order: Int,
        training: List<GameObservation>,
        categories: List<String>
    ): Candidate {
        val transitions = mutableMapOf<String, MutableMap<String, Int>>()
        for (index in order until training.size) {
            val context = contextKey(training, index, order)
            val outcome = training[index].outcome
            if (outcome !in categories) continue
            val row = transitions.getOrPut(context) { mutableMapOf() }
            row[outcome] = (row[outcome] ?: 0) + 1
        }
        return Candidate(name, order, transitions)
    }

    private fun scoreCandidate(
        candidate: Candidate,
        training: List<GameObservation>,
        holdout: List<GameObservation>,
        categories: List<String>,
        baseline: Map<String, Double>
    ): Score? {
        var baselineLoss = 0.0
        var modelLoss = 0.0
        var scored = 0

        for (index in holdout.indices) {
            val actual = holdout[index].outcome
            if (actual !in categories) continue

            val context = if (index < candidate.order) {
                val neededFromTraining = candidate.order - index
                if (neededFromTraining > training.size) continue
                (training.takeLast(neededFromTraining) + holdout.take(index))
                    .takeLast(candidate.order).joinToString("|") { it.outcome }
            } else {
                holdout.subList(index - candidate.order, index)
                    .joinToString("|") { it.outcome }
            }

            val row = candidate.counts[context] ?: continue
            if (row.values.sum() < MIN_CONTEXT_TRANSITIONS) continue

            val probabilities = smoothedDistribution(categories, row)
            baselineLoss += multiclassBrier(baseline, actual, categories)
            modelLoss += multiclassBrier(probabilities, actual, categories)
            scored++
        }

        if (scored == 0) return null
        val latestContext = if (candidate.order > training.size) null
            else training.takeLast(candidate.order).joinToString("|") { it.outcome }
        return Score(
            candidate,
            baselineLoss / scored,
            modelLoss / scored,
            scored,
            latestContext?.let { candidate.counts[it] }
        )
    }

    private fun contextKey(
        sequence: List<GameObservation>,
        index: Int,
        order: Int
    ): String {
        if (index < order) return ""
        return sequence.subList(index - order, index).joinToString("|") { it.outcome }
    }

    private fun smoothedDistribution(
        categories: List<String>,
        counts: Map<String, Int>
    ): Map<String, Double> {
        val denominator = counts.values.sum() + LAPLACE_ALPHA * categories.size
        return categories.associateWith { category ->
            ((counts[category] ?: 0) + LAPLACE_ALPHA) / denominator
        }
    }

    private fun multiclassBrier(
        probabilities: Map<String, Double>,
        actual: String,
        categories: List<String>
    ): Double = categories.sumOf { category ->
        val observed = if (category == actual) 1.0 else 0.0
        val error = (probabilities[category] ?: 0.0) - observed
        error * error
    }

    private fun calculateEntropy(counts: Map<String, Int>, total: Int): Double {
        if (total <= 0) return 0.0
        return counts.values.sumOf { count ->
            val probability = count.toDouble() / total
            -probability * (ln(probability) / ln(2.0))
        }
    }

    private fun format(value: Double): String =
        String.format(java.util.Locale.US, "%.1f", value)

    private fun report(
        gameId: String,
        total: Int,
        counts: Map<String, Int>,
        percentages: Map<String, Double>,
        entropy: Double,
        holdoutCount: Int,
        scored: Int,
        baselineBrier: Double?,
        modelBrier: Double?,
        improvement: Double?,
        forecast: Map<String, Double>?,
        status: String,
        explanation: String,
        selectedModel: String = "NONE"
    ) = IntelligenceReport(
        gameId, total, counts, percentages, entropy, holdoutCount, scored,
        baselineBrier, modelBrier, improvement, forecast, status, explanation,
        selectedModel
    )
}
