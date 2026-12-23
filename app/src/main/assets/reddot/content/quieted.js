// RedDot · Copyright (C) 2026 Niccc2007 · GPL-3.0-only with additional terms (ADDITIONAL-TERMS.md)
// Players RedDot itself muted (Max fills a catch muted). describe.js still
// names them as heard; catcher.js marks them. A module of its own, with no
// page access, so the catcher can be loaded without a page (its unit tests).
export const quietedByUs = new WeakSet();
