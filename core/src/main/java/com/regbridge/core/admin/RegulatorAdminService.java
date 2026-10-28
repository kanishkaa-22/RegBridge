package com.regbridge.core.admin;

import java.util.List;
import java.util.Locale;
import java.util.UUID;

import com.regbridge.core.common.db.TransactionSettings;
import com.regbridge.core.common.web.ApiProblemException;
import com.regbridge.core.common.web.InvalidInputException;
import com.regbridge.core.imports.DataKind;
import jakarta.persistence.EntityManager;
import org.hibernate.query.NativeQuery;
import org.hibernate.type.StandardBasicTypes;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Regulators (admins): who issues the rules a new regulation is imported under (e.g. IRDAI). A real database starts
 * with none; the regulator is real or synthetic as the database is (DataKind). Jurisdiction IN (India only).
 */
@Service
public class RegulatorAdminService {

	private static final Logger log = LoggerFactory.getLogger(RegulatorAdminService.class);

	static final int MAX_CODE = 20;
	static final int MAX_NAME = 200;
	static final int MAX_WEBSITE = 500;

	/** POST /api/admin/regulators. */
	public record CreateRegulator(String code, String name, String website) {
	}

	/** A regulator as stored. */
	public record RegulatorItem(UUID id, String code, String name, String jurisdiction, String website,
			boolean synthetic) {
	}

	private final EntityManager entityManager;
	private final TransactionSettings transactionSettings;
	private final DataKind dataKind;

	public RegulatorAdminService(EntityManager entityManager, TransactionSettings transactionSettings,
			DataKind dataKind) {
		this.entityManager = entityManager;
		this.transactionSettings = transactionSettings;
		this.dataKind = dataKind;
	}

	@Transactional
	public RegulatorItem create(UUID adminId, CreateRegulator body) {
		if (body == null) {
			throw new InvalidInputException("Body {\"code\", \"name\", \"website\"} is required.");
		}
		String code = validCode(body.code());
		String name = body.name() == null ? "" : body.name().strip();
		if (name.isEmpty() || name.length() > MAX_NAME) {
			throw new InvalidInputException("Field 'name' is required, at most %d characters (e.g. \"Insurance "
					.formatted(MAX_NAME) + "Regulatory and Development Authority of India\").");
		}
		String website = body.website() == null || body.website().isBlank() ? null : body.website().strip();
		if (website != null && (website.length() > MAX_WEBSITE
				|| !(website.startsWith("https://") || website.startsWith("http://")))) {
			throw new InvalidInputException("Field 'website' must start with https:// or http:// and have at most %d "
					.formatted(MAX_WEBSITE) + "characters.");
		}
		transactionSettings.auditActor(adminId);
		List<?> existing = entityManager.createNativeQuery("select id from regulator where lower(code) = lower(:code)")
				.setParameter("code", code)
				.getResultList();
		if (!existing.isEmpty()) {
			throw new RegulatorAlreadyExistsException(code, (UUID) existing.getFirst());
		}
		boolean synthetic = !dataKind.real();
		NativeQuery<?> insert = entityManager.createNativeQuery("""
				insert into regulator (code, name, jurisdiction, website, is_synthetic)
				values (:code, :name, 'IN', :website, :synthetic)
				returning id""", UUID.class)
				.unwrap(NativeQuery.class);
		insert.setParameter("code", code);
		insert.setParameter("name", name);
		insert.setParameter("website", website, StandardBasicTypes.STRING);
		insert.setParameter("synthetic", synthetic);
		UUID id = (UUID) insert.getSingleResult();
		log.info("Admin {} created regulator {} ({})", adminId, code, id);
		return new RegulatorItem(id, code, name, "IN", website, synthetic);
	}

	/** 2 to 20 characters: capital letters, digits and hyphens, starting with a letter (e.g. IRDAI, SYN-IRA). */
	static String validCode(String raw) {
		String code = raw == null ? "" : raw.strip().toUpperCase(Locale.ROOT);
		boolean valid = code.length() >= 2 && code.length() <= MAX_CODE && code.charAt(0) >= 'A' && code.charAt(0) <= 'Z'
				&& code.chars().allMatch(c -> (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9') || c == '-');
		if (!valid) {
			throw new InvalidInputException("Field 'code' must be 2 to %d capital letters, digits or hyphens, starting "
					.formatted(MAX_CODE) + "with a letter (e.g. \"IRDAI\"); got '%s'.".formatted(raw));
		}
		return code;
	}

	/** 409: a regulator with this code exists. */
	public static class RegulatorAlreadyExistsException extends ApiProblemException {

		RegulatorAlreadyExistsException(String code, UUID regulatorId) {
			super(HttpStatus.CONFLICT, "regulator-already-exists", "Regulator already exists",
					"Regulator %s already exists (%s).".formatted(code, regulatorId));
			property("regulatorId", regulatorId);
		}
	}
}
