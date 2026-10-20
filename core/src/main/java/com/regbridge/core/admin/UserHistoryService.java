package com.regbridge.core.admin;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import com.regbridge.core.common.audit.AuditEvent;
import com.regbridge.core.common.audit.AuditQueries;
import com.regbridge.core.common.audit.AuditQueries.AuditedTable;
import com.regbridge.core.user.UserNotFoundException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * A user account's history (admins only), from audit_log in one statement: created, role changes, deactivation and
 * reactivation, password resets and own changes, wrong passwords, lockouts and unlocks. The audit trigger leaves
 * password_hash out, so a password change shows as password_changed_at (and must_change_password for a reset).
 */
@Service
@Transactional(readOnly = true)
public class UserHistoryService {

	private static final JsonMapper JSON = JsonMapper.builder().build();

	private final AuditQueries auditQueries;

	public UserHistoryService(AuditQueries auditQueries) {
		this.auditQueries = auditQueries;
	}

	/** 404 only if the audit log has never seen this id. */
	public UserHistory history(UUID id) {
		List<AuditEvent> events = auditQueries.historyById(AuditedTable.app_user, id);
		if (events.isEmpty()) {
			throw new UserNotFoundException(id);
		}
		return new UserHistory(id, events.stream().map(event -> {
			Described described = describe(event, id);
			return new UserHistory.Event(event.auditId(), event.action(), described.kind(), event.changedAt(),
					event.actorId() == null ? null : new UserHistory.Person(event.actorId(), event.actorName()),
					described.summary(), event.changes());
		}).toList());
	}

	record Described(String kind, String summary) {
	}

	/** What one event did, in a sentence; the first that applies of the account's own fields. */
	static Described describe(AuditEvent event, UUID userId) {
		String who = event.actorId() == null ? null
				: event.actorName() != null ? event.actorName() : "user " + event.actorId() + " (no longer in app_user)";
		boolean self = userId.equals(event.actorId());
		JsonNode before = parse(event.oldData());
		JsonNode after = parse(event.newData());
		return switch (event.action()) {
			case "INSERT" -> new Described("created", "Created as " + text(after, "role")
					+ (who == null ? " (no actor recorded: seed data or set up directly in the database)." : " by " + who + ".")
					+ ("true".equals(text(after, "must_change_password")) ? " The temporary password must be changed at the first login." : ""));
			case "DELETE" -> new Described("deleted", "Deleted" + by(who) + ".");
			default -> update(before, after, who, self);
		};
	}

	private static Described update(JsonNode before, JsonNode after, String who, boolean self) {
		if (changed(before, after, "is_active")) {
			return "true".equals(text(after, "is_active"))
					? new Described("reactivated", "Reactivated" + by(who) + ".")
					: new Described("deactivated", "Deactivated" + by(who) + "; the user's sessions ended.");
		}
		if (changed(before, after, "role")) {
			return new Described("role_changed", "Role changed from " + text(before, "role") + " to "
					+ text(after, "role") + by(who) + "; the user's sessions ended.");
		}
		if (changed(before, after, "password_changed_at")) {
			return "true".equals(text(after, "must_change_password")) && !self
					? new Described("password_reset", "Password reset" + by(who)
							+ ": a temporary password that must be changed at the next login; the user's sessions ended.")
					: new Described("password_changed", (self ? "Changed their own password" : "Password changed" + by(who))
							+ "; their sessions ended.");
		}
		if (text(after, "locked_until") != null && changed(before, after, "locked_until")) {
			// the locking failure resets the count to 0, so the row before tells how many came first
			return new Described("locked", "Locked until " + utc(text(after, "locked_until")) + " after "
					+ (number(before, "failed_login_count") + 1) + " wrong passwords in a row" + attempt(who, self) + ".");
		}
		if (number(after, "failed_login_count") > number(before, "failed_login_count")) {
			return new Described("wrong_password", "Wrong password (" + text(after, "failed_login_count")
					+ " in a row)" + attempt(who, self) + ".");
		}
		if (number(after, "failed_login_count") < number(before, "failed_login_count")
				|| changed(before, after, "locked_until")) {
			return self
					? new Described("login_after_failures", "Logged in; the count of wrong passwords was reset.")
					: new Described("unlocked", "Unlocked" + by(who) + "; the count of wrong passwords was reset.");
		}
		return new Described("updated", "Updated" + by(who) + ".");
	}

	private static String by(String who) {
		return who == null ? " (no actor recorded)" : " by " + who;
	}

	/** A wrong password comes from a login (nobody logged in yet) or from the user's own password change. */
	private static String attempt(String who, boolean self) {
		return self ? " when changing their own password" : who == null ? " at a login" : ", recorded by " + who;
	}

	/** A timestamp from the audit log (stored with the database's offset, e.g. +05:30) in UTC. */
	static String utc(String stored) {
		try {
			return OffsetDateTime.parse(stored).toInstant().toString();
		} catch (RuntimeException notATimestamp) {
			return stored;
		}
	}

	private static boolean changed(JsonNode before, JsonNode after, String field) {
		return !Objects.equals(text(before, field), text(after, field));
	}

	private static long number(JsonNode node, String field) {
		String value = text(node, field);
		return value == null ? 0 : Long.parseLong(value);
	}

	private static JsonNode parse(String json) {
		return JSON.readTree(json == null ? "{}" : json);
	}

	private static String text(JsonNode node, String field) {
		JsonNode value = node.get(field);
		return value == null || value.isNull() ? null : value.asString();
	}
}
