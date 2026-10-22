package com.regbridge.core.suggestion;

import java.util.List;

import jakarta.persistence.EntityManager;
import org.hibernate.query.NativeQuery;
import org.hibernate.type.StandardBasicTypes;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The AI's track record from reviewers' decisions, read-only, 2 statements whatever the data:
 * <ul>
 * <li>audit precision per model version: of the decided suggestions in the audit sample (flag "audit: ..."), how many
 * were approved. Only the audit sample: its suggestions are decided whatever they look like, so the share isn't
 * shaped by which suggestions reviewers chose to decide first.</li>
 * <li>miss rate: of the approved mappings on current requirements that are either manual or AI-suggested, how many
 * were added by hand (the AI didn't suggest them). Carried-forward and imported mappings are left out of both
 * sides. Limit: a manual mapping counts as a miss even if the AI never had a chance to suggest that pair.</li>
 * <li>review time: the median of the decisions' review_seconds (the visible time on the detail page, measured by the
 * browser; indicative, not tamper-proof), per model version and overall, with how many decisions are timed.</li>
 * </ul>
 */
@Service
@Transactional(readOnly = true)
public class AiMetricsService {

	private final EntityManager entityManager;

	public AiMetricsService(EntityManager entityManager) {
		this.entityManager = entityManager;
	}

	public AiMetrics metrics() {
		Object[] overall = overall();
		return new AiMetrics(AiMetrics.MINIMUM_DECISIONS, perModelVersion(),
				new AiMetrics.MissRate((Long) overall[0], (Long) overall[1]),
				new AiMetrics.ReviewTime((Double) overall[2], (Long) overall[3]));
	}

	private List<AiMetrics.ModelVersion> perModelVersion() {
		NativeQuery<?> query = entityManager.createNativeQuery("""
				with suggested as (
				  select m.suggestion_run_id, m.status::text as status, m.review_seconds,
				         exists (select 1 from unnest(m.flags) as f where f like 'audit%') as audit
				  from mapping m
				  where m.suggestion_run_id is not null
				)
				select r.model_name, r.model_version, bool_and(r.is_synthetic) as synthetic,
				       count(*) filter (where s.audit and s.status = 'approved') as approved,
				       count(*) filter (where s.audit and s.status = 'rejected') as rejected,
				       count(*) filter (where s.audit and s.status = 'pending') as pending,
				       percentile_cont(0.5) within group (order by s.review_seconds) as median_seconds,
				       count(s.review_seconds) as timed,
				       max(r.created_at) as newest
				from suggestion_run r
				left join suggested s on s.suggestion_run_id = r.id
				group by r.model_name, r.model_version
				order by newest desc, r.model_name, r.model_version
				""")
				.unwrap(NativeQuery.class)
				.addScalar("model_name", StandardBasicTypes.STRING)
				.addScalar("model_version", StandardBasicTypes.STRING)
				.addScalar("synthetic", StandardBasicTypes.BOOLEAN)
				.addScalar("approved", StandardBasicTypes.LONG)
				.addScalar("rejected", StandardBasicTypes.LONG)
				.addScalar("pending", StandardBasicTypes.LONG)
				.addScalar("median_seconds", StandardBasicTypes.DOUBLE)
				.addScalar("timed", StandardBasicTypes.LONG);
		return query.getResultList().stream()
				.map(row -> (Object[]) row)
				.map(row -> new AiMetrics.ModelVersion((String) row[0], (String) row[1], (Boolean) row[2], (Long) row[3],
						(Long) row[4], (Long) row[5], new AiMetrics.ReviewTime((Double) row[6], (Long) row[7])))
				.toList();
	}

	/** The miss-rate counts and the overall review time, in one statement: manual, ai, median, timed. */
	private Object[] overall() {
		return (Object[]) entityManager.createNativeQuery("""
				select (select count(*) from mapping m join requirement q on q.id = m.requirement_id
				        where m.status = 'approved' and q.is_current and m.origin = 'manual') as manual,
				       (select count(*) from mapping m join requirement q on q.id = m.requirement_id
				        where m.status = 'approved' and q.is_current and m.origin = 'ai_suggested') as ai,
				       (select percentile_cont(0.5) within group (order by review_seconds) from mapping) as median_seconds,
				       (select count(review_seconds) from mapping) as timed
				""")
				.unwrap(NativeQuery.class)
				.addScalar("manual", StandardBasicTypes.LONG)
				.addScalar("ai", StandardBasicTypes.LONG)
				.addScalar("median_seconds", StandardBasicTypes.DOUBLE)
				.addScalar("timed", StandardBasicTypes.LONG)
				.getSingleResult();
	}
}
