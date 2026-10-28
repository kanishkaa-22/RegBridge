package com.regbridge.core.admin;

import com.regbridge.core.security.AuthenticatedUser;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Regulators (admins only, AccessRules). */
@RestController
@RequestMapping("/api/admin")
public class RegulatorAdminController {

	private final RegulatorAdminService service;

	public RegulatorAdminController(RegulatorAdminService service) {
		this.service = service;
	}

	/**
	 * POST /api/admin/regulators, body {"code", "name", "website"}: 201 with the regulator (jurisdiction IN; real or
	 * synthetic as the database is), which a new regulation can then be imported under (newRegulation.regulatorCode).
	 * 409 regulator-already-exists for a code that exists (case ignored).
	 */
	@PostMapping("/regulators")
	@ResponseStatus(HttpStatus.CREATED)
	public RegulatorAdminService.RegulatorItem create(@AuthenticationPrincipal AuthenticatedUser admin,
			@RequestBody(required = false) RegulatorAdminService.CreateRegulator body) {
		return service.create(admin.id(), body);
	}
}
