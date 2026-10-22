import { useCallback, useEffect, useRef } from "react";

/**
 * Counts how long this page has been visible since it was opened: the timer pauses while the tab is hidden (another
 * tab, a minimised window) and resumes when it is shown again (Page Visibility API). Used to report how long a
 * reviewer looked at a mapping before deciding it. Measured in the browser, so indicative, not tamper-proof.
 */
export class VisibleTimer {
  private visibleMs = 0;
  private since: number | null;

  constructor(private readonly now: () => number, visible: boolean) {
    this.since = visible ? now() : null;
  }

  /** The page became visible or hidden. */
  visibilityChanged(visible: boolean): void {
    if (visible && this.since === null) {
      this.since = this.now();
    } else if (!visible && this.since !== null) {
      this.visibleMs += this.now() - this.since;
      this.since = null;
    }
  }

  /** Whole visible seconds so far. */
  seconds(): number {
    const running = this.since === null ? 0 : this.now() - this.since;
    return Math.round((this.visibleMs + running) / 1000);
  }
}

/** A VisibleTimer that starts when the component mounts; returns a function reading its seconds. */
export function useVisibleSeconds(): () => number {
  const timer = useRef<VisibleTimer | null>(null);
  useEffect(() => {
    timer.current = new VisibleTimer(() => performance.now(), document.visibilityState === "visible");
    const onChange = () => timer.current?.visibilityChanged(document.visibilityState === "visible");
    document.addEventListener("visibilitychange", onChange);
    return () => document.removeEventListener("visibilitychange", onChange);
  }, []);
  return useCallback(() => timer.current?.seconds() ?? 0, []);
}
