import { createTheme } from "@mantine/core";

/**
 * Mantine's default theme on purpose: its CSS variables then come from the static styles.css, with no runtime
 * <style> tag (see App). Changing colours here would need a static CSS file with the new variables.
 */
export const theme = createTheme({});
