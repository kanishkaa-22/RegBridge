package com.regbridge.core.imports;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.EntityManager;
import org.hibernate.query.NativeQuery;
import org.hibernate.type.StandardBasicTypes;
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

	public DatabaseDocumentStore(EntityManager entityManager) {
		this.entityManager = entityManager;
	}

	/** ON CONFLICT DO NOTHING: the database decides "same hash" atomically and the transaction stays usable. */
	@Override
	public Optional<UUID> store(NewDocument d) {
		NativeQuery<?> query = entityManager.createNativeQuery("""
				insert into source_document (sha256, content, size_bytes, content_type, file_name, source_url,
				                             retrieved_at, uploaded_by, is_synthetic)
				values (:sha256, :content, :size, :contentType, :fileName, :sourceUrl, :retrievedAt, :uploadedBy, :synthetic)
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
		return query.getResultList().stream().map(UUID.class::cast).findFirst();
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
				       d.uploaded_by, u.display_name, d.created_at, d.is_synthetic,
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
				.addScalar("batches", StandardBasicTypes.STRING)
				.setParameter("id", id)
				.getResultList();
		return rows.stream().map(row -> (Object[]) row).findFirst().map(r -> new DocumentItem((UUID) r[0], (String) r[1],
				(Long) r[2], (String) r[3], (String) r[4], (String) r[5], (Instant) r[6],
				new DocumentItem.Person((UUID) r[7], (String) r[8]), (Instant) r[9], batches((String) r[11]),
				(Boolean) r[10]));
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
