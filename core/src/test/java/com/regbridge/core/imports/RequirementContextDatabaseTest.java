package com.regbridge.core.imports;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

import com.regbridge.core.common.web.InvalidInputException;
import com.regbridge.core.requirement.ContextPiece;
import com.regbridge.core.requirement.ContextPiece.Kind;
import com.regbridge.core.requirement.RequirementService;
import com.regbridge.core.testsupport.OwnerSql;
import com.regbridge.core.testsupport.WithPostgres;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

/**
 * Real data b5: a requirement's context (V15). The words printed around a list item travel from the import to the
 * requirement, are checked against the document like its text, never become part of verbatim_text, and can't change
 * afterwards. Every test is ROLLED BACK; the document is synthetic and unique per test.
 */
@SpringBootTest
@WithPostgres
@Transactional
class RequirementContextDatabaseTest {

	private static final String URL = "https://regulator.example.invalid/reg-2025-03-context";
	private static final List<ContextPiece> CONTEXT = List.of(
			new ContextPiece(Kind.heading, "Para 99", "Prospectus"),
			new ContextPiece(Kind.refers_to, "Para 99", "refer Regulation 9 (c) of the Regulations"),
			new ContextPiece(Kind.lead_in, "Para 99", "Minimum Information to be given to customers at the time of sale:"));

	@Autowired
	private DocumentService documents;

	@Autowired
	private ImportService imports;

	@Autowired
	private RequirementService requirements;

	@Autowired
	private JdbcTemplate jdbc;

	@Autowired
	private OwnerSql owner;

	private UUID reviewerA;
	private UUID reviewerB;
	private UUID regulation;

	@BeforeEach
	void setUp() {
		reviewerA = userId("reviewer.a@regbridge.local");
		reviewerB = userId("reviewer.b@regbridge.local");
		regulation = jdbc.queryForObject("select id from regulation where citation = 'SYN-IRA/REG/2025/03'", UUID.class);
	}

	@Test
	void theContextTravelsFromTheImportToTheRequirementAndNeverIntoItsText() {
		ImportBatchDetail batch = create(upload(), item("extent of insurance cover.", CONTEXT));

		ImportBatchDetail.Item item = batch.items().getFirst();
		assertThat(item.verbatim().status()).isEqualTo(VerbatimCheck.Status.found);
		assertThat(item.context()).isEqualTo(CONTEXT);
		assertThat(item.verbatimText()).isEqualTo("extent of insurance cover.");

		UUID created = imports.confirm(batch.id(), reviewerB, null).items().getFirst().createdRequirementId();
		assertThat(requirements.detail(created).context()).isEqualTo(CONTEXT);
		assertThat(requirements.detail(created).verbatimText()).isEqualTo("extent of insurance cover.");
		assertThat(jdbc.queryForObject("select jsonb_array_length(context) from requirement where id = ?", Integer.class,
				created)).isEqualTo(3);
	}

	@Test
	void anItemWithoutContextStoresNone() {
		UUID created = imports.confirm(create(upload(), item("extent of insurance cover.", null)).id(), reviewerB, null)
				.items().getFirst().createdRequirementId();
		assertThat(requirements.detail(created).context()).isEmpty();
		assertThat(jdbc.queryForObject("select context is null from requirement where id = ?", Boolean.class, created))
				.isTrue();
	}

	@Test
	void aContextPieceThatIsNotPrintedInTheDocumentNeedsASignOff() {
		List<ContextPiece> wrong = List.of(new ContextPiece(Kind.lead_in, "Para 99", "Words the regulator never printed:"));
		ImportBatchDetail.Item item = create(upload(), item("extent of insurance cover.", wrong)).items().getFirst();

		assertThat(item.verbatim().status()).isEqualTo(VerbatimCheck.Status.not_found);
		assertThat(item.verbatim().note()).startsWith("The section's text is on page 1, but its context piece Para 99 "
				+ "(lead in) is not:");
	}

	@Test
	void contextPiecesAreChecked() {
		UUID document = upload();
		for (List<ContextPiece> bad : List.of(List.of(new ContextPiece(null, "Para 99", "x")),
				List.of(new ContextPiece(Kind.heading, " ", "x")), List.of(new ContextPiece(Kind.heading, "Para 99", "")),
				List.of(new ContextPiece(Kind.heading, "Para 99", "x".repeat(ContextPiece.MAX_TEXT + 1))),
				Collections.nCopies(ContextPiece.MAX_PIECES + 1, new ContextPiece(Kind.heading, "Para 99", "x")))) {
			assertThatThrownBy(() -> create(document, item("extent of insurance cover.", bad)))
					.isInstanceOf(InvalidInputException.class).hasMessageContaining("context piece");
		}
		assertThat(ContextPiece.valid(List.of(new ContextPiece(Kind.heading, " Para 99 ", " Prospectus ")), "x"))
				.containsExactly(new ContextPiece(Kind.heading, "Para 99", "Prospectus"));
		assertThat(ContextPiece.parse(ContextPiece.toJson(CONTEXT))).isEqualTo(CONTEXT);
		assertThat(ContextPiece.toJson(List.of())).isNull();
	}

	// ---------------- V15's safety nets (as the owner: the rule, not a permission) ----------------

	@Test
	void databaseAcceptsOnlyWellFormedContext() {
		for (String good : List.of("[{\"kind\": \"lead_in\", \"label\": \"Para 3\", \"text\": \"Minimum Information:\"}]",
				"[{\"kind\": \"chapter\", \"label\": \"Chapter II\", \"text\": \"ACTIVITIES\"}, "
						+ "{\"kind\": \"refers_to\", \"label\": \"Para 3\", \"text\": \"refer Regulation 9 (c)\"}]")) {
			assertThat(jdbc.queryForObject("select context_pieces_valid(?::jsonb)", Boolean.class, good)).as(good).isTrue();
		}
		assertThat(jdbc.queryForObject("select context_pieces_valid(null)", Boolean.class)).isTrue();
		for (String bad : List.of("[]", "{\"kind\": \"heading\"}", "[\"Prospectus\"]",
				"[{\"kind\": \"title\", \"label\": \"Para 3\", \"text\": \"x\"}]",
				"[{\"kind\": \"heading\", \"label\": \" \", \"text\": \"x\"}]",
				"[{\"kind\": \"heading\", \"label\": \"Para 3\", \"text\": 3}]",
				"[{\"kind\": \"heading\", \"label\": \"Para 3\", \"text\": \"x\", \"extra\": 1}]")) {
			assertThat(jdbc.queryForObject("select context_pieces_valid(?::jsonb)", Boolean.class, bad)).as(bad).isFalse();
		}
		UUID id = create(upload(), item("extent of insurance cover.", null)).id();
		assertThatThrownBy(() -> owner.update("""
				insert into import_item (batch_id, position, section, verbatim_text, action, origin, context, is_synthetic)
				values (?, 99, 'Regulation 99(9)', '[FICTITIOUS] x', 'new', 'manual', '[]'::jsonb, true)""", id))
				.isInstanceOf(DataAccessException.class).rootCause().hasMessageContaining("import_item_context_check");
	}

	@Test
	void databaseKeepsTheContextFixedOnTheItemAndTheRequirement() {
		ImportBatchDetail batch = create(upload(), item("extent of insurance cover.", CONTEXT));
		String other = "[{\"kind\": \"heading\", \"label\": \"Para 99\", \"text\": \"Other\"}]";
		assertThatThrownBy(() -> owner.update("update import_item set context = ?::jsonb where batch_id = ?", other,
				batch.id()))
				.isInstanceOf(DataAccessException.class).rootCause().hasMessageContaining("fixed after insert");
		UUID created = imports.confirm(batch.id(), reviewerB, null).items().getFirst().createdRequirementId();
		assertThatThrownBy(() -> owner.update("update requirement set context = ?::jsonb where id = ?", other, created))
				.isInstanceOf(DataAccessException.class).rootCause().hasMessageContaining("is immutable");
	}

	// ---------------- helpers ----------------

	private ImportBatchDetail create(UUID document, CreateImportRequest.Item item) {
		return imports.create(reviewerA, new CreateImportRequest(document, regulation, null, List.of(item), null));
	}

	private static CreateImportRequest.Item item(String text, List<ContextPiece> context) {
		return new CreateImportRequest.Item("Regulation 99(1)", text, 1, null, null, null, null, context);
	}

	/** A synthetic document printing a heading with a cross-reference, a lead-in and a list item, unique per call. */
	private UUID upload() {
		String text = "[FICTITIOUS TEXT FOR TESTING] " + UUID.randomUUID() + "\n"
				+ "99. Prospectus (refer Regulation 9 (c) of the Regulations)- A prospectus shall be legible.\n"
				+ "Minimum Information to be given to customers at the time of sale:\n"
				+ "99.1. extent of insurance cover.\n";
		return documents.upload(reviewerA, new DocumentService.Upload(text.getBytes(StandardCharsets.UTF_8), "c.txt", URL,
				null)).id();
	}

	private UUID userId(String email) {
		return jdbc.queryForObject("select id from app_user where email = ?", UUID.class, email);
	}
}
