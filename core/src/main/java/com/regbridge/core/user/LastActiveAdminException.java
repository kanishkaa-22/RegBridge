package com.regbridge.core.user;

import java.util.UUID;

import com.regbridge.core.common.web.ApiProblemException;
import org.springframework.http.HttpStatus;

/** 409: the change would leave no active admin (V9 refuses it too). */
public class LastActiveAdminException extends ApiProblemException {

	public LastActiveAdminException(UUID userId) {
		super(HttpStatus.CONFLICT, "last-active-admin", "Last active admin",
				"This is the last active admin; make another user admin first.");
		property("userId", userId);
	}
}
