package com.regbridge.core.mapping;

/**
 * Body of POST /api/mappings/{id}/approve and /reject. The comment is optional for approve
 * and required for reject; MappingDecisionService checks both (one place for the rules).
 *
 * @param reviewSeconds optional: the visible seconds the reviewer spent on the mapping's detail page before deciding,
 *                      as their browser measured it. Older clients don't send it; a missing or implausible value
 *                      (not 1 to 3600) is stored as unknown and never changes the decision.
 */
public record DecisionRequest(String comment, Integer reviewSeconds) {
}
