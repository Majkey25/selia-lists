import test from "node:test";
import assert from "node:assert/strict";
import { createImagePDF, photoSize, photosToPDF } from "./photos.mjs";

test("photo scaling preserves small pages and limits a full batch", () => {
  assert.deepEqual(photoSize(480, 640, 1), [480, 640]);
  assert.deepEqual(photoSize(8192, 1, 1), [3600, 1]);
  assert.deepEqual(photoSize(4000, 3000, 1), [2828, 2121]);
  assert.deepEqual(photoSize(3000, 4000, 12), [1061, 1414]);
  assert.throws(() => photoSize(0, 100, 1));
  assert.throws(() => photoSize(8193, 100, 1));
  assert.throws(() => photoSize(5001, 5000, 1));
});

test("invalid batches fail before decoding the first photo", async () => {
  const first = new File(["x"], "first.heic", { type: "image/heic" });
  await assert.rejects(photosToPDF([]), /1 až 12/);
  await assert.rejects(photosToPDF(Array(13).fill(first)), /1 až 12/);
  await assert.rejects(photosToPDF([first, new File([], "x.jpg")]), /20 MiB/);
  await assert.rejects(photosToPDF([first, { size: 20 * 1024 ** 2 + 1 }]), /20 MiB/);
  const svg = new File(["x"], "x.jpg", { type: "image/svg+xml" });
  await assert.rejects(photosToPDF([first, svg]), /JPEG/);
});

// Binary placeholders exercise PDF offsets independently of the browser encoder.
const canvas = {
  width: 40,
  height: 80,
  toBlob(done, type, quality) {
    assert.equal(type, "image/jpeg");
    assert.equal(quality, 0.93);
    done(new Blob([Uint8Array.of(255, 216, 0, 255, 217)], { type }));
  },
};

test("the image PDF retains page order and binary cross-reference offsets", async () => {
  const pdf = createImagePDF(2);
  await pdf.append(canvas, 421, 842);
  assert.throws(() => pdf.finish(), /Neúplné/);
  await pdf.append({ ...canvas, width: 80, height: 40 }, 842, 421);
  const blob = pdf.finish();
  assert.equal(blob.type, "application/pdf");
  const raw = Buffer.from(await blob.arrayBuffer()).toString("latin1");
  assert.match(raw, /\/Kids \[3 0 R 6 0 R\]/);
  assert.match(raw, /421\.000 842\.000\].*?842\.000 421\.000\]/s);
  assert.equal(raw.split("/Length 5 >>\nstream\n\xff\xd8\0\xff\xd9").length, 3);
  const start = Number(raw.match(/startxref\n(\d+)\n%%EOF/)[1]);
  const lines = raw.slice(start).split("\n");
  assert.deepEqual(lines.slice(0, 2), ["xref", "0 9"]);
  for (let i = 1; i <= 8; i++) {
    const offset = Number(lines[i + 2].slice(0, 10));
    assert.ok(raw.startsWith(i + " 0 obj\n", offset));
  }
});

test("a failed JPEG encoder or exceeded output budget stops the export", async () => {
  const pdf = createImagePDF(1, 300);
  const failed = { ...canvas, toBlob: (done) => done(null) };
  await assert.rejects(pdf.append(failed, 40, 80), /Nelze uložit/);
  await assert.rejects(pdf.append(canvas, 40, 80), /MiB/);
});
