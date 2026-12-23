// NEW FILE (Trawl project, 2026-12-23). RedDot draws its dock into the page; in Trawl the dock is the
// app's own panel over the page, so the page's side of it has nothing to place.
export class DockHost {
  constructor() {
    this.open = true;
    this.ready = true;
  }
  rect() {
    return { left: 0, top: 0, right: 0, bottom: 0, width: 0, height: 0 };
  }
  destroy() {
    this.open = false;
    this.onClose?.();
  }
  minimise() {}
  restore() {}
}
