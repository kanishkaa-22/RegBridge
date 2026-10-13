package com.regbridge.core.imports;

import com.regbridge.core.common.web.ApiProblemException;
import org.springframework.http.HttpStatus;

/** 404: no regulator with this code (the new regulation names its regulator by code, e.g. IRDAI). */
public class RegulatorNotFoundException extends ApiProblemException {

	public RegulatorNotFoundException(String code) {
		super(HttpStatus.NOT_FOUND, "regulator-not-found", "Regulator not found", "No regulator with code '" + code + "'.");
		property("code", code);
	}
}
