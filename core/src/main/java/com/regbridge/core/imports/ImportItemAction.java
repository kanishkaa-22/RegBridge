package com.regbridge.core.imports;

import com.fasterxml.jackson.annotation.JsonValue;

/**
 * What confirming an item does (native enum import_item_action, V7): new = a new current requirement;
 * changed = new wording superseding the matched requirement; unchanged = nothing; retire = the matched
 * requirement stops being current, without a successor.
 */
public enum ImportItemAction {
	new_, changed, unchanged, retire;

	/** The database and JSON label ("new" is a Java keyword). */
	@JsonValue
	public String label() {
		return this == new_ ? "new" : name();
	}

	public static ImportItemAction ofLabel(String label) {
		return "new".equals(label) ? new_ : valueOf(label);
	}
}
