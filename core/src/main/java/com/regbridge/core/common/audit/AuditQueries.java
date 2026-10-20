package com.regbridge.core.common.audit;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import jakarta.persistence.EntityManager;
import org.hibernate.query.NativeQuery;
import org.hibernate.type.StandardBasicTypes;
import org.springframework.stereotype.Repository;

/**
 * Reads the history of one row from audit_log (written by the audit triggers), oldest first.
 * Generic over audited tables with a single "id" primary key; mappings, applicability decisions, imports and users
 * (admins only) are exposed.
 */
@Repository
public class AuditQueries {

	/** Tables whose history may be read. A fixed list: the table name is never taken from a client. */
	public enum AuditedTable {
		mapping, requirement, artifact, regulation, product, app_user, applicability_decision, import_batch
	}

	private final EntityManager entityManager;

	public AuditQueries(EntityManager entityManager) {
		this.entityManager = entityManager;
	}

	/**
	 * Every audit event of one row, oldest first, with the changed fields computed in SQL. One statement.
	 * <ul>
	 * <li>Lookup by jsonb EQUALITY on row_pk (row_pk = {"id": "..."}): this uses the V1 index
	 * audit_log_row_idx (table_name, row_pk, changed_at) on both columns. Do NOT write row_pk->>'id' = ...:
	 * that can only use table_name and filters every audit row of the table.</li>
	 * <li>Ordered by audit id, not changed_at: changed_at is the transaction start, so an insert and an
	 * update in one transaction (as in the seed) share the same time.</li>
	 * <li>changes: fields whose value differs; a missing key counts as null (rows audited before V3 have
	 * no "note" key); updated_at is left out (its trigger changes it every time), and so are id and
	 * created_at on INSERT/DELETE. Values are raw jsonb text, exactly as stored. Built with json (not
	 * jsonb) so each change keeps the key order field, old, new (jsonb re-sorts keys).</li>
	 * </ul>
	 */
	public List<AuditEvent> historyById(AuditedTable table, UUID id) {
		NativeQuery<?> query = entityManager.createNativeQuery("""
				select a.id as audit_id, a.action::text as action, a.changed_at as changed_at, a.actor_id as actor_id,
				       u.display_name as actor_name, a.old_data::text as old_data, a.new_data::text as new_data,
				       (select coalesce(json_agg(json_build_object(
				                    'field', k,
				                    'old', coalesce(a.old_data -> k, 'null'::jsonb),
				                    'new', coalesce(a.new_data -> k, 'null'::jsonb)) order by k), '[]'::json)
				        from jsonb_object_keys(coalesce(a.old_data, '{}'::jsonb) || coalesce(a.new_data, '{}'::jsonb)) as k
				        where coalesce(a.old_data -> k, 'null'::jsonb) is distinct from coalesce(a.new_data -> k, 'null'::jsonb)
				          and k <> 'updated_at'
				          and not (a.action in ('INSERT', 'DELETE') and k in ('id', 'created_at'))
				       )::text as changes
				from audit_log a
				left join app_user u on u.id = a.actor_id
				where a.table_name = :table
				  and a.row_pk = jsonb_build_object('id', cast(:id as text))
				order by a.id
				""")
				.unwrap(NativeQuery.class)
				.addScalar("audit_id", StandardBasicTypes.LONG)
				.addScalar("action", StandardBasicTypes.STRING)
				.addScalar("changed_at", StandardBasicTypes.INSTANT)
				.addScalar("actor_id", StandardBasicTypes.UUID)
				.addScalar("actor_name", StandardBasicTypes.STRING)
				.addScalar("old_data", StandardBasicTypes.STRING)
				.addScalar("new_data", StandardBasicTypes.STRING)
				.addScalar("changes", StandardBasicTypes.STRING);
		query.setParameter("table", table.name());
		query.setParameter("id", id.toString());
		return query.getResultList().stream()
				.map(row -> (Object[]) row)
				.map(row -> new AuditEvent((Long) row[0], (String) row[1], (Instant) row[2], (UUID) row[3],
						(String) row[4], (String) row[5], (String) row[6], (String) row[7]))
				.toList();
	}
}
