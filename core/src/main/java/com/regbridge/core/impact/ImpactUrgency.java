package com.regbridge.core.impact;

/**
 * How pressing an impact item is. Listed in order of urgency (the default sort):
 * overdue (old wording replaced, or old artifact version expired), due_soon (old version expires within
 * regbridge.impact.due-soon-days), upcoming (expires later), no_end_date (a newer version exists but the
 * old one has no end date).
 */
public enum ImpactUrgency {
	overdue, due_soon, upcoming, no_end_date
}
