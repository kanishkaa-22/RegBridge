package com.regbridge.core.impact;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.regbridge.core.common.time.BusinessDate;
import com.regbridge.core.common.web.PageResponse;
import com.regbridge.core.common.web.SortOptions;
import com.regbridge.core.impact.ImpactItem.NewVersionDecision;
import com.regbridge.core.impact.ImpactItem.RequirementRef;
import com.regbridge.core.impact.ImpactQueries.Filter;
import com.regbridge.core.impact.ImpactQueries.SummaryRow;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Change impact report, read-only: what needs reassessment after a requirement was superseded or an
 * artifact got a new version. The rules live in the database function change_impacts (V6); this service
 * supplies today (India) and the due-soon window, filters, sorts, adds the word diff and shapes it.
 */
@Service
@Transactional(readOnly = true)
public class ImpactService {

	/** Urgency sorts by how pressing it is, not alphabetically. */
	static final SortOptions SORT = SortOptions.of("c.item_id",
			List.of(SortOptions.key("urgency", "case c.urgency when 'overdue' then 0 when 'due_soon' then 1 "
							+ "when 'upcoming' then 2 else 3 end"),
					SortOptions.key("changeDate", "c.change_date"),
					SortOptions.key("section", "c.new_section"),
					SortOptions.key("product", "c.product_code"),
					SortOptions.key("type", "c.impact_type")),
			Sort.by("urgency", "changeDate", "section", "product"));

	private final ImpactQueries queries;
	private final BusinessDate businessDate;
	private final int dueSoonDays;

	public ImpactService(ImpactQueries queries, BusinessDate businessDate,
			@Value("${regbridge.impact.due-soon-days:90}") int dueSoonDays) {
		if (dueSoonDays < 0) {
			throw new IllegalArgumentException("regbridge.impact.due-soon-days must be 0 or more; got " + dueSoonDays);
		}
		this.queries = queries;
		this.businessDate = businessDate;
		this.dueSoonDays = dueSoonDays;
	}

	/** One page of items (1 or 2 statements). */
	public PageResponse<ImpactItem> list(UUID regulationId, UUID productId, ImpactType type, ImpactState state,
			ImpactUrgency urgency, Pageable pageable) {
		LocalDate today = businessDate.today();
		SortOptions.Resolved sort = SORT.resolve(pageable.getSort());
		Map<String, List<WordDiff.Segment>> diffs = new HashMap<>();   // one diff per wording pair per page
		return PageResponse.of(queries.items(new Filter(today, dueSoonDays, regulationId, productId, type, state, urgency),
				sort, pageable).map(row -> toItem(row, today, diffs)), sort.applied());
	}

	/** Summary counts (1 statement). */
	public ImpactSummary summary(UUID regulationId, UUID productId) {
		LocalDate today = businessDate.today();
		SummaryRow r = queries.summary(new Filter(today, dueSoonDays, regulationId, productId, null, null, null));
		return new ImpactSummary(today, dueSoonDays, r.total(), r.open(), r.resolved(),
				new ImpactSummary.ByType(new ImpactSummary.StateCounts(r.requirementOpen(), r.requirementResolved()),
						new ImpactSummary.StateCounts(r.artifactOpen(), r.artifactResolved())),
				new ImpactSummary.OpenByProgress(r.openNone(), r.openPending()),
				new ImpactSummary.OpenByUrgency(r.overdue(), r.dueSoon(), r.upcoming(), r.noEndDate()),
				new ImpactSummary.Changes(r.supersededRequirementsWithItems(), r.artifactFamiliesWithItems()),
				r.synthetic());
	}

	static ImpactItem toItem(ImpactRow row, LocalDate today, Map<String, List<WordDiff.Segment>> diffs) {
		ImpactType type = ImpactType.valueOf(row.impactType());
		ImpactState state = ImpactState.valueOf(row.state());
		ImpactProgress progress = ImpactProgress.valueOf(row.progress());
		boolean mapping = row.sourceKind().equals("mapping");
		ImpactItem.Wording wording = row.oldText() == null ? null : new ImpactItem.Wording(row.oldText(), row.newText(),
				diffs.computeIfAbsent(row.oldRequirementId() + "/" + row.newRequirementId(),
						key -> WordDiff.diff(row.oldText(), row.newText())));
		boolean carriable = progress == ImpactProgress.none && (!mapping || row.targetArtifactId() != null);
		return new ImpactItem(
				row.sourceKind() + ":" + row.itemId(),
				type, state, progress, ImpactUrgency.valueOf(row.urgency()),
				row.changeDate(), ChronoUnit.DAYS.between(today, row.changeDate()),
				new ImpactItem.RegulationRef(row.regulationId(), row.citation()),
				new ImpactItem.ProductRef(row.productId(), row.productCode()),
				new ImpactItem.Source(row.sourceKind(), row.itemId(),
						new RequirementRef(row.oldRequirementId(), row.oldSection(),
								row.oldRequirementId().equals(row.newRequirementId())),
						row.sourceArtifactId() == null ? null : new ImpactItem.SourceArtifact(row.sourceArtifactId(),
								row.sourceArtifactType(), row.sourceArtifactCode(), row.sourceArtifactVersion(),
								row.sourceExpirationDate()),
						row.sourceReviewedBy(), row.sourceReviewedAt()),
				new ImpactItem.Target(new RequirementRef(row.newRequirementId(), row.newSection(), true),
						row.targetArtifactId() == null ? null : new ImpactItem.TargetArtifact(row.targetArtifactId(),
								row.sourceArtifactCode(), row.targetArtifactVersion(), row.targetEffectiveDate())),
				new NewVersionDecision(row.decisionMappingId(), row.decisionApplicabilityId(), row.carriedForward()),
				wording,
				carriable ? (mapping ? "/api/mappings/" : "/api/applicability/") + row.itemId() + "/carry-forward" : null,
				row.synthetic());
	}
}
