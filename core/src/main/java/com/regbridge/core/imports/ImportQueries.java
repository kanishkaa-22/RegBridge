package com.regbridge.core.imports;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import com.regbridge.core.common.db.PagedQueries;
import com.regbridge.core.common.web.SortOptions;
import com.regbridge.core.requirement.ContextPiece;
import com.regbridge.core.requirement.Regulation;
import com.regbridge.core.requirement.Regulator;
import jakarta.persistence.EntityManager;
import org.hibernate.query.NativeQuery;
import org.hibernate.type.StandardBasicTypes;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Repository;

/** Lookups, inserts and reads for imports (native SQL: the V7 tables, enums and generated columns). */
@Repository
public class ImportQueries {

	/** The document facts an import needs (never the bytes). */
	public record DocumentHead(UUID id, String sha256, String contentType, String sourceUrl, Instant retrievedAt,
			boolean synthetic) {
	}

	/** One item as stored, for confirmation; verbatimStatus null for retire items and items older than V12. */
	public record StoredItem(UUID id, int position, String section, String verbatimText, Integer page,
			ImportItemAction action, UUID matchedRequirementId, VerbatimCheck.Status verbatimStatus,
			List<ContextPiece> context) {

		/** The verbatim check could not confirm it: the confirming reviewer must sign it off. */
		boolean needsSignOff() {
			return verbatimStatus == VerbatimCheck.Status.not_found || verbatimStatus == VerbatimCheck.Status.not_checked;
		}
	}

	public record Filter(ImportStatus status, UUID regulationId, UUID documentId) {
	}

	private final EntityManager entityManager;

	public ImportQueries(EntityManager entityManager) {
		this.entityManager = entityManager;
	}

	// ---------------- lookups ----------------

	/** The document's extracted pages (V11), in page order; empty if its text was never extracted. 1 statement. */
	public List<DocumentText.Page> documentPages(UUID documentId) {
		List<?> rows = entityManager.createNativeQuery("""
				select page_number, text_source, content from document_page where document_id = :id order by page_number""")
				.unwrap(NativeQuery.class)
				.addScalar("page_number", StandardBasicTypes.INTEGER)
				.addScalar("text_source", StandardBasicTypes.STRING)
				.addScalar("content", StandardBasicTypes.STRING)
				.setParameter("id", documentId)
				.getResultList();
		return rows.stream().map(row -> (Object[]) row).map(r -> new DocumentText.Page((Integer) r[0],
				DocumentText.Source.valueOf((String) r[1]), (String) r[2])).toList();
	}

	public Optional<DocumentHead> document(UUID id) {
		List<?> rows = entityManager.createNativeQuery("""
				select id, sha256, content_type, source_url, retrieved_at, is_synthetic from source_document where id = :id""")
				.unwrap(NativeQuery.class)
				.addScalar("id", StandardBasicTypes.UUID)
				.addScalar("sha256", StandardBasicTypes.STRING)
				.addScalar("content_type", StandardBasicTypes.STRING)
				.addScalar("source_url", StandardBasicTypes.STRING)
				.addScalar("retrieved_at", StandardBasicTypes.INSTANT)
				.addScalar("is_synthetic", StandardBasicTypes.BOOLEAN)
				.setParameter("id", id)
				.getResultList();
		return rows.stream().map(row -> (Object[]) row).findFirst().map(r -> new DocumentHead((UUID) r[0], (String) r[1],
				(String) r[2], (String) r[3], (Instant) r[4], (Boolean) r[5]));
	}

	public Optional<Regulation> regulation(UUID id) {
		return Optional.ofNullable(entityManager.find(Regulation.class, id));
	}

	public Optional<Regulator> regulatorByCode(String code) {
		return entityManager.createQuery("select r from Regulator r where lower(r.code) = lower(:code)", Regulator.class)
				.setParameter("code", code.strip())
				.getResultStream().findFirst();
	}

	/** The regulation with this citation for the regulator (trimmed, case ignored), if any. */
	public Optional<UUID> regulationByCitation(UUID regulatorId, String citation) {
		return entityManager.createNativeQuery("""
				select id from regulation where regulator_id = :regulatorId and lower(btrim(citation)) = lower(btrim(:citation))""",
				UUID.class)
				.setParameter("regulatorId", regulatorId)
				.setParameter("citation", citation)
				.getResultList().stream().map(UUID.class::cast).findFirst();
	}

	public List<ImportClassifier.Current> currentRequirements(UUID regulationId) {
		List<?> rows = entityManager.createNativeQuery("""
				select id, section, verbatim_text from requirement
				where regulation_id = :regulationId and is_current order by section, id""")
				.unwrap(NativeQuery.class)
				.addScalar("id", StandardBasicTypes.UUID)
				.addScalar("section", StandardBasicTypes.STRING)
				.addScalar("verbatim_text", StandardBasicTypes.STRING)
				.setParameter("regulationId", regulationId)
				.getResultList();
		return rows.stream().map(row -> (Object[]) row)
				.map(r -> new ImportClassifier.Current((UUID) r[0], (String) r[1], (String) r[2])).toList();
	}

	/**
	 * Serializes imports into the same regulation (or the same new citation) until commit or rollback, so
	 * "is there a pending batch?" and "is this still fresh?" can't race. Bounded by the lock timeout.
	 */
	public void lock(String key) {
		entityManager.createNativeQuery(
				"select 1 from (select pg_advisory_xact_lock(hashtextextended(cast(:key as text), 0))) locked")
				.setParameter("key", "import/" + key)
				.getSingleResult();
	}

	public Optional<UUID> pendingBatchForRegulation(UUID regulationId) {
		return firstId("""
				select id from import_batch where regulation_id = :a and status = 'pending' and not is_new_regulation""",
				regulationId, null);
	}

	public Optional<UUID> pendingBatchForNewCitation(UUID regulatorId, String citation) {
		return firstId("""
				select id from import_batch where new_regulator_id = :a and lower(btrim(new_citation)) = lower(btrim(:b))
				  and status = 'pending' and is_new_regulation""", regulatorId, citation);
	}

	public Optional<UUID> confirmedBatchForDocument(UUID documentId) {
		return firstId("select id from import_batch where document_id = :a and status = 'confirmed'", documentId, null);
	}

	private Optional<UUID> firstId(String sql, Object a, Object b) {
		var query = entityManager.createNativeQuery(sql, UUID.class).setParameter("a", a);
		if (b != null) {
			query.setParameter("b", b);
		}
		return query.getResultList().stream().map(UUID.class::cast).findFirst();
	}

	// ---------------- writes: create ----------------

	public UUID insertBatch(UUID documentId, UUID regulationId, CreateImportRequest.NewRegulation newRegulation,
			UUID newRegulatorId, UUID createdBy, boolean aiSuggested, boolean synthetic) {
		boolean isNew = newRegulation != null;
		NativeQuery<?> query = entityManager.createNativeQuery("""
				insert into import_batch (document_id, is_new_regulation, regulation_id, new_regulator_id, new_citation,
				                          new_title, new_doc_type, new_published_date, new_effective_date, new_url,
				                          created_by, origin, is_synthetic)
				values (:documentId, :isNew, :regulationId, :regulatorId, :citation, :title, :docType, :published,
				        :effective, :url, :createdBy, :origin, :synthetic)
				returning id
				""", UUID.class)
				.unwrap(NativeQuery.class);
		query.setParameter("documentId", documentId);
		query.setParameter("isNew", isNew);
		query.setParameter("regulationId", regulationId, StandardBasicTypes.UUID);
		query.setParameter("regulatorId", newRegulatorId, StandardBasicTypes.UUID);
		query.setParameter("citation", isNew ? newRegulation.citation().strip() : null, StandardBasicTypes.STRING);
		query.setParameter("title", isNew ? newRegulation.title().strip() : null, StandardBasicTypes.STRING);
		query.setParameter("docType", isNew ? blankToNull(newRegulation.docType()) : null, StandardBasicTypes.STRING);
		query.setParameter("published", isNew ? newRegulation.publishedDate() : null, StandardBasicTypes.LOCAL_DATE);
		query.setParameter("effective", isNew ? newRegulation.effectiveDate() : null, StandardBasicTypes.LOCAL_DATE);
		query.setParameter("url", isNew ? newRegulation.url().strip() : null, StandardBasicTypes.STRING);
		query.setParameter("createdBy", createdBy);
		query.setParameter("origin", origin(aiSuggested));
		query.setParameter("synthetic", synthetic);
		return (UUID) query.getSingleResult();
	}

	/**
	 * One item with its verbatim check (null for retire items). In a PDF, its page is where the check found the text;
	 * otherwise the maker's page (never a guess: for text not found, the closest passage's page is only in the note).
	 */
	public void insertItem(UUID batchId, ImportClassifier.Classified item, VerbatimCheck.Result verbatim, boolean pdf,
			UUID correctedFromOcrBy, String makerNote, List<ContextPiece> context, boolean aiSuggested, boolean synthetic) {
		NativeQuery<?> query = entityManager.createNativeQuery("""
				insert into import_item (batch_id, position, section, verbatim_text, page, action, matched_requirement_id,
				                         origin, is_synthetic, verbatim_status, verbatim_page_to, verbatim_ocr, verbatim_note,
				                         corrected_from_ocr, corrected_by, maker_note, context)
				values (:batchId, :position, :section, :text, :page, cast(:action as import_item_action), :matched,
				        :origin, :synthetic, :verbatimStatus, :verbatimPageTo, :verbatimOcr, :verbatimNote,
				        :correctedFromOcr, :correctedBy, :makerNote, cast(:context as jsonb))
				""")
				.unwrap(NativeQuery.class);
		boolean found = pdf && verbatim != null && verbatim.status() == VerbatimCheck.Status.found;
		Integer page = found ? verbatim.pageFrom() : item.page();
		query.setParameter("batchId", batchId);
		query.setParameter("position", item.position());
		query.setParameter("section", item.section());
		query.setParameter("text", item.verbatimText(), StandardBasicTypes.STRING);
		query.setParameter("page", page, StandardBasicTypes.INTEGER);
		query.setParameter("verbatimStatus", verbatim == null ? null : verbatim.status().name(), StandardBasicTypes.STRING);
		query.setParameter("verbatimPageTo", found ? verbatim.pageTo() : null, StandardBasicTypes.INTEGER);
		query.setParameter("verbatimOcr", verbatim == null ? null : verbatim.ocr(), StandardBasicTypes.BOOLEAN);
		query.setParameter("verbatimNote", verbatim == null ? null : note(item.page(), page, verbatim),
				StandardBasicTypes.STRING);
		query.setParameter("correctedFromOcr", correctedFromOcrBy != null);
		query.setParameter("correctedBy", correctedFromOcrBy, StandardBasicTypes.UUID);
		query.setParameter("makerNote", makerNote, StandardBasicTypes.STRING);
		query.setParameter("context", ContextPiece.toJson(context), StandardBasicTypes.STRING);
		query.setParameter("origin", origin(aiSuggested));
		query.setParameter("action", item.action().label());
		query.setParameter("matched", item.matchedRequirementId(), StandardBasicTypes.UUID);
		query.setParameter("synthetic", synthetic);
		query.executeUpdate();
	}

	/** The check's note, plus a word when the maker named another page than the one the text is on. */
	static String note(Integer makersPage, Integer storedPage, VerbatimCheck.Result verbatim) {
		String moved = makersPage != null && verbatim.status() == VerbatimCheck.Status.found
				&& !makersPage.equals(storedPage) ? "Found on page " + storedPage + ", not page " + makersPage + " as given."
						: null;
		String note = verbatim.note() == null ? moved : moved == null ? verbatim.note() : moved + " " + verbatim.note();
		return note == null || note.length() <= 1000 ? note : note.substring(0, 997) + "...";
	}

	// ---------------- writes: confirm ----------------

	/** The checking reviewer's sign-off for an item the verbatim check could not confirm (V12). */
	public void insertItemCheck(UUID itemId, String reason, UUID checkedBy, boolean synthetic) {
		entityManager.createNativeQuery("""
				insert into import_item_check (item_id, reason, checked_by, is_synthetic)
				values (:itemId, :reason, :checkedBy, :synthetic)""")
				.setParameter("itemId", itemId)
				.setParameter("reason", reason)
				.setParameter("checkedBy", checkedBy)
				.setParameter("synthetic", synthetic)
				.executeUpdate();
	}

	public List<StoredItem> items(UUID batchId) {
		List<?> rows = entityManager.createNativeQuery("""
				select id, position, section, verbatim_text, page, action::text as action, matched_requirement_id,
				       verbatim_status, context::text as context
				from import_item where batch_id = :batchId order by position""")
				.unwrap(NativeQuery.class)
				.addScalar("id", StandardBasicTypes.UUID)
				.addScalar("position", StandardBasicTypes.INTEGER)
				.addScalar("section", StandardBasicTypes.STRING)
				.addScalar("verbatim_text", StandardBasicTypes.STRING)
				.addScalar("page", StandardBasicTypes.INTEGER)
				.addScalar("action", StandardBasicTypes.STRING)
				.addScalar("matched_requirement_id", StandardBasicTypes.UUID)
				.addScalar("verbatim_status", StandardBasicTypes.STRING)
				.addScalar("context", StandardBasicTypes.STRING)
				.setParameter("batchId", batchId)
				.getResultList();
		return rows.stream().map(row -> (Object[]) row).map(r -> new StoredItem((UUID) r[0], (Integer) r[1],
				(String) r[2], (String) r[3], (Integer) r[4], ImportItemAction.ofLabel((String) r[5]), (UUID) r[6],
				r[7] == null ? null : VerbatimCheck.Status.valueOf((String) r[7]), ContextPiece.parse((String) r[8])))
				.toList();
	}

	/** The new regulation of a batch, from its own columns (applied at confirmation). */
	public UUID insertRegulationFromBatch(UUID batchId) {
		return (UUID) entityManager.createNativeQuery("""
				insert into regulation (regulator_id, citation, title, doc_type, published_date, effective_date, url, is_synthetic)
				select new_regulator_id, new_citation, new_title, new_doc_type, new_published_date, new_effective_date,
				       new_url, is_synthetic
				from import_batch where id = :batchId
				returning id""", UUID.class)
				.setParameter("batchId", batchId)
				.getSingleResult();
	}

	public UUID insertSnapshot(UUID regulationId, DocumentHead document) {
		NativeQuery<?> query = entityManager.createNativeQuery("""
				insert into source_snapshot (regulation_id, url, retrieved_at, content_type, content_sha256, document_id,
				                             is_synthetic)
				values (:regulationId, :url, :retrievedAt, :contentType, :sha256, :documentId, :synthetic)
				returning id""", UUID.class)
				.unwrap(NativeQuery.class);
		query.setParameter("regulationId", regulationId);
		query.setParameter("url", document.sourceUrl());
		query.setParameter("retrievedAt", document.retrievedAt(), StandardBasicTypes.INSTANT);
		query.setParameter("contentType", document.contentType());
		query.setParameter("sha256", document.sha256());
		query.setParameter("documentId", document.id());
		query.setParameter("synthetic", document.synthetic());
		return (UUID) query.getSingleResult();
	}

	/** Ends requirements (changed or retired); runs before the new rows, so the current-section index allows them. */
	public void endRequirements(List<UUID> ids) {
		if (!ids.isEmpty()) {
			entityManager.createNativeQuery("update requirement set is_current = false where id in (:ids) and is_current")
					.setParameter("ids", ids)
					.executeUpdate();
		}
	}

	public UUID insertRequirement(UUID regulationId, UUID snapshotId, String section, String verbatimText,
			String source, String url, Instant retrievalDate, UUID supersedesId, UUID batchId, List<ContextPiece> context,
			boolean synthetic) {
		NativeQuery<?> query = entityManager.createNativeQuery("""
				insert into requirement (regulation_id, snapshot_id, section, verbatim_text, source, url, retrieval_date,
				                         supersedes_id, is_current, import_batch_id, context, is_synthetic)
				values (:regulationId, :snapshotId, :section, :text, :source, :url, :retrievalDate, :supersedesId, true,
				        :batchId, cast(:context as jsonb), :synthetic)
				returning id""", UUID.class)
				.unwrap(NativeQuery.class);
		query.setParameter("regulationId", regulationId);
		query.setParameter("snapshotId", snapshotId);
		query.setParameter("section", section);
		query.setParameter("text", verbatimText);
		query.setParameter("source", source);
		query.setParameter("url", url);
		query.setParameter("retrievalDate", retrievalDate, StandardBasicTypes.INSTANT);
		query.setParameter("context", ContextPiece.toJson(context), StandardBasicTypes.STRING);
		query.setParameter("supersedesId", supersedesId, StandardBasicTypes.UUID);
		query.setParameter("batchId", batchId);
		query.setParameter("synthetic", synthetic);
		return (UUID) query.getSingleResult();
	}

	public void recordCreatedRequirement(UUID itemId, UUID requirementId) {
		entityManager.createNativeQuery("update import_item set created_requirement_id = :requirementId where id = :itemId")
				.setParameter("requirementId", requirementId)
				.setParameter("itemId", itemId)
				.executeUpdate();
	}

	// ---------------- reads: detail (3 statements), list (1 + count) ----------------

	/** Header of the detail: batch, document, regulation (existing or created), regulator, users, product count. */
	public Optional<Object[]> header(UUID batchId) {
		List<?> rows = entityManager.createNativeQuery("""
				select b.id, b.status::text as status, b.is_new_regulation, g.id as regulation_id, g.citation, g.title,
				       r.code as regulator_code, b.new_citation, b.new_title, b.new_doc_type, b.new_published_date,
				       b.new_effective_date, b.new_url,
				       d.id as document_id, d.sha256, d.file_name, d.content_type, d.size_bytes, d.source_url,
				       b.created_by, cu.display_name as created_by_name, b.created_at, b.reviewer_id,
				       ru.display_name as reviewer_name, b.reviewed_at, b.review_comment, b.snapshot_id, b.is_synthetic,
				       (select count(*) from product p where p.is_synthetic = b.is_synthetic) as products,
				       d.text_extraction, d.page_count, b.origin
				from import_batch b
				join source_document d on d.id = b.document_id
				left join regulation g on g.id = b.regulation_id
				left join regulator r on r.id = b.new_regulator_id
				left join app_user cu on cu.id = b.created_by
				left join app_user ru on ru.id = b.reviewer_id
				where b.id = :id""")
				.unwrap(NativeQuery.class)
				.addScalar("id", StandardBasicTypes.UUID)
				.addScalar("status", StandardBasicTypes.STRING)
				.addScalar("is_new_regulation", StandardBasicTypes.BOOLEAN)
				.addScalar("regulation_id", StandardBasicTypes.UUID)
				.addScalar("citation", StandardBasicTypes.STRING)
				.addScalar("title", StandardBasicTypes.STRING)
				.addScalar("regulator_code", StandardBasicTypes.STRING)
				.addScalar("new_citation", StandardBasicTypes.STRING)
				.addScalar("new_title", StandardBasicTypes.STRING)
				.addScalar("new_doc_type", StandardBasicTypes.STRING)
				.addScalar("new_published_date", StandardBasicTypes.LOCAL_DATE)
				.addScalar("new_effective_date", StandardBasicTypes.LOCAL_DATE)
				.addScalar("new_url", StandardBasicTypes.STRING)
				.addScalar("document_id", StandardBasicTypes.UUID)
				.addScalar("sha256", StandardBasicTypes.STRING)
				.addScalar("file_name", StandardBasicTypes.STRING)
				.addScalar("content_type", StandardBasicTypes.STRING)
				.addScalar("size_bytes", StandardBasicTypes.LONG)
				.addScalar("source_url", StandardBasicTypes.STRING)
				.addScalar("created_by", StandardBasicTypes.UUID)
				.addScalar("created_by_name", StandardBasicTypes.STRING)
				.addScalar("created_at", StandardBasicTypes.INSTANT)
				.addScalar("reviewer_id", StandardBasicTypes.UUID)
				.addScalar("reviewer_name", StandardBasicTypes.STRING)
				.addScalar("reviewed_at", StandardBasicTypes.INSTANT)
				.addScalar("review_comment", StandardBasicTypes.STRING)
				.addScalar("snapshot_id", StandardBasicTypes.UUID)
				.addScalar("is_synthetic", StandardBasicTypes.BOOLEAN)
				.addScalar("products", StandardBasicTypes.LONG)
				.addScalar("text_extraction", StandardBasicTypes.STRING)
				.addScalar("page_count", StandardBasicTypes.INTEGER)
				.addScalar("origin", StandardBasicTypes.STRING)
				.setParameter("id", batchId)
				.getResultList();
		return rows.stream().map(row -> (Object[]) row).findFirst();
	}

	/** Items with their matched requirement and the impact preview counts, in position order. */
	public List<Object[]> itemDetails(UUID batchId) {
		List<?> rows = entityManager.createNativeQuery("""
				select i.position, i.section, i.action::text as action, i.page, i.origin, i.confidence, i.verbatim_text,
				       i.matched_requirement_id, m.section as matched_section, m.verbatim_text as matched_text,
				       m.is_current as matched_current, i.created_requirement_id,
				       (select count(*) from mapping x where x.requirement_id = i.matched_requirement_id
				          and x.status = 'approved') as approved,
				       (select count(*) from applicability_decision a where a.requirement_id = i.matched_requirement_id
				          and a.kind = 'not_applicable' and a.status = 'confirmed'
				          and not exists (select 1 from applicability_decision w where w.supersedes_id = a.id
				                          and w.status = 'confirmed')) as not_applicable,
				       (select count(*) from mapping x where x.requirement_id = i.matched_requirement_id
				          and x.status = 'pending') as pending,
				       i.id, i.verbatim_status, i.verbatim_page_to, i.verbatim_ocr, i.verbatim_note,
				       c.reason as check_reason, c.checked_by, cu.display_name as checked_by_name, c.checked_at,
				       i.corrected_by, ou.display_name as corrected_by_name, i.maker_note, i.context::text as context
				from import_item i
				left join requirement m on m.id = i.matched_requirement_id
				left join import_item_check c on c.item_id = i.id
				left join app_user cu on cu.id = c.checked_by
				left join app_user ou on ou.id = i.corrected_by
				where i.batch_id = :id
				order by i.position""")
				.unwrap(NativeQuery.class)
				.addScalar("position", StandardBasicTypes.INTEGER)
				.addScalar("section", StandardBasicTypes.STRING)
				.addScalar("action", StandardBasicTypes.STRING)
				.addScalar("page", StandardBasicTypes.INTEGER)
				.addScalar("origin", StandardBasicTypes.STRING)
				.addScalar("confidence", StandardBasicTypes.BIG_DECIMAL)
				.addScalar("verbatim_text", StandardBasicTypes.STRING)
				.addScalar("matched_requirement_id", StandardBasicTypes.UUID)
				.addScalar("matched_section", StandardBasicTypes.STRING)
				.addScalar("matched_text", StandardBasicTypes.STRING)
				.addScalar("matched_current", StandardBasicTypes.BOOLEAN)
				.addScalar("created_requirement_id", StandardBasicTypes.UUID)
				.addScalar("approved", StandardBasicTypes.LONG)
				.addScalar("not_applicable", StandardBasicTypes.LONG)
				.addScalar("pending", StandardBasicTypes.LONG)
				.addScalar("id", StandardBasicTypes.UUID)
				.addScalar("verbatim_status", StandardBasicTypes.STRING)
				.addScalar("verbatim_page_to", StandardBasicTypes.INTEGER)
				.addScalar("verbatim_ocr", StandardBasicTypes.BOOLEAN)
				.addScalar("verbatim_note", StandardBasicTypes.STRING)
				.addScalar("check_reason", StandardBasicTypes.STRING)
				.addScalar("checked_by", StandardBasicTypes.UUID)
				.addScalar("checked_by_name", StandardBasicTypes.STRING)
				.addScalar("checked_at", StandardBasicTypes.INSTANT)
				.addScalar("corrected_by", StandardBasicTypes.UUID)
				.addScalar("corrected_by_name", StandardBasicTypes.STRING)
				.addScalar("maker_note", StandardBasicTypes.STRING)
				.addScalar("context", StandardBasicTypes.STRING)
				.setParameter("id", batchId)
				.getResultList();
		return rows.stream().map(row -> (Object[]) row).toList();
	}

	/** While pending: current sections of the batch's existing regulation that the batch leaves as they are. */
	public List<ImportBatchDetail.SectionRef> notInBatch(UUID batchId) {
		List<?> rows = entityManager.createNativeQuery("""
				select r.id, r.section from requirement r
				join import_batch b on b.regulation_id = r.regulation_id
				where b.id = :id and b.status = 'pending' and not b.is_new_regulation and r.is_current
				  and not exists (select 1 from import_item i where i.batch_id = b.id and i.matched_requirement_id = r.id)
				order by r.section, r.id""")
				.unwrap(NativeQuery.class)
				.addScalar("id", StandardBasicTypes.UUID)
				.addScalar("section", StandardBasicTypes.STRING)
				.setParameter("id", batchId)
				.getResultList();
		return rows.stream().map(row -> (Object[]) row)
				.map(r -> new ImportBatchDetail.SectionRef((UUID) r[0], (String) r[1], true)).toList();
	}

	private static final String LIST_FROM = """
			from import_batch b
			join source_document d on d.id = b.document_id
			left join regulation g on g.id = b.regulation_id
			left join app_user cu on cu.id = b.created_by
			left join app_user ru on ru.id = b.reviewer_id
			""";

	public Page<ImportBatchListItem> list(Filter filter, SortOptions.Resolved sort, Pageable pageable) {
		Map<String, Object> parameters = new HashMap<>();
		StringBuilder where = new StringBuilder("where true\n");
		if (filter.status() != null) {
			where.append("and b.status = cast(:status as import_status)\n");
			parameters.put("status", filter.status().name());
		}
		if (filter.regulationId() != null) {
			where.append("and b.regulation_id = :regulationId\n");
			parameters.put("regulationId", filter.regulationId());
		}
		if (filter.documentId() != null) {
			where.append("and b.document_id = :documentId\n");
			parameters.put("documentId", filter.documentId());
		}
		NativeQuery<?> query = entityManager.createNativeQuery("""
				select b.id, b.status::text as status, b.is_new_regulation, b.regulation_id,
				       coalesce(g.citation, b.new_citation) as citation, d.id as document_id, d.sha256,
				       cu.display_name as created_by_name, b.created_at, ru.display_name as reviewer_name, b.reviewed_at,
				       c.n_new, c.n_changed, c.n_unchanged, c.n_retire, b.is_synthetic, b.origin
				""" + LIST_FROM + """
				left join lateral (
				    select count(*) filter (where i.action = 'new') as n_new,
				           count(*) filter (where i.action = 'changed') as n_changed,
				           count(*) filter (where i.action = 'unchanged') as n_unchanged,
				           count(*) filter (where i.action = 'retire') as n_retire
				    from import_item i where i.batch_id = b.id) c on true
				""" + where + sort.orderBy())
				.unwrap(NativeQuery.class)
				.addScalar("id", StandardBasicTypes.UUID)
				.addScalar("status", StandardBasicTypes.STRING)
				.addScalar("is_new_regulation", StandardBasicTypes.BOOLEAN)
				.addScalar("regulation_id", StandardBasicTypes.UUID)
				.addScalar("citation", StandardBasicTypes.STRING)
				.addScalar("document_id", StandardBasicTypes.UUID)
				.addScalar("sha256", StandardBasicTypes.STRING)
				.addScalar("created_by_name", StandardBasicTypes.STRING)
				.addScalar("created_at", StandardBasicTypes.INSTANT)
				.addScalar("reviewer_name", StandardBasicTypes.STRING)
				.addScalar("reviewed_at", StandardBasicTypes.INSTANT)
				.addScalar("n_new", StandardBasicTypes.LONG)
				.addScalar("n_changed", StandardBasicTypes.LONG)
				.addScalar("n_unchanged", StandardBasicTypes.LONG)
				.addScalar("n_retire", StandardBasicTypes.LONG)
				.addScalar("is_synthetic", StandardBasicTypes.BOOLEAN)
				.addScalar("origin", StandardBasicTypes.STRING);
		parameters.forEach(query::setParameter);
		List<ImportBatchListItem> content = query
				.setFirstResult((int) pageable.getOffset())
				.setMaxResults(pageable.getPageSize())
				.getResultList().stream()
				.map(row -> (Object[]) row)
				.map(r -> new ImportBatchListItem((UUID) r[0], ImportStatus.valueOf((String) r[1]),
						(Boolean) r[2] ? "new_regulation" : "new_version", (String) r[16], (UUID) r[3], (String) r[4],
						(UUID) r[5],
						(String) r[6], (String) r[7], (Instant) r[8], (String) r[9], (Instant) r[10],
						new ImportBatchDetail.Counts((Long) r[11], (Long) r[12], (Long) r[13], (Long) r[14]), (Boolean) r[15]))
				.toList();
		return PagedQueries.page(content, pageable,
				() -> PagedQueries.nativeCount(entityManager, "select count(*) " + LIST_FROM + where, parameters));
	}

	/** A batch and its items: entered by a reviewer, or proposed by the AI service (V14). */
	static String origin(boolean aiSuggested) {
		return aiSuggested ? "ai_suggested" : "manual";
	}

	static String blankToNull(String value) {
		return value == null || value.isBlank() ? null : value.strip();
	}
}
