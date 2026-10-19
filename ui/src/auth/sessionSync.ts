/**
 * Keeps every open tab of the app in step with the one shared session (the HttpOnly REGBRIDGE_SESSION cookie belongs
 * to the browser, not to a tab). A tab that logs out, logs in, changes its password or finds the session ended
 * announces it on a BroadcastChannel; the other tabs react at once (login page, or reload who is logged in). A
 * channel never delivers a message to the instance that sent it, so a tab doesn't react to its own announcement.
 * Same origin only (the browser guarantees it); the message shape is checked anyway.
 */
export type SessionMessage =
  | { type: "logged-in" }
  | { type: "logged-out" }
  | { type: "password-changed" }
  | { type: "session-ended"; detail: string | null };

export const CHANNEL_NAME = "regbridge-session";

const TYPES = new Set(["logged-in", "logged-out", "password-changed", "session-ended"]);

export function isSessionMessage(value: unknown): value is SessionMessage {
  if (typeof value !== "object" || value === null) {
    return false;
  }
  const { type, detail } = value as { type?: unknown; detail?: unknown };
  if (typeof type !== "string" || !TYPES.has(type)) {
    return false;
  }
  return type !== "session-ended" || detail === null || typeof detail === "string";
}

let channel: BroadcastChannel | null = null;

function shared(): BroadcastChannel | null {
  if (typeof BroadcastChannel === "undefined") {
    return null; // very old browsers: each tab still finds out at its next request
  }
  channel ??= new BroadcastChannel(CHANNEL_NAME);
  return channel;
}

/** Tells the other tabs. */
export function announce(message: SessionMessage): void {
  shared()?.postMessage(message);
}

/** Calls the listener for every announcement from another tab; returns the unsubscribe function. */
export function onAnnouncement(listener: (message: SessionMessage) => void): () => void {
  const current = shared();
  if (!current) {
    return () => {};
  }
  const handler = (event: MessageEvent) => {
    if (isSessionMessage(event.data)) {
      listener(event.data);
    }
  };
  current.addEventListener("message", handler);
  return () => current.removeEventListener("message", handler);
}

/** For tests: forget the channel (a new one is opened on next use). */
export function closeChannelForTests(): void {
  channel?.close();
  channel = null;
}
