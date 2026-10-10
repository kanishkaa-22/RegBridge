package com.regbridge.core.coverage;

/** Why a cell is uncovered (values as returned by coverage_cells, V4). */
public enum CoverageReason {
	no_mappings, all_rejected, approved_version_not_in_force, only_expired_versions
}
