package com.regbridge.core.requirement;

import java.util.List;

import com.regbridge.core.common.web.InvalidInputException;
import io.swagger.v3.oas.annotations.media.Schema;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * One piece of a requirement's context (V15): words printed around its verbatim text that it needs to be understood,
 * never part of that text. A list item's context is, for example, its chapter's title, its paragraph's heading
 * ("Prospectus"), that heading's cross-reference ("refer Regulation 9 (c) of the Regulations") and the lead-in the
 * item completes ("Minimum Information to be given to customers at the time of sale:"). Each piece is printed in the
 * document as it stands (the verbatim check looks for it); the label says where it comes from ("Chapter II",
 * "Para 3", "Heading" for a side heading).
 */
@Schema(name = "ContextPiece")
public record ContextPiece(Kind kind, String label, String text) {

	public enum Kind {
		chapter, heading, refers_to, lead_in
	}

	public static final int MAX_PIECES = 20;
	public static final int MAX_LABEL = 100;
	public static final int MAX_TEXT = 2000;

	private static final JsonMapper JSON = JsonMapper.builder().build();
	private static final TypeReference<List<ContextPiece>> LIST = new TypeReference<>() {
	};

	/** The stored jsonb (null = no context) as a list; never null. */
	public static List<ContextPiece> parse(String json) {
		return json == null ? List.of() : JSON.readValue(json, LIST);
	}

	/** The list as jsonb text, or null for none (stored as SQL null). */
	public static String toJson(List<ContextPiece> pieces) {
		return pieces == null || pieces.isEmpty() ? null : JSON.writeValueAsString(pieces);
	}

	/**
	 * The pieces as given, stripped, or 400 naming what is wrong: at most 20, each with a kind, a label of 1 to 100
	 * characters and a text of 1 to 2000 (the V15 CHECK holds the same rules).
	 */
	public static List<ContextPiece> valid(List<ContextPiece> pieces, String section) {
		if (pieces == null) {
			return List.of();
		}
		if (pieces.size() > MAX_PIECES) {
			throw new InvalidInputException("Item '%s': at most %d context pieces; got %d."
					.formatted(section, MAX_PIECES, pieces.size()));
		}
		return pieces.stream().map(piece -> {
			String label = piece == null || piece.label() == null ? "" : piece.label().strip();
			String text = piece == null || piece.text() == null ? "" : piece.text().strip();
			if (piece == null || piece.kind() == null || label.isEmpty() || label.length() > MAX_LABEL || text.isEmpty()
					|| text.length() > MAX_TEXT) {
				throw new InvalidInputException(("Item '%s': every context piece needs a kind (chapter, heading, refers_to, "
						+ "lead_in), a label of 1 to %d characters and a text of 1 to %d characters.")
						.formatted(section, MAX_LABEL, MAX_TEXT));
			}
			return new ContextPiece(piece.kind(), label, text);
		}).toList();
	}
}
