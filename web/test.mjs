import test from "node:test";
import assert from "node:assert/strict";
import { turn, move, pdfName, canAddSet, canAddTrack } from "./core.mjs";
import { legacyParts } from "./legacy.mjs";

test("editing cannot exceed the limits used by backup restore", () => {
  for (const [canAdd, limit] of [[canAddSet, 5000], [canAddTrack, 10000]]) {
    const items = Array(limit - 1).fill("score");
    assert.ok(canAdd(items));
    items.push("score");
    assert.equal(canAdd(JSON.parse(JSON.stringify(items))), false);
  }
});

test("legacy scores stay accessible above the backup limit, including repeats and notes", () => {
  const scores = [{ id: "a", notes: { 1: "quiet" } }, { id: "b" }, { id: "c" }];
  const blobs = new Map(scores.map(({ id }) => [id, { size: (id === "c" ? 23 : 25) * 1024 * 1024 }]));
  const sets = [{ name: "Set", items: ["b", "a", "c", "b", "a"] }, { name: "Empty", items: [] }];
  const parts = legacyParts(scores, sets, blobs);
  assert.equal(parts.length, 2);
  assert.deepEqual(parts.flatMap((p) => p.scores), scores);
  assert.deepEqual(parts[0].sets.map(s => s.items), [["a", "a"], []]);
  assert.deepEqual(parts[1].sets[0].items, ["b", "c", "b"]);
  assert.equal(sets[0].items.length, 5);
  assert.equal(parts[0].scores[0].notes[1], "quiet");
});
const a = ["A", "B", "A"],
  c = new Map([
    ["A", 3],
    ["B", 2],
  ]);
test("within score, boundaries, and ordered repeats", () => {
  assert.deepEqual(turn(a, c, 0, 1, 1), { index: 0, page: 2 });
  assert.deepEqual(turn(a, c, 0, 3, 1), { index: 1, page: 1 });
  assert.deepEqual(turn(a, c, 2, 1, -1), { index: 1, page: 2 });
  assert.equal(turn(a, c, 0, 1, -1), null);
  assert.equal(turn(a, c, 2, 3, 1), null);
});
test("invalid inputs", () => {
  assert.equal(turn(a, c, -1, 1, 1), null);
  assert.equal(turn(a, c, 0, 4, 1), null);
  assert.equal(turn(a, c, 0, 2, 3), null);
  assert.equal(turn(["C"], c, 0, 1, 1), null);
});
test("non-destructive reordering", () => {
  assert.deepEqual(move(a, 0, 1), ["B", "A", "A"]);
  assert.deepEqual(move(a, 0, -1), a);
  assert.deepEqual(a, ["A", "B", "A"]);
});
test("filenames are labels, not markup", () => {
  assert.equal(pdfName(" Opening.PDF"), "Opening");
  assert.equal(pdfName(".pdf"), "Bez názvu");
  assert.equal(pdfName("<b>x</b>.pdf"), "<b>x</b>");
});
