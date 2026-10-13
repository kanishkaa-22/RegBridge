package com.regbridge.core.suggestion;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;

import com.regbridge.core.common.db.PagedQueries;
import com.regbridge.core.common.web.SortOptions;
import com.regbridge.core.mapping.MappingStatus;
import com.regbridge.core.suggestion.SuggestionRules.Artifact;
import com.regbridge.core.suggestion.SuggestionRules.Existing;
import com.regbridge.core.suggestion.SuggestionRules.Pair;
import com.regbridge.core.suggestion.SuggestionRules.Requirement;
import com.regbridge.core.suggestion.SuggestionRunResult.SuggestionRunSummary;
import jakarta.persistence.EntityManager;
import org.hibernate.query.NativeQuery;
import org.hibernate.type.StandardBasicTypes;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Bulk lookups and writes for suggestion runs: every statement covers the whole batch (ids as one uuid[]
 * parameter, rows as one JSON parameter), so a run of 1 or 200 suggestions costs the same statements.
 */
@Repository
public class SuggestionQueries {

	private static final JsonMapper JSON = JsonMapper.builder().build();

	/** A row to insert: one validated suggestion that passed every rule. */
	record NewSuggestion(UUID requirementId, UUID artifactId, BigDecimal confidence, String rationale, List<String> flags) {
	}

	/** A created (or, after a lost race, existing) mapping of a pair. */
	record PairMapping(UUID requirementId, UUID artifactId, UUID mappingId, MappingStatus status) {
	}

	record Filter(String model, String modelVersion) {
	}

	private final EntityManager entityManager;

	public SuggestionQueries(EntityManager entityManager) {
		this.entityManager = entityManager;
	}

	// ---------------- lookups ----------------

	public Optional<UUID> runByKey(UUID createdBy, String idempotencyKey) {
		return entityManager.createNativeQuery(
				"select id from suggestion_run where created_by = :createdBy and idempotency_key = :key", UUID.class)
				.setParameter("createdBy", createdBy)
				.setParameter("key", idempotencyKey)
				.getResultList().stream().map(UUID.class::cast).findFirst();
	}

	/** The requirements with their current wording (null if the chain has none). */
	public Map<UUID, Requirement> requirements(Collection<UUID> ids) {
		List<?> rows = entityManager.createNativeQuery("""
				with recursive asked as (
				    select r.id, r.is_current, r.is_synthetic from requirement r where r.id = any(cast(:ids as uuid[]))
				), newer as (
				    select a.id as start_id, a.id, a.is_current, 0 as step from asked a
				    union all
				    select w.start_id, n.id, n.is_current, w.step + 1
				    from requirement n join newer w on n.supersedes_id = w.id
				    where w.step < 1000
				)
				select a.id, a.is_current, a.is_synthetic,
				       (select n.id from newer n where n.start_id = a.id and n.is_current limit 1) as current_id
				from asked a""")
				.unwrap(NativeQuery.class)
				.addScalar("id", StandardBasicTypes.UUID)
				.addScalar("is_current", StandardBasicTypes.BOOLEAN)
				.addScalar("is_synthetic", StandardBasicTypes.BOOLEAN)
				.addScalar("current_id", StandardBasicTypes.UUID)
				.setParameter("ids", uuidArray(ids))
				.getResultList();
		Map<UUID, Requirement> result = new HashMap<>();
		for (Object row : rows) {
			Object[] r = (Object[]) row;
			result.put((UUID) r[0], new Requirement((UUID) r[0], (Boolean) r[1], (Boolean) r[2], (UUID) r[3]));
		}
		return result;
	}

	/** The artifacts with the newest version of their family that hasn't expired on the day (future included). */
	public Map<UUID, Artifact> artifacts(Collection<UUID> ids, LocalDate today) {
		List<?> rows = entityManager.createNativeQuery("""
				select a.id, a.product_id, a.expiration_date, a.is_synthetic,
				       (select n.id from artifact n
				        where n.product_id = a.product_id and n.type = a.type and n.artifact_code = a.artifact_code
				          and (n.expiration_date is null or n.expiration_date > cast(:today as date))
				        order by n.version desc limit 1) as newest_id
				from artifact a where a.id = any(cast(:ids as uuid[]))""")
				.unwrap(NativeQuery.class)
				.addScalar("id", StandardBasicTypes.UUID)
				.addScalar("product_id", StandardBasicTypes.UUID)
				.addScalar("expiration_date", StandardBasicTypes.LOCAL_DATE)
				.addScalar("is_synthetic", StandardBasicTypes.BOOLEAN)
				.addScalar("newest_id", StandardBasicTypes.UUID)
				.setParameter("ids", uuidArray(ids))
				.setParameter("today", today)
				.getResultList();
		Map<UUID, Artifact> result = new HashMap<>();
		for (Object row : rows) {
			Object[] r = (Object[]) row;
			result.put((UUID) r[0], new Artifact((UUID) r[0], (UUID) r[1], (LocalDate) r[2], (Boolean) r[3], (UUID) r[4]));
		}
		return result;
	}

	/** Confirmed, not withdrawn not-applicable decisions for (requirement, product) pairs: pair -> decision id. */
	public Map<Pair, UUID> notApplicable(Collection<Pair> requirementProductPairs) {
		List<?> rows = entityManager.createNativeQuery("""
				select d.requirement_id, d.product_id, d.id
				from applicability_decision d
				join jsonb_to_recordset(cast(:pairs as jsonb)) as x(l uuid, r uuid) on x.l = d.requirement_id and x.r = d.product_id
				where d.kind = 'not_applicable' and d.status = 'confirmed'
				  and not exists (select 1 from applicability_decision w where w.supersedes_id = d.id and w.status = 'confirmed')""")
				.unwrap(NativeQuery.class)
				.addScalar("requirement_id", StandardBasicTypes.UUID)
				.addScalar("product_id", StandardBasicTypes.UUID)
				.addScalar("id", StandardBasicTypes.UUID)
				.setParameter("pairs", pairsJson(requirementProductPairs))
				.getResultList();
		Map<Pair, UUID> result = new HashMap<>();
		for (Object row : rows) {
			Object[] r = (Object[]) row;
			result.put(new Pair((UUID) r[0], (UUID) r[1]), (UUID) r[2]);
		}
		return result;
	}

	/** Existing mappings for (requirement, artifact) pairs, any status. */
	public Map<Pair, Existing> existingMappings(Collection<Pair> requirementArtifactPairs) {
		Map<Pair, Existing> result = new HashMap<>();
		for (PairMapping m : mappingsOf(requirementArtifactPairs)) {
			result.put(new Pair(m.requirementId(), m.artifactId()), new Existing(m.mappingId(), m.status()));
		}
		return result;
	}

	private List<PairMapping> mappingsOf(Collection<Pair> pairs) {
		List<?> rows = entityManager.createNativeQuery("""
				select m.requirement_id, m.artifact_id, m.id, m.status::text as status
				from mapping m
				join jsonb_to_recordset(cast(:pairs as jsonb)) as x(l uuid, r uuid) on x.l = m.requirement_id and x.r = m.artifact_id""")
				.unwrap(NativeQuery.class)
				.addScalar("requirement_id", StandardBasicTypes.UUID)
				.addScalar("artifact_id", StandardBasicTypes.UUID)
				.addScalar("id", StandardBasicTypes.UUID)
				.addScalar("status", StandardBasicTypes.STRING)
				.setParameter("pairs", pairsJson(pairs))
				.getResultList();
		List<PairMapping> result = new ArrayList<>();
		for (Object row : rows) {
			Object[] r = (Object[]) row;
			result.add(new PairMapping((UUID) r[0], (UUID) r[1], (UUID) r[2], MappingStatus.valueOf((String) r[3])));
		}
		return result;
	}

	// ---------------- writes ----------------

	/**
	 * Inserts the run (counts still unset). With an idempotency key already used by this account, nothing is
	 * inserted (ON CONFLICT on the unique key, so a concurrent retry can't fail) and the result is empty.
	 */
	public Optional<UUID> insertRun(UUID createdBy, String model, String modelVersion, String idempotencyKey,
			boolean synthetic) {
		NativeQuery<?> query = entityManager.createNativeQuery("""
				insert into suggestion_run (created_by, model_name, model_version, idempotency_key, is_synthetic)
				values (:createdBy, :model, :version, :key, :synthetic)
				on conflict on constraint suggestion_run_idempotency do nothing
				returning id""", UUID.class)
				.unwrap(NativeQuery.class);
		query.setParameter("createdBy", createdBy);
		query.setParameter("model", model);
		query.setParameter("version", modelVersion);
		query.setParameter("key", idempotencyKey, StandardBasicTypes.STRING);
		query.setParameter("synthetic", synthetic);
		return query.getResultList().stream().map(UUID.class::cast).findFirst();
	}

	/**
	 * Inserts all suggestions in one statement. ON CONFLICT DO NOTHING on the unique pair: a pair taken by a
	 * concurrent run (between our lookup and this insert) is simply not inserted; the caller reports it.
	 */
	public List<PairMapping> insertSuggestions(UUID runId, UUID createdBy, boolean synthetic, List<NewSuggestion> rows) {
		List<Map<String, Object>> json = new ArrayList<>();
		for (NewSuggestion s : rows) {
			Map<String, Object> row = new LinkedHashMap<>();
			row.put("requirement_id", s.requirementId().toString());
			row.put("artifact_id", s.artifactId().toString());
			row.put("confidence", s.confidence());
			row.put("rationale", s.rationale());
			row.put("flags", s.flags());
			json.add(row);
		}
		List<?> inserted = entityManager.createNativeQuery("""
				insert into mapping (requirement_id, artifact_id, status, origin, confidence, created_by,
				                     suggestion_run_id, rationale, flags, is_synthetic)
				select x.requirement_id, x.artifact_id, 'pending', 'ai_suggested', x.confidence, :createdBy,
				       :runId, x.rationale,
				       case when x.flags is null then null else array(select jsonb_array_elements_text(x.flags)) end,
				       :synthetic
				from jsonb_to_recordset(cast(:rows as jsonb))
				     as x(requirement_id uuid, artifact_id uuid, confidence numeric, rationale text, flags jsonb)
				on conflict (requirement_id, artifact_id) do nothing
				returning requirement_id, artifact_id, id""")
				.unwrap(NativeQuery.class)
				.addScalar("requirement_id", StandardBasicTypes.UUID)
				.addScalar("artifact_id", StandardBasicTypes.UUID)
				.addScalar("id", StandardBasicTypes.UUID)
				.setParameter("createdBy", createdBy)
				.setParameter("runId", runId)
				.setParameter("synthetic", synthetic)
				.setParameter("rows", JSON.writeValueAsString(json))
				.getResultList();
		List<PairMapping> result = new ArrayList<>();
		for (Object row : inserted) {
			Object[] r = (Object[]) row;
			result.add(new PairMapping((UUID) r[0], (UUID) r[1], (UUID) r[2], MappingStatus.pending));
		}
		return result;
	}

	/** The mappings that won a race for pairs this run couldn't insert (one statement, also when empty). */
	public Map<Pair, Existing> winners(Collection<Pair> lostPairs) {
		return existingMappings(lostPairs);
	}

	/** Writes the counts once (V8 trigger: from unset to set). */
	public void recordCounts(UUID runId, int submitted, int created, int skipped, Map<String, Long> skippedByReason) {
		entityManager.createNativeQuery("""
				update suggestion_run set submitted = :submitted, created = :created, skipped = :skipped,
				       skipped_by_reason = cast(:reasons as jsonb)
				where id = :id""")
				.setParameter("submitted", submitted)
				.setParameter("created", created)
				.setParameter("skipped", skipped)
				.setParameter("reasons", JSON.writeValueAsString(skippedByReason))
				.setParameter("id", runId)
				.executeUpdate();
	}

	// ---------------- reads ----------------

	private static final String SUMMARY_SELECT = """
			select s.id, s.model_name, s.model_version, s.idempotency_key, s.created_by, u.display_name,
			       s.created_at, s.submitted, s.created, s.skipped, s.skipped_by_reason::text as reasons,
			       d.pending, d.approved, d.rejected, s.is_synthetic
			from suggestion_run s
			left join app_user u on u.id = s.created_by
			left join lateral (
			    select count(*) filter (where m.status = 'pending') as pending,
			           count(*) filter (where m.status = 'approved') as approved,
			           count(*) filter (where m.status = 'rejected') as rejected
			    from mapping m where m.suggestion_run_id = s.id) d on true
			""";

	public Optional<SuggestionRunSummary> summary(UUID id) {
		return summaries(SUMMARY_SELECT + "where s.id = :id", Map.of("id", id), 0, 1).stream().findFirst();
	}

	public Page<SuggestionRunSummary> list(Filter filter, SortOptions.Resolved sort, Pageable pageable) {
		Map<String, Object> parameters = new HashMap<>();
		StringBuilder where = new StringBuilder("where true\n");
		if (filter.model() != null) {
			where.append("and s.model_name = :model\n");
			parameters.put("model", filter.model());
		}
		if (filter.modelVersion() != null) {
			where.append("and s.model_version = :version\n");
			parameters.put("version", filter.modelVersion());
		}
		List<SuggestionRunSummary> content = summaries(SUMMARY_SELECT + where + sort.orderBy(), parameters,
				(int) pageable.getOffset(), pageable.getPageSize());
		return PagedQueries.page(content, pageable,
				() -> PagedQueries.nativeCount(entityManager, "select count(*) from suggestion_run s\n" + where, parameters));
	}

	private List<SuggestionRunSummary> summaries(String sql, Map<String, Object> parameters, int offset, int limit) {
		NativeQuery<?> query = entityManager.createNativeQuery(sql)
				.unwrap(NativeQuery.class)
				.addScalar("id", StandardBasicTypes.UUID)
				.addScalar("model_name", StandardBasicTypes.STRING)
				.addScalar("model_version", StandardBasicTypes.STRING)
				.addScalar("idempotency_key", StandardBasicTypes.STRING)
				.addScalar("created_by", StandardBasicTypes.UUID)
				.addScalar("display_name", StandardBasicTypes.STRING)
				.addScalar("created_at", StandardBasicTypes.INSTANT)
				.addScalar("submitted", StandardBasicTypes.INTEGER)
				.addScalar("created", StandardBasicTypes.INTEGER)
				.addScalar("skipped", StandardBasicTypes.INTEGER)
				.addScalar("reasons", StandardBasicTypes.STRING)
				.addScalar("pending", StandardBasicTypes.LONG)
				.addScalar("approved", StandardBasicTypes.LONG)
				.addScalar("rejected", StandardBasicTypes.LONG)
				.addScalar("is_synthetic", StandardBasicTypes.BOOLEAN);
		parameters.forEach(query::setParameter);
		List<SuggestionRunSummary> result = new ArrayList<>();
		for (Object row : query.setFirstResult(offset).setMaxResults(limit).getResultList()) {
			Object[] r = (Object[]) row;
			result.add(new SuggestionRunSummary((UUID) r[0], (String) r[1], (String) r[2], (String) r[3],
					new SuggestionRunResult.Person((UUID) r[4], (String) r[5]), (Instant) r[6],
					r[7] == null ? null : new SuggestionRunResult.Counts((Integer) r[7], (Integer) r[8], (Integer) r[9]),
					reasons((String) r[10]), new SuggestionRunResult.Decided((Long) r[11], (Long) r[12], (Long) r[13]),
					(Boolean) r[14]));
		}
		return result;
	}

	/** The run's mappings with their current status, in requirement and artifact order (1 statement). */
	public List<SuggestionRunDetail.RunMapping> mappingsOfRun(UUID runId) {
		List<?> rows = entityManager.createNativeQuery("""
				select m.id, r.section, r.is_current, p.code as product_code, a.artifact_code, a.version,
				       m.confidence, m.status::text as status, m.rationale, m.flags
				from mapping m
				join requirement r on r.id = m.requirement_id
				join artifact a on a.id = m.artifact_id
				join product p on p.id = a.product_id
				where m.suggestion_run_id = :id
				order by r.section, a.artifact_code, a.version, m.id""")
				.unwrap(NativeQuery.class)
				.addScalar("id", StandardBasicTypes.UUID)
				.addScalar("section", StandardBasicTypes.STRING)
				.addScalar("is_current", StandardBasicTypes.BOOLEAN)
				.addScalar("product_code", StandardBasicTypes.STRING)
				.addScalar("artifact_code", StandardBasicTypes.STRING)
				.addScalar("version", StandardBasicTypes.INTEGER)
				.addScalar("confidence", StandardBasicTypes.BIG_DECIMAL)
				.addScalar("status", StandardBasicTypes.STRING)
				.addScalar("rationale", StandardBasicTypes.STRING)
				.addScalar("flags", String[].class)
				.setParameter("id", runId)
				.getResultList();
		List<SuggestionRunDetail.RunMapping> result = new ArrayList<>();
		for (Object row : rows) {
			Object[] r = (Object[]) row;
			result.add(new SuggestionRunDetail.RunMapping((UUID) r[0], (String) r[1], (Boolean) r[2], (String) r[3],
					(String) r[4], (Integer) r[5], (BigDecimal) r[6], MappingStatus.valueOf((String) r[7]), (String) r[8],
					r[9] == null ? List.of() : List.of((String[]) r[9])));
		}
		return result;
	}

	// ---------------- helpers ----------------

	/** A PostgreSQL uuid[] literal; UUIDs need no escaping. */
	static String uuidArray(Collection<UUID> ids) {
		return ids.stream().map(UUID::toString).distinct().collect(Collectors.joining(",", "{", "}"));
	}

	static String pairsJson(Collection<Pair> pairs) {
		List<Map<String, String>> json = new ArrayList<>();
		for (Pair p : pairs) {
			json.add(Map.of("l", p.left().toString(), "r", p.right().toString()));
		}
		return JSON.writeValueAsString(json);
	}

	static Map<String, Long> reasons(String json) {
		Map<String, Long> result = new LinkedHashMap<>();
		if (json != null) {
			for (Map.Entry<String, JsonNode> e : JSON.readTree(json).properties()) {
				result.put(e.getKey(), e.getValue().asLong());
			}
		}
		return result;
	}
}
