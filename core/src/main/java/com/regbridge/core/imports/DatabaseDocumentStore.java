package com.regbridge.core.imports;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import com.regbridge.core.common.db.PagedQueries;
import com.regbridge.core.common.web.SortOptions;
import jakarta.persistence.EntityManager;
import org.hibernate.query.NativeQuery;
import org.hibernate.type.StandardBasicTypes;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Documents in the database (source_document, V7): bytea, hash verified by a CHECK, immutable, the content
 * left out of audit rows. Writes use native SQL so the bytes are never loaded by list or detail queries.
 */
@Repository
public class DatabaseDocumentStore implements DocumentStore {

	private static final JsonMapper JSON = JsonMapper.builder().build();

	private final EntityManager entityManager;
	private final JdbcTemplate jdbc;

	public DatabaseDocumentStore(EntityManager entityManager, JdbcTemplate jdbc) {
		this.entityManager = entityManager;
		this.jdbc = jdbc;
	}

	/** ON CONFLICT DO NOTHING: the database decides "same hash" atomically and the transaction stays usable. */
	@Override
	public Optional<UUID> store(NewDocument d) {
		NativeQuery<?> query = entityManager.createNativeQuery("""
				insert into source_document (sha256, content, size_bytes, content_type, file_name, source_url,
				                             retrieved_at, uploaded_by, is_synthetic, text_extraction, page_count)
				values (:sha256, :content, :size, :contentType, :fileName, :sourceUrl, :retrievedAt, :uploadedBy, :synthetic,
				        :textExtraction, :pageCount)
				on conflict (sha256) do nothing
				returning id
				""", UUID.class)
				.unwrap(NativeQuery.class);
		query.setParameter("sha256", d.sha256());
		query.setParameter("content", d.content(), StandardBasicTypes.BINARY);
		query.setParameter("size", d.content().length);
		query.setParameter("contentType", d.contentType());
		query.setParameter("fileName", d.fileName(), StandardBasicTypes.STRING);
		query.setParameter("sourceUrl", d.sourceUrl());
		query.setParameter("retrievedAt", d.retrievedAt(), StandardBasicTypes.INSTANT);
		query.setParameter("uploadedBy", d.uploadedBy());
		query.setParameter("synthetic", d.synthetic());
		query.setParameter("textExtraction", d.textExtraction().name());
		query.setParameter("pageCount", d.pageCount(), StandardBasicTypes.INTEGER);
		return query.getResultList().stream().map(UUID.class::cast).findFirst();
	}

	@Override
	public void storePages(UUID documentId, List<DocumentText.Page> pages) {
		jdbc.batchUpdate("insert into document_page (document_id, page_number, text_source, content) values (?, ?, ?, ?)",
				pages, 100, (statement, page) -> {
					statement.setObject(1, documentId);
					statement.setInt(2, page.number());
					statement.setString(3, page.source().name());
					statement.setString(4, page.text());
				});
	}

	@Override
	public boolean exists(UUID id) {
		return !entityManager.createNativeQuery("select 1 from source_document where id = :id")
				.setParameter("id", id).getResultList().isEmpty();
	}

	@Override
	public Page<DocumentPageItem> pages(UUID id, Integer from, Integer to, SortOptions.Resolved sort,
			Pageable pageable) {
		Map<String, Object> parameters = new HashMap<>();
		parameters.put("id", id);
		StringBuilder where = new StringBuilder("where p.document_id = :id\n");
		if (from != null) {
			where.append("and p.page_number >= :from\n");
			parameters.put("from", from);
		}
		if (to != null) {
			where.append("and p.page_number <= :to\n");
			parameters.put("to", to);
		}
		NativeQuery<?> query = entityManager.createNativeQuery(
				"select p.page_number, p.text_source, p.content, d.is_synthetic from document_page p\n"
						+ "join source_document d on d.id = p.document_id\n" + where + sort.orderBy())
				.unwrap(NativeQuery.class)
				.addScalar("page_number", StandardBasicTypes.INTEGER)
				.addScalar("text_source", StandardBasicTypes.STRING)
				.addScalar("content", StandardBasicTypes.STRING)
				.addScalar("is_synthetic", StandardBasicTypes.BOOLEAN);
		parameters.forEach(query::setParameter);
		List<DocumentPageItem> content = query.setFirstResult((int) pageable.getOffset())
				.setMaxResults(pageable.getPageSize())
				.getResultList().stream().map(row -> (Object[]) row)
				.map(r -> new DocumentPageItem((Integer) r[0], DocumentText.Source.valueOf((String) r[1]), (String) r[2],
						(Boolean) r[3]))
				.toList();
		return PagedQueries.page(content, pageable,
				() -> PagedQueries.nativeCount(entityManager, "select count(*) from document_page p " + where, parameters));
	}

	@Override
	public Optional<UUID> findIdBySha256(String sha256) {
		return entityManager.createNativeQuery("select id from source_document where sha256 = :sha256", UUID.class)
				.setParameter("sha256", sha256)
				.getResultList().stream().map(UUID.class::cast).findFirst();
	}

	@Override
	public Optional<DocumentItem> find(UUID id) {
		List<?> rows = entityManager.createNativeQuery("""
				select d.id, d.sha256, d.size_bytes, d.content_type, d.file_name, d.source_url, d.retrieved_at,
				       d.uploaded_by, u.display_name, d.created_at, d.is_synthetic, d.text_extraction, d.page_count,
				       (select count(*) from document_page p where p.document_id = d.id and p.text_source = 'text_layer')
				         as text_layer_pages,
				       (select count(*) from document_page p where p.document_id = d.id and p.text_source = 'ocr_layer')
				         as ocr_pages,
				       (select coalesce(json_agg(json_build_object('id', b.id, 'status', b.status) order by b.created_at, b.id),
				                        '[]'::json)
				        from import_batch b where b.document_id = d.id)::text as batches
				from source_document d
				left join app_user u on u.id = d.uploaded_by
				where d.id = :id
				""")
				.unwrap(NativeQuery.class)
				.addScalar("id", StandardBasicTypes.UUID)
				.addScalar("sha256", StandardBasicTypes.STRING)
				.addScalar("size_bytes", StandardBasicTypes.LONG)
				.addScalar("content_type", StandardBasicTypes.STRING)
				.addScalar("file_name", StandardBasicTypes.STRING)
				.addScalar("source_url", StandardBasicTypes.STRING)
				.addScalar("retrieved_at", StandardBasicTypes.INSTANT)
				.addScalar("uploaded_by", StandardBasicTypes.UUID)
				.addScalar("display_name", StandardBasicTypes.STRING)
				.addScalar("created_at", StandardBasicTypes.INSTANT)
				.addScalar("is_synthetic", StandardBasicTypes.BOOLEAN)
				.addScalar("text_extraction", StandardBasicTypes.STRING)
				.addScalar("page_count", StandardBasicTypes.INTEGER)
				.addScalar("text_layer_pages", StandardBasicTypes.LONG)
				.addScalar("ocr_pages", StandardBasicTypes.LONG)
				.addScalar("batches", StandardBasicTypes.STRING)
				.setParameter("id", id)
				.getResultList();
		return rows.stream().map(row -> (Object[]) row).findFirst().map(r -> new DocumentItem((UUID) r[0], (String) r[1],
				(Long) r[2], (String) r[3], (String) r[4], (String) r[5], (Instant) r[6],
				new DocumentItem.Person((UUID) r[7], (String) r[8]), (Instant) r[9],
				r[11] == null ? null : DocumentText.Status.valueOf((String) r[11]), (Integer) r[12],
				((Long) r[13]).intValue(), ((Long) r[14]).intValue(), batches((String) r[15]), (Boolean) r[10]));
	}

	@Override
	public Optional<Content> content(UUID id) {
		List<?> rows = entityManager.createNativeQuery(
				"select content, content_type, file_name from source_document where id = :id")
				.unwrap(NativeQuery.class)
				.addScalar("content", StandardBasicTypes.BINARY)
				.addScalar("content_type", StandardBasicTypes.STRING)
				.addScalar("file_name", StandardBasicTypes.STRING)
				.setParameter("id", id)
				.getResultList();
		return rows.stream().map(row -> (Object[]) row)
				.findFirst().map(r -> new Content((byte[]) r[0], (String) r[1], (String) r[2]));
	}

	static List<DocumentItem.BatchRef> batches(String json) {
		List<DocumentItem.BatchRef> batches = new ArrayList<>();
		for (JsonNode node : JSON.readTree(json)) {
			batches.add(new DocumentItem.BatchRef(UUID.fromString(node.get("id").asString()),
					ImportStatus.valueOf(node.get("status").asString())));
		}
		return batches;
	}
}
