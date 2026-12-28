import type { Quote } from "./types";

export interface Mark { start: number; end: number; kind: string }

/** 位置都按字数算（和后端一致），生僻字也只算一个。 */
export const chars = (s: string) => Array.from(s);

/** 只有原句、没有位置的引文，在作文里找出位置。 */
export function find(text: string, quote: string): Quote | null {
  const at = quote ? text.indexOf(quote) : -1;
  if (at < 0) return null;
  const start = chars(text.slice(0, at)).length;
  return { text: quote, start, end: start + chars(quote).length };
}

export interface Cell { c: string; i: number }

/** 按稿纸排：标题居中，每段空两格。 */
export function layout(title: string, text: string, cols = 20): Cell[][] {
  const blank = (n: number): Cell[] => Array.from({ length: n }, () => ({ c: "", i: -1 }));
  const rows: Cell[][] = [];
  const t = chars(title);
  if (t.length) rows.push([...blank(t.length < cols - 3 ? Math.floor((cols - t.length) / 2) : 2), ...t.map(c => ({ c, i: -1 }))]);
  let i = 0;
  for (const p of text.split("\n")) {
    const body = chars(p).map((c, k) => ({ c, i: i + k }));
    i += body.length + 1;
    while (body.length && /\s/.test(body[0].c)) body.shift();
    if (body.length) rows.push([...blank(2), ...body]);
  }
  return rows.map(r => [...r, ...blank((cols - (r.length % cols)) % cols)]);
}

export interface Piece { kind: "same" | "add" | "del"; text: string }

/** 比较两版。先按句对，只在改过的地方逐字比，长文也不会卡。 */
export function diff(a: string, b: string): Piece[] {
  const cut = (s: string) => s.match(/[^。！？\n]*[。！？\n]+["”’」』）]*|[^。！？\n]+/g) ?? [];
  const out: Piece[] = [];
  const push = (kind: Piece["kind"], text: string) => {
    if (!text) return;
    if (out.length && out[out.length - 1].kind === kind) out[out.length - 1].text += text;
    else out.push({ kind, text });
  };
  let del: string[] = [], add: string[] = [];
  const flush = () => {
    const x = chars(del.join("")), y = chars(add.join(""));
    if (x.length && y.length && x.length * y.length < 400000) {
      const fine = lcs(x, y);
      const same = fine.filter(p => p.kind === "same").length;
      if (same * 2 >= Math.min(x.length, y.length)) fine.forEach(p => push(p.kind, p.text));
      else { push("del", x.join("")); push("add", y.join("")); }
    } else { push("del", x.join("")); push("add", y.join("")); }
    del = []; add = [];
  };
  for (const p of lcs(cut(a), cut(b))) {
    if (p.kind === "same") { flush(); push("same", p.text); }
    else (p.kind === "del" ? del : add).push(p.text);
  }
  flush();
  return out;
}

function lcs(a: string[], b: string[]): Piece[] {
  const w = b.length + 1, t = new Uint16Array((a.length + 1) * w);
  for (let i = a.length - 1; i >= 0; i--)
    for (let j = b.length - 1; j >= 0; j--)
      t[i * w + j] = a[i] === b[j] ? t[(i + 1) * w + j + 1] + 1 : Math.max(t[(i + 1) * w + j], t[i * w + j + 1]);
  const out: Piece[] = [];
  let i = 0, j = 0;
  while (i < a.length || j < b.length) {
    if (i < a.length && j < b.length && a[i] === b[j]) { out.push({ kind: "same", text: a[i++] }); j++; }
    else if (j >= b.length || (i < a.length && t[(i + 1) * w + j] >= t[i * w + j + 1])) out.push({ kind: "del", text: a[i++] });
    else out.push({ kind: "add", text: b[j++] });
  }
  return out;
}

export const when = (s: string | null | undefined) => {
  if (!s) return "";
  const d = new Date(s);
  return `${d.getMonth() + 1} 月 ${d.getDate()} 日 ${String(d.getHours()).padStart(2, "0")}:${String(d.getMinutes()).padStart(2, "0")}`;
};

export const day = (s: string) => {
  const d = new Date(s);
  return `${d.getMonth() + 1} 月 ${d.getDate()} 日`;
};

export const DIMS = ["内容", "表达", "发展等级"];
export const GRADES = ["一等", "二等", "三等", "四等"];
/** 和 grader/rules.py 里的分档一致。 */
export const gradeOf = (score: number) => GRADES[score >= 16 ? 0 : score >= 11 ? 1 : score >= 6 ? 2 : 3];
/** 排好序的数里中间那个；人数是双数时取中间两个的平均。 */
export const median = (sorted: number[]) => {
  const i = sorted.length >> 1;
  return sorted.length % 2 ? sorted[i] : (sorted[i - 1] + sorted[i]) / 2;
};
