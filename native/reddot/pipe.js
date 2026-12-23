// NEW FILE (Trawl project, 2026-12-23). RedDot's second way for a recording's pieces goes through a
// frame of the extension's own, which an app has not got. The port carries them, as it does in any
// browser where that frame can't load.
export class Pipe {
  open() {}
  send() {
    return false;
  }
  takeBack() {
    return [];
  }
  close() {}
}
