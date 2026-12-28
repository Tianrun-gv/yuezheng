import { expect, test } from "vitest";
import { chars, diff, find, layout } from "./text";

test("稿纸按 20 格补满，段首空两格，位置对得上原文", () => {
  const text = "　　第一段。\n\n𠮷第二段。";
  const rows = layout("雨", text);
  expect(rows.every(r => r.length % 20 === 0)).toBe(true);
  expect(rows).toHaveLength(3);
  expect(rows[1].slice(0, 3).map(x => x.c)).toEqual(["", "", "第"]);
  for (const c of rows.flat()) if (c.i >= 0) expect(chars(text)[c.i]).toBe(c.c);
});

test("找引文的位置按字数算", () => {
  expect(find("𠮷字很少见", "很少")).toEqual({ text: "很少", start: 2, end: 4 });
  expect(find("没有", "别的")).toBeNull();
});

test("比较两版能还原两边的原文", () => {
  const a = "她从不看钟。太阳出来了。\n我蹲在田埂上看。最后一句。", b = "她从来不看钟。\n我蹲在田埂上看。多了一句新的。最后一句。";
  const d = diff(a, b);
  expect(d.filter(p => p.kind !== "add").map(p => p.text).join("")).toBe(a);
  expect(d.filter(p => p.kind !== "del").map(p => p.text).join("")).toBe(b);
  expect(d.some(p => p.kind === "add" && p.text === "来")).toBe(true);
  expect(diff(a, a)).toEqual([{ kind: "same", text: a }]);
});
