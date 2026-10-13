package com.regbridge.core.imports;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.regbridge.core.common.db.TransactionSettings;
import com.regbridge.core.common.web.InvalidInputException;
import com.regbridge.core.common.web.ResourceNotFoundException;
import com.regbridge.core.mapping.CommentRequiredException;
import com.regbridge.core.mapping.CommentTooLongException;
import com.regbridge.core.mapping.SyntheticRealMixException;
import com.regbridge.core.requirement.Regulation;
import com.regbridge.core.requirement.Regulator;
import com.regbridge.core.user.AppUser;
import com.regbridge.core.user.NotAllowedToReviewException;
import com.regbridge.core.user.ReviewerAccess;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Regulation import with maker-checker. Creating a batch only writes import_batch and import_item; nothing
 * else changes until a different reviewer confirms. Confirmation writes, in one transaction: the regulation
 * (if new), a source_snapshot of the document, and the requirement rows (new ones current, changed wording
 * superseding the old row, retired sections no longer current), which is when coverage and change impact see
 * them. Every rule is checked here first; the V7 constraints and triggers are the safety net.
 */
@Service
public class ImportService {

	static final int MAX_COMMENT_LENGTH = 2000;
	static final Duration LOCK_TIMEOUT = Duration.ofSeconds(3);

	private final ReviewerAccess reviewerAccess;
	private final ImportQueries queries;
	private final ImportBatchRepository repository;
	private final ImportReadService reads;
	private final TransactionSettings transactionSettings;
	private final Clock clock;

	public ImportService(ReviewerAccess reviewerAccess, ImportQueries queries, ImportBatchRepository repository,
			ImportReadService reads, TransactionSettings transactionSettings, Clock clock) {
		this.reviewerAccess = reviewerAccess;
		this.queries = queries;
		this.repository = repository;
		this.reads = reads;
		this.transactionSettings = transactionSettings;
		this.clock = clock;
	}

	// ---------------- create (maker) ----------------

	@Transactional
	public ImportBatchDetail create(UUID userId, CreateImportRequest request) {
		// 1. Input that needs no database
		if (request == null || request.documentId() == null) {
			throw new InvalidInputException("Field 'documentId' is required.");
		}
		if ((request.regulationId() == null) == (request.newRegulation() == null)) {
			throw new InvalidInputException("Give exactly one of 'regulationId' (a new version) and 'newRegulation'.");
		}
		CreateImportRequest.NewRegulation newRegulation = request.newRegulation();
		if (newRegulation != null) {
			validate(newRegulation);
		}

		// 2. Who and what
		AppUser maker = reviewerAccess.requireReviewer(userId);
		ImportQueries.DocumentHead document = queries.document(request.documentId())
				.orElseThrow(() -> new ResourceNotFoundException("document", request.documentId()));
		if (maker.isSynthetic() && !document.synthetic()) {
			throw NotAllowedToReviewException.syntheticUserOnRealImport(maker);
		}
		queries.confirmedBatchForDocument(document.id()).ifPresent(batch -> {
			throw new DocumentAlreadyImportedException(document.id(), batch);
		});

		// 3. The target: an existing regulation, or a new citation that doesn't exist yet
		Regulation regulation = null;
		Regulator regulator = null;
		String lockKey;
		if (newRegulation == null) {
			regulation = queries.regulation(request.regulationId())
					.orElseThrow(() -> new ResourceNotFoundException("regulation", request.regulationId()));
			if (regulation.isSynthetic() != document.synthetic()) {
				throw new SyntheticRealMixException("The document is " + kind(document.synthetic())
						+ " but the regulation is " + kind(regulation.isSynthetic()) + ".");
			}
			lockKey = regulation.getId().toString();
		}
		else {
			regulator = queries.regulatorByCode(newRegulation.regulatorCode())
					.orElseThrow(() -> new RegulatorNotFoundException(newRegulation.regulatorCode().strip()));
			if (regulator.isSynthetic() != document.synthetic()) {
				throw new SyntheticRealMixException("The document is " + kind(document.synthetic())
						+ " but the regulator is " + kind(regulator.isSynthetic()) + ".");
			}
			UUID regulatorId = regulator.getId();
			queries.regulationByCitation(regulatorId, newRegulation.citation()).ifPresent(existing -> {
				throw new RegulationAlreadyExistsException(newRegulation.citation().strip(), existing);
			});
			lockKey = "new/" + regulatorId + "/" + newRegulation.citation().strip().toLowerCase(Locale.ROOT);
		}

		// 4. Classify (pure; 400 / 422 for bad items)
		List<ImportClassifier.Current> current = regulation == null ? List.of() : queries.currentRequirements(regulation.getId());
		List<ImportClassifier.Classified> items = ImportClassifier.classify(current, request.items(),
				request.retireSections(), newRegulation != null);

		// 5. Write: one pending batch per regulation / new citation (checked under the same lock as confirmation)
		transactionSettings.auditActor(maker.getId());
		transactionSettings.lockTimeout(LOCK_TIMEOUT);
		queries.lock(lockKey);
		String target = regulation != null ? "Regulation " + regulation.getCitation()
				: "New regulation " + newRegulation.citation().strip();
		(regulation != null ? queries.pendingBatchForRegulation(regulation.getId())
				: queries.pendingBatchForNewCitation(regulator.getId(), newRegulation.citation()))
				.ifPresent(pending -> {
					throw new ImportPendingExistsException(target, pending);
				});
		UUID batchId = queries.insertBatch(document.id(), regulation == null ? null : regulation.getId(), newRegulation,
				regulator == null ? null : regulator.getId(), maker.getId(), document.synthetic());
		for (ImportClassifier.Classified item : items) {
			queries.insertItem(batchId, item, document.synthetic());
		}
		return reads.get(batchId);
	}

	// ---------------- decide (checker; cancel by the maker) ----------------

	/** Confirms a pending batch: writes the regulation (if new), the snapshot and the requirement rows. */
	@Transactional
	public ImportBatchDetail confirm(UUID batchId, UUID userId, String comment) {
		String note = optionalComment(comment);
		AppUser checker = reviewerAccess.requireReviewer(userId);
		ImportBatch batch = lockForDecision(batchId, checker);
		if (batch.getCreatedBy().getId().equals(checker.getId())) {
			throw new ImportMakerCheckerException(batchId, checker.getDisplayName());
		}
		if (checker.isSynthetic() && !batch.isSynthetic()) {
			throw NotAllowedToReviewException.syntheticUserOnRealImport(checker);
		}
		queries.lock(batch.isNewRegulation()
				? "new/" + batch.getNewRegulatorId() + "/" + batch.getNewCitation().strip().toLowerCase(Locale.ROOT)
				: batch.getRegulationId().toString());

		// Fresh? Matched requirements still current, no new section current meanwhile, new citation still free
		List<ImportQueries.StoredItem> items = queries.items(batchId);
		List<String> stale = new ArrayList<>();
		if (batch.isNewRegulation()) {
			queries.regulationByCitation(batch.getNewRegulatorId(), batch.getNewCitation())
					.ifPresent(existing -> stale.add(batch.getNewCitation()));
		}
		else {
			stale.addAll(staleSections(items, queries.currentRequirements(batch.getRegulationId())));
		}
		if (!stale.isEmpty()) {
			throw new ImportStaleException(batchId, stale);
		}

		// Write the result as the checker
		ImportQueries.DocumentHead document = queries.document(batch.getDocumentId()).orElseThrow();
		UUID regulationId = batch.isNewRegulation() ? queries.insertRegulationFromBatch(batchId) : batch.getRegulationId();
		Regulation regulation = queries.regulation(regulationId).orElseThrow();
		UUID snapshotId = queries.insertSnapshot(regulationId, document);
		queries.endRequirements(items.stream()
				.filter(i -> i.action() == ImportItemAction.changed || i.action() == ImportItemAction.retire)
				.map(ImportQueries.StoredItem::matchedRequirementId).toList());
		for (ImportQueries.StoredItem item : items) {
			if (item.action() == ImportItemAction.new_ || item.action() == ImportItemAction.changed) {
				UUID created = queries.insertRequirement(regulationId, snapshotId, item.section(), item.verbatimText(),
						regulation.getTitle(), document.sourceUrl() + (item.page() == null ? "" : "#page=" + item.page()),
						document.retrievedAt(), item.action() == ImportItemAction.changed ? item.matchedRequirementId() : null,
						batchId, batch.isSynthetic());
				queries.recordCreatedRequirement(item.id(), created);
			}
		}
		batch.recordResult(regulationId, snapshotId);
		batch.decide(ImportStatus.confirmed, checker, now(), note);
		return reads.get(batchId);
	}

	/** Rejects a pending batch; the comment (why) is required. Nothing outside the batch changes. */
	@Transactional
	public ImportBatchDetail reject(UUID batchId, UUID userId, String comment) {
		String reason = optionalComment(comment);
		if (reason == null) {
			throw new CommentRequiredException();
		}
		AppUser checker = reviewerAccess.requireReviewer(userId);
		ImportBatch batch = lockForDecision(batchId, checker);
		if (batch.getCreatedBy().getId().equals(checker.getId())) {
			throw new ImportMakerCheckerException(batchId, checker.getDisplayName());
		}
		if (checker.isSynthetic() && !batch.isSynthetic()) {
			throw NotAllowedToReviewException.syntheticUserOnRealImport(checker);
		}
		batch.decide(ImportStatus.rejected, checker, now(), reason);
		return reads.get(batchId);
	}

	/** The maker withdraws their own pending batch (e.g. to correct it); the comment is optional. */
	@Transactional
	public ImportBatchDetail cancel(UUID batchId, UUID userId, String comment) {
		String note = optionalComment(comment);
		AppUser maker = reviewerAccess.requireReviewer(userId);
		ImportBatch batch = lockForDecision(batchId, maker);
		if (!batch.getCreatedBy().getId().equals(maker.getId())) {
			throw new NotImportCreatorException(batchId, batch.getCreatedBy().getDisplayName());
		}
		batch.decide(ImportStatus.cancelled, maker, now(), note);
		return reads.get(batchId);
	}

	private ImportBatch lockForDecision(UUID batchId, AppUser actor) {
		transactionSettings.auditActor(actor.getId());
		transactionSettings.lockTimeout(LOCK_TIMEOUT);
		ImportBatch batch = repository.findByIdForUpdate(batchId)
				.orElseThrow(() -> new ResourceNotFoundException("import", batchId));
		if (batch.getStatus() != ImportStatus.pending) {
			throw new ImportAlreadyDecidedException(batchId, batch.getStatus());
		}
		return batch;
	}

	/** Sections whose classification no longer holds against the current requirements. */
	static List<String> staleSections(List<ImportQueries.StoredItem> items, List<ImportClassifier.Current> current) {
		Set<UUID> currentIds = new HashSet<>();
		Map<String, UUID> currentByKey = new HashMap<>();
		for (ImportClassifier.Current c : current) {
			currentIds.add(c.id());
			currentByKey.put(Sections.key(c.section()), c.id());
		}
		Set<UUID> ending = new HashSet<>();
		for (ImportQueries.StoredItem item : items) {
			if (item.action() == ImportItemAction.changed || item.action() == ImportItemAction.retire) {
				ending.add(item.matchedRequirementId());
			}
		}
		List<String> stale = new ArrayList<>();
		for (ImportQueries.StoredItem item : items) {
			if (item.matchedRequirementId() != null && !currentIds.contains(item.matchedRequirementId())) {
				stale.add(item.section());
				continue;
			}
			if (item.action() == ImportItemAction.new_ || item.action() == ImportItemAction.changed) {
				UUID owner = currentByKey.get(Sections.key(item.section()));
				if (owner != null && !owner.equals(item.matchedRequirementId()) && !ending.contains(owner)) {
					stale.add(item.section());
				}
			}
		}
		return stale;
	}

	private Instant now() {
		return clock.instant().truncatedTo(ChronoUnit.MICROS);
	}

	private static void validate(CreateImportRequest.NewRegulation r) {
		require("newRegulation.regulatorCode", r.regulatorCode());
		require("newRegulation.citation", r.citation());
		require("newRegulation.title", r.title());
		DocumentService.httpUrl("newRegulation.url", r.url());
		if (r.citation().strip().length() > 300 || r.title().strip().length() > 1000) {
			throw new InvalidInputException("Field 'newRegulation.citation' (max 300) or 'newRegulation.title' (max 1000) is too long.");
		}
	}

	private static void require(String field, String value) {
		if (value == null || value.isBlank()) {
			throw new InvalidInputException("Field '%s' is required.".formatted(field));
		}
	}

	private static String kind(boolean synthetic) {
		return synthetic ? "synthetic test data" : "real";
	}

	static String optionalComment(String comment) {
		if (comment == null || comment.isBlank()) {
			return null;
		}
		String trimmed = comment.strip();
		if (trimmed.length() > MAX_COMMENT_LENGTH) {
			throw new CommentTooLongException(trimmed.length(), MAX_COMMENT_LENGTH);
		}
		return trimmed;
	}
}
