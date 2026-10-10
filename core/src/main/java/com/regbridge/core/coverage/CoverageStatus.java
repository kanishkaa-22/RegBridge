package com.regbridge.core.coverage;

/**
 * Coverage of one requirement x product cell (values as returned by coverage_cells, V5).
 * not_applicable: a reviewer confirmed (maker-checker) that the requirement doesn't apply; it wins.
 */
public enum CoverageStatus {
	covered, pending, uncovered, not_applicable
}
