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
- Import PDF files (up to 32 MiB and 2,000 pages each), rename them, search by title and remove them. PDF.js checks the page count. Encrypted files are unsupported.
- Take a picture or combine 1 to 12 images into one score in selection order. Each image must be at most 20 MiB, 25 megapixels and 8,192 pixels on the long edge. The browser must support its format. Pages use a white background and JPEG compression. A blank staff page is available for practice.
- Create editable setlists, add songs including repeated occurrences, reorder, remove and read continuously across PDFs.
- High-DPI page rendering with one page of lookahead within the current PDF. Jump to a setlist entry or a page, use the turn buttons, or send arrow/PageUp/PageDown keys with a keyboard or pedal. Each score remembers its last page when opened individually.
- Local page notes, freehand pen with undo, and distraction-free stage mode. Export the original PDF, a marked-page PNG, or a separate flattened full-score PDF (up to 80 pages/80 MiB, rasterized to at most 1,800 px on the longest side; text notes are not embedded). No uploading, PDF JavaScript execution, native plug-in or third-party viewer.
- Only static app files are cached for offline use. The library lives in memory in the open tab. Reloading, closing the tab or browser eviction discards unsaved work. Use **Uložit knihovnu** and check the download before leaving. Restore the JSON file to add copies of your PDFs, setlists, notes and ink. The library accepts up to 48 MiB of PDF files and backups up to 80 MiB. Keep the unencrypted backup private.
- Older installations may still have a library in IndexedDB. Users can read those records into the tab, export a backup and explicitly remove the old database. The reader never writes scores there. For libraries above 48 MiB or 1,000 scores, save each part separately. Each part keeps the relative order and repeats of its songs in each setlist. Keep the original database until all parts are verified.

## Limits
Requires a modern browser with Web Workers, Canvas and ES modules. Only migration needs IndexedDB. The web version does not support Android backups, pressure-sensitive drawing or dual-page mode. Page notes stay in the web library. Test the actual iPhone or iPad and pedal before relying on them onstage. All projects on one Pages origin share origin storage. Updates take effect once previous tabs close. There is no automatic cloud sync.

## Dependencies
PDF.js distribution from Mozilla, pinned in package-lock.json (Apache-2.0 plus bundled component licenses); build copies its license and asset licenses alongside the local renderer. Runtime assets come from the locked npm package, not a CDN. Application code follows the repository license.

 
After building, install Python packages `playwright`, `pymupdf`, `pillow` and `reportlab`. Run `python -m playwright install chromium webkit`, then run `python smoke.py` from this folder. Repeat with `WEBKIT=1` for WebKit. Set `CHROMIUM` to use an existing executable. The tests use synthetic PDFs and images. They cannot check physical camera capture or iOS browser controls.
