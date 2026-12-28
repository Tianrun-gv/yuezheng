<script setup lang="ts">
import { ElDialog, ElInput } from "element-plus";
import { computed, nextTick, reactive, ref, watch } from "vue";
import { api, session } from "../api";
import { sure, useAct } from "../ask";
import { join, shift, toJpeg } from "../photo";
import type { Doubt, Photo } from "../types";

/** 拍照转文字：左边照片，右边识别结果，人校对完才放进作文。path 是照片接口，写的是谁由它决定。 */
const props = defineProps<{ path: string; filled?: boolean; teacher?: boolean }>();
const open = defineModel<boolean>({ required: true });
const emit = defineEmits<{ done: [title: string, text: string] }>();
interface Page { id: number; text: string; doubts: Doubt[] }
const { busy, act } = useAct();
const pages = ref<Page[]>([]), at = ref(0), title = ref(""), left = ref(0), big = ref(false), shown = ref(0);
const pick = ref<HTMLInputElement>(), area = ref<HTMLTextAreaElement>();
const cur = computed(() => pages.value[at.value]);
const rest = computed(() => pages.value.reduce((n, p) => n + p.doubts.length, 0));

watch(() => [open.value, props.path], () => {
  if (!open.value) return;
  Object.assign(state, { edited: false });
  pages.value = []; at.value = 0; title.value = "";
  act(async () => { (await api<Photo[]>(props.path)).forEach(take); at.value = 0; });
}, { immediate: true });
const state = reactive({ edited: false });

function take(p: Photo) {
  pages.value.push({ id: p.id, text: p.found.text, doubts: p.found.doubts });
  at.value = pages.value.length - 1;
  if (!title.value) title.value = p.found.title;
}
async function send(files: Blob[]) {
  await act(async () => {
    left.value = files.length;
    try {
      for (const f of files) { take(await api<Photo>(props.path, { image: await toJpeg(f) })); left.value--; }
    } finally { left.value = 0; }
  });
}
function chosen(e: Event) {
  const input = e.target as HTMLInputElement, files = Array.from(input.files ?? []);
  input.value = "";
  if (files.length) send(files);
}

async function sample() {
  await act(async () => {
    const b = await (await fetch("sample-handwriting.jpg")).blob();
    const image = await new Promise<string>(ok => { const r = new FileReader(); r.onload = () => ok((r.result as string).replace(/^data:[^;]*/, "data:image/jpeg")); r.readAsDataURL(b); });
    left.value = 1;
    try { take(await api<Photo>(props.path, { image })); } finally { left.value = 0; }
  });
}
async function drop() {
  if (!await sure("删掉这一页的照片和识别出来的文字？", "删除")) return;
  await act(async () => {
    await api(`${props.path}/${cur.value.id}`, undefined, "DELETE");
    pages.value.splice(at.value, 1);
    at.value = Math.max(0, at.value - 1);
  });
}
/** 照片横着拍的，转正以后重新识别。 */
async function turn() {
  const k = at.value, old = cur.value;
  await act(async () => {
    left.value = 1;
    try {
      const image = await toJpeg(await (await fetch(`/api/photos/${old.id}`)).blob(), 1);
      const p = await api<Photo>(props.path, { image, replace: old.id });
      pages.value[k] = { id: p.id, text: p.found.text, doubts: p.found.doubts };
      shown.value++;
      if (k === 0 && !title.value) title.value = p.found.title;
    } finally { left.value = 0; }
  });
}

function type(e: Event) {
  const p = cur.value, now = (e.target as HTMLTextAreaElement).value;
  p.doubts = shift(p.text, now, p.doubts);
  p.text = now;
  state.edited = true;
}
function go(d: Doubt) {
  area.value?.focus();
  area.value?.setSelectionRange(d.start, d.end);
}
/** 选一种读法；keep 是用现在的。 */
function settle(d: Doubt, keep: boolean) {
  const p = cur.value;
  if (!keep) {
    const by = d.other.length - (d.end - d.start);
    p.text = p.text.slice(0, d.start) + d.other + p.text.slice(d.end);
    p.doubts.forEach(x => { if (x.start >= d.end && x !== d) { x.start += by; x.end += by; } });
  }
  p.doubts = p.doubts.filter(x => x !== d);
  state.edited = true;
}
/** 疑点前后各带几个字，方便在照片上找。 */
const around = (d: Doubt) => [cur.value.text.slice(Math.max(0, d.start - 6), d.start), cur.value.text.slice(d.end, d.end + 5)].map(s => s.replace(/\n/g, " "));
const parts = computed(() => {
  const out: { t: string; on: boolean }[] = [];
  let i = 0;
  for (const d of cur.value?.doubts ?? []) {
    out.push({ t: cur.value.text.slice(i, d.start), on: false }, { t: cur.value.text.slice(d.start, d.end), on: true });
    i = d.end;
  }
  out.push({ t: cur.value?.text.slice(i) ?? "", on: false });
  return out;
});
async function done() {
  if (rest.value && !await sure(`还有 ${rest.value} 处没有核对，先放进作文？`, "放进作文")) return;
  if (props.filled && !await sure("作文里已经有内容了，用识别出来的文字替换？", "替换")) return;
  emit("done", title.value.trim(), join(pages.value.map(p => p.text)));
  open.value = false;
}
async function closing(ok: () => void) {
  if (!state.edited || await sure("校对过的文字还没放进作文，关掉就没有了。照片会留着。", "关掉")) ok();
}
watch(at, () => nextTick(() => { big.value = false; }));
</script>

<template>
  <ElDialog v-model="open" title="拍照转文字" width="1080" top="4vh" :before-close="closing" class="reader">
    <input ref="pick" type="file" accept="image/*" multiple hidden @change="chosen" />
    <div v-if="!pages.length && !left" class="none">
      <p>把手写的作文拍下来，一页一张。拍平、拍亮、字朝上。</p>
      <p class="soft sm">{{ teacher ? "拍之前遮住学生的姓名和学号。照片只有这位学生和本班老师能看。" : "拍之前遮住姓名和学号。照片只有你和老师能看。" }}</p>
      <div class="row"><button class="b go" :disabled="busy" @click="pick?.click()">选照片</button><button v-if="session.demo" class="b" :disabled="busy" @click="sample">用示例照片</button></div>
    </div>
    <template v-else>
      <div class="row tabs">
        <button v-for="(p, i) in pages" :key="p.id" class="b min" :aria-pressed="i === at" @click="at = i">第 {{ i + 1 }} 页</button>
        <button v-if="pages.length < 6" class="b min" :disabled="busy" @click="pick?.click()">再加一页</button>
        <span v-if="left" class="soft sm" role="status">正在识别{{ left > 1 ? `，还有 ${left} 页` : "" }}，一页大约 20 秒</span>
      </div>
      <div v-if="cur" class="two">
        <div class="shot">
          <div class="view" :class="{ big }"><img :src="`/api/photos/${cur.id}?${shown}`" alt="手写稿照片" @click="big = !big" /></div>
          <div class="row"><button class="b min" @click="big = !big">{{ big ? "缩小" : "放大" }}</button><button class="b min" :disabled="busy" @click="turn">转 90 度重读</button><button class="b min" :disabled="busy" @click="drop">删掉这页</button></div>
        </div>
        <div class="text">
          <ElInput v-if="at === 0" v-model="title" placeholder="标题" aria-label="标题" maxlength="60" @input="state.edited = true" />
          <div v-if="cur.doubts.length" class="doubts">
            <p><b>{{ cur.doubts.length }} 处拿不准，请对着照片选</b></p>
            <ul><li v-for="d in cur.doubts" :key="`${d.start}-${d.other}`">
              <button class="ctx" title="在文字里找到这里" @click="go(d)">{{ around(d)[0] }}<mark>{{ cur.text.slice(d.start, d.end) || "＿" }}</mark>{{ around(d)[1] }}</button>
              <span class="row"><button class="b min" @click="settle(d, true)">{{ cur.text.slice(d.start, d.end) || "没有字" }}</button><button class="b min" @click="settle(d, false)">{{ d.other || "没有字" }}</button></span>
            </li></ul>
          </div>
          <p class="soft sm">没标出来的地方也可能读错，请从头对一遍。纸上写错的字照样留着，不要改。</p>
          <div class="grow"><div aria-hidden="true"><template v-for="(x, i) in parts" :key="i"><mark v-if="x.on">{{ x.t }}</mark><template v-else>{{ x.t }}</template></template>{{ " " }}</div><textarea ref="area" :value="cur.text" aria-label="识别出来的文字" spellcheck="false" @input="type" /></div>
        </div>
      </div>
    </template>
    <template v-if="pages.length" #footer><div class="row foot"><span class="soft sm">照片会和作文一起交，不要的页请先删掉{{ rest ? `。还有 ${rest} 处没核对` : "" }}</span><button class="b go" :disabled="busy" @click="done">放进作文</button></div></template>
  </ElDialog>
</template>

<style scoped>
.none { display: grid; gap: 12px; justify-items: center; text-align: center; padding: 40px 16px 50px; }
.tabs { margin-bottom: 14px; } .tabs [aria-pressed=true] { background: var(--pale); font-weight: 700; }
.two { grid-template-columns: minmax(0, 1fr) minmax(0, 1fr); height: 66vh; }
.shot { display: grid; grid-template-rows: minmax(0, 1fr) auto; gap: 10px; min-height: 0; }
.view { overflow: auto; border-radius: 10px; background: var(--bg); } .view img { width: 100%; display: block; cursor: zoom-in; } .view.big img { width: 220%; max-width: none; cursor: zoom-out; }
.text { overflow: auto; display: grid; gap: 12px; align-content: start; padding-right: 4px; }
.doubts { background: var(--redbg); border-radius: 12px; padding: 12px 14px; display: grid; gap: 6px; }
.doubts ul { max-height: 30vh; overflow: auto; } .doubts li { display: flex; justify-content: space-between; align-items: center; gap: 8px; flex-wrap: wrap; padding: 5px 0; border-top: 1px solid #f0d5ce; }
.doubts .row { gap: 6px; } .doubts .b { font-size: 17px; }
.ctx { font: 16px/1.5 var(--kai); padding: 0; text-align: left; }
mark { background: #f8cfc4; color: var(--red); border-radius: 3px; }
/* 底下一层只负责标颜色，字和上面的输入框一模一样 */
.grow { display: grid; border: 1px solid #a9bfbc; border-radius: 8px; } .grow > * { grid-area: 1 / 1; font: 18px/1.8 var(--kai); padding: 10px 12px; margin: 0; border: 0; white-space: pre-wrap; overflow-wrap: anywhere; word-break: normal; letter-spacing: 0; }
.grow > div { color: transparent; min-height: 200px; } .grow mark { color: transparent; }
.grow textarea { resize: none; background: none; color: var(--ink); overflow: hidden; width: 100%; height: 100%; }
.foot { justify-content: flex-end; }
@media (max-width: 640px) { .two { height: auto; grid-template-columns: 1fr; } .view { max-height: 46vh; } }
</style>
