import test from "node:test";
import assert from "node:assert/strict";
import { turn, move, pdfName } from "./core.mjs";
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
