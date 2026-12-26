export const MAX_PDF = 32 * 1024 * 1024;
export const MAX_LIBRARY = 48 * 1024 * 1024;
export const MAX_SCORES = 1000;
export const MAX_SETS = 5000;
export const MAX_TRACKS = 10000;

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
