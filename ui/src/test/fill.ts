import type userEvent from "@testing-library/user-event";

/**
 * Puts a whole text into a field in one input event (click, then paste). Typing key by key re-renders the field on
 * every key (an auto-growing textarea, a search box that updates the address and refetches): under a busy machine
 * that took several tests past their 20 s limit. The value that reaches the form is the same, spaces included.
 */
export async function fill(user: ReturnType<typeof userEvent.setup>, field: HTMLElement, text: string) {
  await user.click(field);
  await user.paste(text);
}
