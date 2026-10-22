package com.regbridge.core.suggestion;

import java.util.List;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * GET /api/ai-metrics: a first look at how the AI's suggestions fare, from reviewers' decisions. Counts only: the UI
 * shows a share when at least {@code minimumDecisions} decisions back it, and otherwise says there aren't enough. Not
 * evaluation evidence (the AI service's promotion rule needs 30 audit decisions and more; regbridge-ai evaluate).
 *
 * @param minimumDecisions the fewest decisions behind a share the UI shows (below it: "not enough decisions yet")
 * @param perModelVersion  per model version, newest run first
 * @param missRate         approved manual vs approved AI-suggested mappings on current requirements
 * @param reviewTime       the median review time over every timed decision (any origin)
 */
public record AiMetrics(int minimumDecisions, List<ModelVersion> perModelVersion, MissRate missRate,
		ReviewTime reviewTime) {

	/** Shares need at least this many decisions behind them. */
	public static final int MINIMUM_DECISIONS = 10;

	/**
	 * One model version's audit sample: its suggestions flagged "audit: ..." (a random 20% of each run, decided
	 * whatever they look like), decided so far.
	 *
	 * @param synthetic  every run of this version was on synthetic data
	 * @param reviewTime the median review time of decisions on this version's suggestions (all, not only the audit
	 *                   sample)
	 */
	@Schema(name = "AiMetricsModelVersion")
	public record ModelVersion(String model, String modelVersion, boolean synthetic, long auditApproved,
			long auditRejected, long auditPending, ReviewTime reviewTime) {
	}

	/**
	 * How long reviewers looked before deciding: the visible time on the mapping's detail page, as their browser
	 * measured it (V10, mapping.review_seconds). Only decisions made on the detail page are timed.
	 *
	 * @param medianSeconds  the median over the timed decisions; null when there are none
	 * @param timedDecisions how many decisions carry a review time
	 */
	@Schema(name = "AiMetricsReviewTime")
	public record ReviewTime(Double medianSeconds, long timedDecisions) {
	}

	/**
	 * Approved mappings on current requirements by origin: added by hand (manual) or suggested by the AI. Carried
	 * forward and imported mappings are left out of both.
	 */
	@Schema(name = "AiMetricsMissRate")
	public record MissRate(long manualApproved, long aiSuggestedApproved) {
	}
}
