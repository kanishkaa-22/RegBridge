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
		return new AiMetrics(AiMetrics.MINIMUM_DECISIONS, perModelVersion(), missRate());
	}

	private List<AiMetrics.ModelVersion> perModelVersion() {
		NativeQuery<?> query = entityManager.createNativeQuery("""
				with audit as (
				  select m.suggestion_run_id, m.status::text as status
				  from mapping m
				  where m.suggestion_run_id is not null
				    and exists (select 1 from unnest(m.flags) as f where f like 'audit%')
				)
				select r.model_name, r.model_version, bool_and(r.is_synthetic) as synthetic,
				       count(a.status) filter (where a.status = 'approved') as approved,
				       count(a.status) filter (where a.status = 'rejected') as rejected,
				       count(a.status) filter (where a.status = 'pending') as pending,
				       max(r.created_at) as newest
				from suggestion_run r
				left join audit a on a.suggestion_run_id = r.id
				group by r.model_name, r.model_version
				order by newest desc, r.model_name, r.model_version
				""")
				.unwrap(NativeQuery.class)
				.addScalar("model_name", StandardBasicTypes.STRING)
				.addScalar("model_version", StandardBasicTypes.STRING)
				.addScalar("synthetic", StandardBasicTypes.BOOLEAN)
				.addScalar("approved", StandardBasicTypes.LONG)
				.addScalar("rejected", StandardBasicTypes.LONG)
				.addScalar("pending", StandardBasicTypes.LONG);
		return query.getResultList().stream()
				.map(row -> (Object[]) row)
				.map(row -> new AiMetrics.ModelVersion((String) row[0], (String) row[1], (Boolean) row[2], (Long) row[3],
						(Long) row[4], (Long) row[5]))
				.toList();
	}

	private AiMetrics.MissRate missRate() {
		Object[] row = (Object[]) entityManager.createNativeQuery("""
				select count(*) filter (where m.origin = 'manual') as manual,
				       count(*) filter (where m.origin = 'ai_suggested') as ai
				from mapping m
				join requirement q on q.id = m.requirement_id
				where m.status = 'approved' and q.is_current
				""")
				.unwrap(NativeQuery.class)
				.addScalar("manual", StandardBasicTypes.LONG)
				.addScalar("ai", StandardBasicTypes.LONG)
				.getSingleResult();
		return new AiMetrics.MissRate((Long) row[0], (Long) row[1]);
	}
}
