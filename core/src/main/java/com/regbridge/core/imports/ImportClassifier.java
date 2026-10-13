package com.regbridge.core.imports;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.regbridge.core.common.web.InvalidInputException;

/**
 * Classifies the items of an import against the regulation's current requirements (pure logic, no database).
 * <ol>
 * <li>Items with matchRequirementId replace that requirement (renumbering).</li>
 * <li>retireSections end those requirements (no successor).</li>
 * <li>Other items match by section key (whitespace collapsed, case ignored); a requirement already matched
 * in steps 1-2 doesn't match again, so its section number can be reused by a new item.</li>
 * <li>Matched: unchanged if the wording is the same ignoring whitespace, else changed. Not matched: new.</li>
 * <li>No resulting current section may collide with another current requirement left untouched.</li>
 * </ol>
 * Bad input is a 400; a match that can't work is a 422.
 */
final class ImportClassifier {

	static final int MAX_ITEMS = 500;
	static final int MAX_SECTION_LENGTH = 200;
	static final int MAX_TEXT_LENGTH = 100_000;

	/** A current requirement of the target regulation. */
	record Current(UUID id, String section, String verbatimText) {
	}

	/** One classified item, in position order; verbatimText is null for retire. */
	record Classified(int position, String section, String verbatimText, Integer page, ImportItemAction action,
			UUID matchedRequirementId) {
	}

	private ImportClassifier() {
	}

	static List<Classified> classify(List<Current> current, List<CreateImportRequest.Item> items,
			List<String> retireSections, boolean newRegulation) {
		List<CreateImportRequest.Item> given = items == null ? List.of() : items;
		List<String> retire = retireSections == null ? List.of() : retireSections;
		if (given.isEmpty() && retire.isEmpty()) {
			throw new InvalidInputException("Field 'items' must contain at least one section.");
		}
		if (given.size() + retire.size() > MAX_ITEMS) {
			throw new InvalidInputException("An import has at most %d items; got %d.".formatted(MAX_ITEMS,
					given.size() + retire.size()));
		}
		if (newRegulation && (!retire.isEmpty() || given.stream().anyMatch(i -> i != null && i.matchRequirementId() != null))) {
			throw new InvalidInputException("A new regulation has no current requirements: "
					+ "'matchRequirementId' and 'retireSections' are only for a new version of an existing regulation.");
		}

		// 1. Input: sections, texts, pages, unique keys
		List<String> sections = new ArrayList<>();
		List<String> texts = new ArrayList<>();
		Set<String> keys = new HashSet<>();
		for (int k = 0; k < given.size(); k++) {
			CreateImportRequest.Item item = given.get(k);
			String where = "items[%d]".formatted(k);
			if (item == null || item.section() == null || item.section().isBlank()) {
				throw new InvalidInputException("Field '%s.section' is required.".formatted(where));
			}
			String section = Sections.normalize(item.section());
			if (section.length() > MAX_SECTION_LENGTH) {
				throw new InvalidInputException("Field '%s.section' has %d characters; the maximum is %d."
						.formatted(where, section.length(), MAX_SECTION_LENGTH));
			}
			if (item.verbatimText() == null || item.verbatimText().isBlank()) {
				throw new InvalidInputException("Field '%s.verbatimText' is required.".formatted(where));
			}
			String text = item.verbatimText().strip();
			if (text.length() > MAX_TEXT_LENGTH) {
				throw new InvalidInputException("Field '%s.verbatimText' has %d characters; the maximum is %d."
						.formatted(where, text.length(), MAX_TEXT_LENGTH));
			}
			if (item.page() != null && item.page() < 1) {
				throw new InvalidInputException("Field '%s.page' must be 1 or more.".formatted(where));
			}
			if (item.matchRequirementId() != null && Boolean.TRUE.equals(item.forceNew())) {
				throw new InvalidInputException("Field '%s': use either 'matchRequirementId' or 'new', not both.".formatted(where));
			}
			if (!keys.add(Sections.key(section))) {
				throw new InvalidInputException("Section '%s' appears more than once.".formatted(section));
			}
			sections.add(section);
			texts.add(text);
		}
		for (String section : retire) {
			if (section == null || section.isBlank()) {
				throw new InvalidInputException("Field 'retireSections' must not contain blank sections.");
			}
			if (!keys.add(Sections.key(section))) {
				throw new InvalidInputException("Section '%s' appears more than once.".formatted(Sections.normalize(section)));
			}
		}

		Map<UUID, Current> byId = new LinkedHashMap<>();
		Map<String, Current> byKey = new HashMap<>();
		for (Current c : current) {
			byId.put(c.id(), c);
			byKey.put(Sections.key(c.section()), c);
		}
		Set<UUID> used = new HashSet<>();
		UUID[] matched = new UUID[given.size()];

		// 2. Explicit matches (renumbering)
		for (int k = 0; k < given.size(); k++) {
			UUID id = given.get(k).matchRequirementId();
			if (id == null) {
				continue;
			}
			if (!byId.containsKey(id)) {
				throw new ImportMatchInvalidException("Requirement %s is not a current requirement of this regulation."
						.formatted(id));
			}
			if (!used.add(id)) {
				throw new ImportMatchInvalidException("Requirement %s is matched by more than one item.".formatted(id));
			}
			matched[k] = id;
		}
		// 3. Retired sections
		List<Classified> retired = new ArrayList<>();
		for (String section : retire) {
			Current c = byKey.get(Sections.key(section));
			if (c == null) {
				throw new ImportMatchInvalidException("Section '%s' to retire is not a current requirement of this regulation."
						.formatted(Sections.normalize(section)));
			}
			if (!used.add(c.id())) {
				throw new ImportMatchInvalidException("Section '%s' is both replaced by an item and retired."
						.formatted(c.section()));
			}
			retired.add(new Classified(0, c.section(), null, null, ImportItemAction.retire, c.id()));
		}
		// 4. Match the rest by section key
		for (int k = 0; k < given.size(); k++) {
			if (matched[k] != null || Boolean.TRUE.equals(given.get(k).forceNew())) {
				continue;
			}
			Current c = byKey.get(Sections.key(sections.get(k)));
			if (c != null && used.add(c.id())) {
				matched[k] = c.id();
			}
		}
		// 5. Classify; no resulting section may collide with a current requirement left untouched
		List<Classified> result = new ArrayList<>();
		for (int k = 0; k < given.size(); k++) {
			Current owner = byKey.get(Sections.key(sections.get(k)));
			if (owner != null && !owner.id().equals(matched[k]) && !used.contains(owner.id())) {
				throw new ImportMatchInvalidException(("Section '%s' is already current (requirement %s) and this import "
						+ "doesn't replace or retire it.").formatted(owner.section(), owner.id()));
			}
			// unchanged = same section and same wording; a renumbered section is a new row even if its text is the same
			Current old = matched[k] == null ? null : byId.get(matched[k]);
			ImportItemAction action = old == null ? ImportItemAction.new_
					: Sections.key(old.section()).equals(Sections.key(sections.get(k)))
							&& Sections.sameWording(old.verbatimText(), texts.get(k)) ? ImportItemAction.unchanged
					: ImportItemAction.changed;
			result.add(new Classified(k + 1, sections.get(k), texts.get(k), given.get(k).page(), action, matched[k]));
		}
		int position = given.size();
		for (Classified r : retired) {
			result.add(new Classified(++position, r.section(), null, null, ImportItemAction.retire, r.matchedRequirementId()));
		}
		return result;
	}
}
