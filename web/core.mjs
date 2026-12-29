export const MAX_PDF = 32 * 1024 * 1024;
export const MAX_LIBRARY = 48 * 1024 * 1024;
export const MAX_BACKUP = 80 * 1024 * 1024;
export const MAX_SCORES = 1000;
export const MAX_SETS = 5000;
export const MAX_TRACKS = 10000;

export async function libraryBackup(docs, files, sets, encode, limit = MAX_BACKUP) {
  const parts = [];
  let bytes = 0;
  function write(text) {
    const part = new Blob([text]);
    bytes += part.size;
    if (bytes > limit) throw Error("size");
    parts.push(part);
  }
  write('{"format":"selia-lists-web-1","scores":[');
  // Only the last base64 chunk may be padded. Each full chunk encodes to 1 MiB.
  const chunkSize = 3 * 256 * 1024;
  for (const [index, doc] of docs.entries()) {
    const pdf = files.get(doc.id);
    write((index ? "," : "") + JSON.stringify(doc).slice(0, -1) + ',"pdf":"');
    for (let offset = 0; offset < pdf.size; offset += chunkSize) {
      write(await encode(pdf.slice(offset, offset + chunkSize)));
    }
    write('"}');
  }
  write('],"sets":[');
  for (const [index, set] of sets.entries()) {
    write((index ? "," : "") + JSON.stringify(set));
  }
  write("]}");
  return new Blob(parts, { type: "application/json" });
}

export function canAddSet(sets) {
  return sets.length < MAX_SETS;
}

export function canAddTrack(items) {
  return items.length < MAX_TRACKS;
}
export function turn(order, counts, index, page, delta) {
  if (
    ![-1, 1].includes(delta) ||
    !Number.isInteger(index) ||
    index < 0 ||
    index >= order.length
  )
    return null;
  const n = counts.get(order[index]);
  if (
    !Number.isInteger(n) ||
    n < 1 ||
    !Number.isInteger(page) ||
    page < 1 ||
    page > n
  )
    return null;
  const p = page + delta;
  if (p > 0 && p <= n) return { index, page: p };
  const i = index + delta;
  if (i < 0 || i >= order.length || !counts.get(order[i])) return null;
  return { index: i, page: delta === 1 ? 1 : counts.get(order[i]) };
}
export function move(items, index, delta) {
  const dest = index + delta;
  if (
    !Number.isInteger(index) ||
    index < 0 ||
    index >= items.length ||
    dest < 0 ||
    dest >= items.length ||
    ![-1, 1].includes(delta)
  )
    return [...items];
  const copy = [...items];
  [copy[index], copy[dest]] = [copy[dest], copy[index]];
  return copy;
}
export function pdfName(name) {
  return (
    String(name)
      .replace(/\.pdf$/i, "")
      .trim()
      .slice(0, 160) || "Bez názvu"
  );
}
