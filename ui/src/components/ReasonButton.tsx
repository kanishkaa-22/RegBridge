import { useId } from "react";
import { Button, Tooltip, VisuallyHidden, type ButtonProps } from "@mantine/core";

/**
 * A button that may be not allowed here, and then says why. A truly disabled button can't take keyboard focus or a
 * tap, so its reason would reach mouse users only: when not allowed, this one stays focusable but is marked
 * aria-disabled (styled as disabled, clicks ignored), shows the reason on hover, keyboard focus and tap, and gives it
 * to screen readers as the button's description. The server refuses the action anyway.
 */
export function ReasonButton({ reason, onClick, children, ...props }: ButtonProps & {
  /** Why the action is not allowed here, or null when it is. */
  reason: string | null;
  onClick: () => void;
  children: React.ReactNode;
}) {
  const id = useId();
  if (reason === null) {
    return <Button {...props} onClick={onClick}>{children}</Button>;
  }
  return (
    <>
      <Tooltip label={reason} multiline w={280} events={{ hover: true, focus: true, touch: true }}>
        <Button {...props} data-disabled aria-disabled="true" aria-describedby={id}
          onClick={(event) => event.preventDefault()}>
          {children}
        </Button>
      </Tooltip>
      <VisuallyHidden id={id}>{reason}</VisuallyHidden>
    </>
  );
}
