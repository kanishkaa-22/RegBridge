package com.regbridge.core.suggestion;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import com.regbridge.core.common.db.TransactionSettings;
import com.regbridge.core.common.time.BusinessDate;
import com.regbridge.core.common.web.InvalidInputException;
import com.regbridge.core.common.web.ResourceNotFoundException;
import com.regbridge.core.suggestion.SuggestionRules.Classified;
import com.regbridge.core.suggestion.SuggestionRules.Facts;
import com.regbridge.core.suggestion.SuggestionRules.Pair;
import com.regbridge.core.suggestion.SuggestionRules.Suggestion;
import com.regbridge.core.suggestion.SuggestionRunResult.ItemResult;
import com.regbridge.core.user.AppUser;
import com.regbridge.core.user.ServiceAccess;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The AI service submits mapping suggestions. Only a service account may (ServiceAccess); every suggestion
 * becomes a pending ai_suggested mapping linked to this run, with its rationale and flags, or is skipped with a
 * reason (SkipReason). Nothing is approved here: reviewers decide as for any mapping. A fixed number of SQL
 * statements whatever the batch size. The V8 constraints and triggers are the safety net.
 */
@Service
public class SuggestionIntakeService {

	static final Duration LOCK_TIMEOUT = Duration.ofSeconds(3);

	private final ServiceAccess serviceAccess;
	private final SuggestionQueries queries;
	private final TransactionSettings transactionSettings;
	private final BusinessDate businessDate;

	public SuggestionIntakeService(ServiceAccess serviceAccess, SuggestionQueries queries,
			TransactionSettings transactionSettings, BusinessDate businessDate) {
		this.serviceAccess = serviceAccess;
		this.queries = queries;
		this.transactionSettings = transactionSettings;
		this.businessDate = businessDate;
	}

	@Transactional
	public SuggestionRunResult submit(UUID userId, SubmitSuggestionsRequest request) {
		// 1. Malformed input fails the whole request (400), before any database access
		if (request == null || request.model() == null) {
			throw new InvalidInputException("Field 'model' is required.");
		}
		String model = SuggestionRules.model("model.name", request.model().name());
		String version = SuggestionRules.model("model.version", request.model().version());
		String key = SuggestionRules.idempotencyKey(request.idempotencyKey());
		List<Suggestion> suggestions = SuggestionRules.suggestions(request.suggestions());

		// 2. Only an active service account; a retry with the same key returns the original run
		AppUser service = serviceAccess.requireService(userId);
		if (key != null) {
			Optional<UUID> earlier = queries.runByKey(service.getId(), key);
			if (earlier.isPresent()) {
				return replay(earlier.get());
			}
		}

		// 3. What the database knows about every submitted id, in bulk
		Set<UUID> requirementIds = new LinkedHashSet<>();
		Set<UUID> artifactIds = new LinkedHashSet<>();
		Set<Pair> pairs = new LinkedHashSet<>();
		for (Suggestion s : suggestions) {
			requirementIds.add(s.requirementId());
			artifactIds.add(s.artifactId());
			pairs.add(new Pair(s.requirementId(), s.artifactId()));
		}
		var requirements = queries.requirements(requirementIds);
		var artifacts = queries.artifacts(artifactIds, businessDate.today());
		Set<Pair> requirementProducts = new LinkedHashSet<>();
		for (Suggestion s : suggestions) {
			SuggestionRules.Artifact artifact = artifacts.get(s.artifactId());
			if (artifact != null) {
				requirementProducts.add(new Pair(s.requirementId(), artifact.productId()));
			}
		}
		Facts facts = new Facts(requirements, artifacts, queries.notApplicable(requirementProducts),
				queries.existingMappings(pairs));

		// 4. Classify (pure), then write as the service account
		List<Classified> classified = SuggestionRules.classify(suggestions, facts, businessDate.today(),
				service.isSynthetic());
		transactionSettings.auditActor(service.getId());
		transactionSettings.lockTimeout(LOCK_TIMEOUT);
		Optional<UUID> inserted = queries.insertRun(service.getId(), model, version, key, service.isSynthetic());
		if (inserted.isEmpty()) {   // a concurrent retry with the same key won
			return replay(queries.runByKey(service.getId(), key).orElseThrow());
		}
		UUID runId = inserted.get();
		List<SuggestionQueries.NewSuggestion> toCreate = new ArrayList<>();
		for (Classified c : classified) {
			if (c.skip() == null) {
				Suggestion s = c.suggestion();
				toCreate.add(new SuggestionQueries.NewSuggestion(s.requirementId(), s.artifactId(), s.confidence(),
						s.rationale(), s.flags()));
			}
		}
		Map<Pair, UUID> created = new HashMap<>();
		for (SuggestionQueries.PairMapping m : queries.insertSuggestions(runId, service.getId(), service.isSynthetic(), toCreate)) {
			created.put(new Pair(m.requirementId(), m.artifactId()), m.mappingId());
		}
		// pairs taken by a concurrent run between our lookup and our insert: report the winner's mapping
		Set<Pair> lost = new LinkedHashSet<>();
		for (SuggestionQueries.NewSuggestion s : toCreate) {
			Pair pair = new Pair(s.requirementId(), s.artifactId());
			if (!created.containsKey(pair)) {
				lost.add(pair);
			}
		}
		var winners = queries.winners(lost);

		// 5. Results in request order, and the counts on the run
		List<ItemResult> items = new ArrayList<>();
		Map<String, Long> skippedByReason = new LinkedHashMap<>();
		for (Classified c : classified) {
			Suggestion s = c.suggestion();
			ItemResult result = c.skip();
			if (result == null) {
				Pair pair = new Pair(s.requirementId(), s.artifactId());
				UUID mappingId = created.get(pair);
				result = mappingId != null ? ItemResult.created(s.index(), mappingId, s.confidence())
						: ItemResult.skipped(s.index(), SkipReason.pair_exists)
								.withExisting(winners.get(pair).id(), winners.get(pair).status());
			}
			if (result.reason() != null) {
				skippedByReason.merge(result.reason().name(), 1L, Long::sum);
			}
			items.add(result);
		}
		int skipped = (int) skippedByReason.values().stream().mapToLong(Long::longValue).sum();
		queries.recordCounts(runId, items.size(), items.size() - skipped, skipped, skippedByReason);
		return new SuggestionRunResult(queries.summary(runId).orElseThrow(), items, false);
	}

	private SuggestionRunResult replay(UUID runId) {
		return new SuggestionRunResult(queries.summary(runId)
				.orElseThrow(() -> new ResourceNotFoundException("suggestion-run", runId)), null, true);
	}
}
