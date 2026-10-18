/**
 * Times: the API sends UTC (…Z); people in India read IST. Dates as "17 Oct 2026", times as "17 Oct 2026, 11:45 IST".
 */
const ZONE = "Asia/Kolkata";

const dateFormat = new Intl.DateTimeFormat("en-IN", { timeZone: ZONE, day: "numeric", month: "short", year: "numeric" });
const timeFormat = new Intl.DateTimeFormat("en-IN", {
  timeZone: ZONE,
  hour: "2-digit",
  minute: "2-digit",
  hourCycle: "h23",
});

export function formatDate(iso: string | null | undefined): string {
  return iso ? dateFormat.format(new Date(iso)) : "";
}

export function formatDateTime(iso: string | null | undefined): string {
  if (!iso) {
    return "";
  }
  const date = new Date(iso);
  return `${dateFormat.format(date)}, ${timeFormat.format(date)} IST`;
}
