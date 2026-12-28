import type { Doubt } from "./types";

/** 转成 JPEG 再上传：缩到识别够用的大小，也去掉照片里带的拍摄地点。turn 是顺时针转几个 90 度。 */
export async function toJpeg(file: Blob, turn = 0): Promise<string> {
  let img: ImageBitmap;
  try {
    img = await createImageBitmap(file);
  } catch {
    throw new Error("这个文件打不开，请换成 JPG 或 PNG 照片");
  }
  const k = Math.min(1, 2400 / Math.max(img.width, img.height)), w = Math.round(img.width * k), h = Math.round(img.height * k);
  const c = document.createElement("canvas"), side = turn % 2 === 1;
  c.width = side ? h : w;
  c.height = side ? w : h;
  const g = c.getContext("2d")!;
  g.fillStyle = "#fff";
  g.fillRect(0, 0, c.width, c.height);
  g.translate(c.width / 2, c.height / 2);
  g.rotate(turn * Math.PI / 2);
  g.drawImage(img, -w / 2, -h / 2, w, h);
  img.close();
  for (const q of [0.88, 0.7, 0.5]) {
    const url = c.toDataURL("image/jpeg", q);
    if (url.length < 3.9e6) return url;
  }
  throw new Error("照片太大了，请离近一点只拍一页");
}

/** 改过文字以后，后面的疑点跟着挪，改到的疑点就算看过了。位置按字符串下标。 */
export function shift(before: string, after: string, doubts: Doubt[]): Doubt[] {
  let a = 0;
  while (a < before.length && a < after.length && before[a] === after[a]) a++;
  let z = 0;
  while (z < before.length - a && z < after.length - a && before[before.length - 1 - z] === after[after.length - 1 - z]) z++;
  const end = before.length - z, by = after.length - before.length;
  let low = a;  // 补的字和旁边重复时，从哪里补起说不准，往前多看几个字
  if (a === end) while (low > 0 && after[low - 1] === after[low - 1 + by]) low--;
  return doubts.flatMap(d => {
    if (a === end && d.start === d.end && d.start >= low && d.start <= a) return [];
    return d.end <= a ? [d] : d.start >= end ? [{ ...d, start: d.start + by, end: d.end + by }] : [];
  });
}

/** 几页接起来。上一页没写完一句，就直接接着。 */
export const join = (pages: string[]) => pages.map(p => p.trim()).filter(Boolean).reduce((all, p) => all + (all && /[。！？…”"’』」）)：:]$/.test(all) ? "\n" : "") + p, "");
