import { expect, test } from "vitest";
import { join, shift } from "./photo";

const d = (start: number, end: number) => ({ start, end, other: "x" });

test("改过文字以后，疑点跟着挪", () => {
  expect(shift("天色已经暗了", "那天天色已经暗了", [d(2, 3)])).toEqual([d(4, 5)]);
  expect(shift("天色已经暗了", "天色已经暗了下来", [d(2, 3)])).toEqual([d(2, 3)]);
  expect(shift("天色已经暗了", "天色己经暗了", [d(2, 3), d(5, 6)])).toEqual([d(5, 6)]);
});

test("在缺字的地方补了字，就算看过了", () => {
  expect(shift("第一行第三行", "第一行第二行第三行", [d(3, 3)])).toEqual([]);
  expect(shift("河船", "河上船", [d(1, 1)])).toEqual([]);
});

test("几页接起来，句子没写完不另起一段", () => {
  expect(join(["他说要把船", "修好。", "", "后来下水了。"])).toBe("他说要把船修好。\n后来下水了。");
});
