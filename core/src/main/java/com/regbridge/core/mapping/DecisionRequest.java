package com.regbridge.core.mapping;

/**
 * Body of POST /api/mappings/{id}/approve and /reject. The comment is optional for approve
 * and required for reject; MappingDecisionService checks both (one place for the rules).
 */
public record DecisionRequest(String comment) {
}
