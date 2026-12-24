# Selia Lists · Web
An independent Czech-language, local-first PWA for scores and setlists. It does not change or use the Android app, its database, its CI, releases, or its signing configuration.

## Build and run
Use Node 24 and npm. From this repository's `web/` directory:
```sh
npm ci --ignore-scripts
npm test
npm run build
python3 -m http.server 8000 --directory dist
```
Open http://localhost:8000. For a phone, serve **all of dist/** over HTTPS (any subdirectory, using a trailing slash). No external scripts, fonts, trackers or runtime API. The existing Pages pipeline keeps the original website and serves this app at [its own path](https://majkey25.github.io/selia-lists/app/). The worker is scoped to that path; paths are not separate security origins. Use a dedicated origin for stronger storage isolation in independent hosting. In Safari use Share → Add to Home Screen → Open as Web App. Wait for **Připraveno offline** before disconnecting. Offline installation downloads the local PDF renderer, character maps and codecs.
 
## Supported
- Multi-file PDF import (up to 32 MiB/2,000 pages each), parsing with PDF.js before storing the original file in IndexedDB. Password-protected PDFs are not supported. Search and remove scores.
- Create editable setlists, add songs including repeated occurrences, reorder, remove and read continuously across PDFs.
- High-DPI page rendering; previous/next buttons, numeric page jump, keyboard/pedals sending arrow/PageUp/PageDown keys. Each score remembers its last page when opened individually.
- Local page notes, freehand pen with undo, and distraction-free stage mode. Export the original PDF, a marked-page PNG, or a separate flattened full-score PDF (up to 80 pages/80 MiB, rasterized to at most 1,800 px on the longest side; text notes are not embedded). No uploading, PDF JavaScript execution, native plug-in or third-party viewer.
- Offline app shell after successful service worker initialization. Browser storage may be cleared or evicted. Export a local web JSON backup containing PDFs, setlists, notes and ink. Restore validates it and adds new copies without replacing existing material. Limit: 48 MiB of source PDFs, 80 MiB backup file. Keep backups privately; they contain your documents without encryption.

## Limits
Requires a modern browser with Web Workers, Canvas, IndexedDB and ES modules. This version does not yet include Android backup interchange, pressure-sensitive drawing, dual-page mode or a hardware-tested pedal profile. Page notes stay in the local web library; exporting an original does not embed notes. Test the actual iPhone/iPad and pedal before relying on them onstage. An HTTPS origin is the technical boundary; other apps on the same origin have access to origin storage. Updates take effect once previous tabs close. No automatic cloud sync or migration from Android.

## Dependencies
PDF.js distribution from Mozilla, pinned in package-lock.json (Apache-2.0 plus bundled component licenses); build copies its license and asset licenses alongside the local renderer. Runtime assets come from the locked npm package, not a CDN. Application code follows the repository license.

 
Optional browser smoke test after building: install Python packages `playwright`, `pymupdf` and `reportlab`, install a Playwright Chromium with `python -m playwright install chromium`, then run `python smoke.py` from this folder. Alternatively set `CHROMIUM` to an existing executable. Only synthetic PDF text is used. This does not substitute for testing on physical Apple devices.
