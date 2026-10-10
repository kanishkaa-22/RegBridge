package com.regbridge.core.applicability;

/** Body of POST /api/applicability/{id}/withdraw: the reason is required (at most 2000 characters). */
public record WithdrawApplicabilityRequest(String reason) {
}
