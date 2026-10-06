package com.regbridge.core.artifact;

import java.util.UUID;

/** Flat result of the product detail query (product + in-force policy count in one statement). */
public record ProductDetailRow(
		UUID id,
		String code,
		String name,
		String lineOfBusiness,
		String jurisdiction,
		boolean synthetic,
		long inForcePolicyCount) {
}
