package com.regbridge.core.requirement;

import java.time.LocalDate;
import java.util.UUID;

/** Flat result of the regulation detail query (regulation + regulator in one statement). */
public record RegulationDetailRow(
		UUID id,
		String citation,
		String title,
		String docType,
		LocalDate publishedDate,
		LocalDate effectiveDate,
		LocalDate repealedDate,
		String url,
		boolean synthetic,
		String regulatorCode,
		String regulatorName,
		String regulatorJurisdiction,
		boolean regulatorSynthetic) {
}
