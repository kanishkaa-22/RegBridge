package com.regbridge.core.imports;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.UUID;

import com.regbridge.core.common.web.InvalidInputException;
import com.regbridge.core.imports.CreateImportRequest.Item;
import com.regbridge.core.imports.ImportClassifier.Classified;
import com.regbridge.core.imports.ImportClassifier.Current;
import org.junit.jupiter.api.Test;

/** Classification of import items against current requirements: pure logic, no Spring, no database. */
class ImportClassifierTest {

	private static final String TEXT_11_3 = "[FICTITIOUS TEXT FOR TESTING] The insurer shall resolve every grievance "
			+ "within fourteen days of its receipt and, where the grievance is rejected in whole or in part, shall inform "
			+ "the complainant of the reasons together with the details of the further escalation available.";

	private final Current r111 = new Current(UUID.randomUUID(), "Regulation 11(1)", "Acknowledge within three days.");
	private final Current r113 = new Current(UUID.randomUUID(), "Regulation 11(3)", TEXT_11_3);
	private final Current r145 = new Current(UUID.randomUUID(), "Regulation 14(5)", "Settle within thirty days.");
	private final List<Current> current = List.of(r111, r113, r145);

	@Test
	void sameSectionAndWordingIgnoringWhitespaceIsUnchanged() {
		String rewrapped = "  " + TEXT_11_3.replace(" within ", "\n  within ").replace(" and, ", " and,\t") + " ";

		List<Classified> result = classify(item("regulation  11(3)", rewrapped));

		assertThat(result).singleElement().satisfies(c -> {
			assertThat(c.action()).isEqualTo(ImportItemAction.unchanged);
			assertThat(c.matchedRequirementId()).isEqualTo(r113.id());
			assertThat(c.section()).isEqualTo("regulation 11(3)");
			assertThat(c.verbatimText()).isEqualTo(rewrapped.strip());   // stored as supplied (outer whitespace trimmed)
		});
	}

	@Test
	void differentWordingIsChangedAndAnUnknownSectionIsNew() {
		List<Classified> result = classify(item("Regulation 11(1)", "Acknowledge within two days."),
				item("Regulation 11(4)", "Publish statistics."));

		assertThat(result).extracting(Classified::action).containsExactly(ImportItemAction.changed, ImportItemAction.new_);
		assertThat(result).extracting(Classified::matchedRequirementId).containsExactly(r111.id(), null);
		assertThat(result).extracting(Classified::position).containsExactly(1, 2);
	}

	@Test
	void caseMattersInTheWording() {
		assertThat(classify(item("Regulation 11(1)", "acknowledge within three days.")))
				.singleElement().extracting(Classified::action).isEqualTo(ImportItemAction.changed);
	}

	@Test
	void renumberedSectionIsChangedEvenWithTheSameTextAndItsOldNumberCanBeReused() {
		List<Classified> result = classify(
				new Item("Regulation 11(5)", TEXT_11_3, 9, r113.id(), null),
				item("Regulation 11(3)", "A new rule now numbered 11(3)."));

		assertThat(result).extracting(Classified::action).containsExactly(ImportItemAction.changed, ImportItemAction.new_);
		assertThat(result.getFirst().matchedRequirementId()).isEqualTo(r113.id());
		assertThat(result.getFirst().page()).isEqualTo(9);
	}

	@Test
	void retiredSectionsComeLastWithoutText() {
		List<Classified> result = ImportClassifier.classify(current, List.of(item("Regulation 11(4)", "x")),
				List.of(" regulation 14(5) "), false);

		assertThat(result).extracting(Classified::action).containsExactly(ImportItemAction.new_, ImportItemAction.retire);
		assertThat(result.get(1)).isEqualTo(new Classified(2, "Regulation 14(5)", null, null, ImportItemAction.retire, r145.id()));
	}

	@Test
	void matchesThatCantWorkAre422() {
		assertThatThrownBy(() -> classify(new Item("Regulation 11(1)", "x", null, null, true)))
				.isInstanceOf(ImportMatchInvalidException.class).hasMessageContaining("is already current");
		assertThatThrownBy(() -> classify(new Item("Regulation 99(9)", "x", null, UUID.randomUUID(), null)))
				.isInstanceOf(ImportMatchInvalidException.class).hasMessageContaining("not a current requirement");
		assertThatThrownBy(() -> classify(new Item("Regulation 11(5)", "x", null, r111.id(), null),
				new Item("Regulation 11(6)", "y", null, r111.id(), null)))
				.isInstanceOf(ImportMatchInvalidException.class).hasMessageContaining("more than one item");
		assertThatThrownBy(() -> ImportClassifier.classify(current, List.of(new Item("Regulation 11(5)", "x", null, r145.id(), null)),
				List.of("Regulation 14(5)"), false))
				.isInstanceOf(ImportMatchInvalidException.class).hasMessageContaining("both replaced by an item and retired");
		// renumbering onto a section that stays current would leave two current rows with one number
		assertThatThrownBy(() -> classify(new Item("Regulation 14(5)", "x", null, r111.id(), null)))
				.isInstanceOf(ImportMatchInvalidException.class).hasMessageContaining("Regulation 14(5)");
	}

	@Test
	void badInputIs400() {
		assertThatThrownBy(() -> ImportClassifier.classify(current, List.of(), null, false))
				.isInstanceOf(InvalidInputException.class).hasMessage("Field 'items' must contain at least one section.");
		assertThatThrownBy(() -> classify(item(" ", "x"))).hasMessage("Field 'items[0].section' is required.");
		assertThatThrownBy(() -> classify(item("Para 1", "  "))).hasMessage("Field 'items[0].verbatimText' is required.");
		assertThatThrownBy(() -> classify(new Item("Para 1", "x", 0, null, null))).hasMessage("Field 'items[0].page' must be 1 or more.");
		assertThatThrownBy(() -> classify(item("Para 1", "x"), item("para  1", "y"))).hasMessage("Section 'para 1' appears more than once.");
		assertThatThrownBy(() -> classify(new Item("Para 1", "x", null, r111.id(), true))).hasMessageContaining("not both");
		assertThatThrownBy(() -> classify(item("Para 1", "x".repeat(ImportClassifier.MAX_TEXT_LENGTH + 1))))
				.hasMessageContaining("the maximum is 100000");
		assertThatThrownBy(() -> ImportClassifier.classify(List.of(), List.of(new Item("Para 1", "x", null, r111.id(), null)),
				null, true)).isInstanceOf(InvalidInputException.class).hasMessageContaining("only for a new version");
	}

	private List<Classified> classify(Item... items) {
		return ImportClassifier.classify(current, List.of(items), null, false);
	}

	private static Item item(String section, String text) {
		return new Item(section, text, null, null, null);
	}
}
