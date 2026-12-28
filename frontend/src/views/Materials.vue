<script setup lang="ts">
import { ElCheckbox, ElDialog, ElInput, ElOption, ElSelect } from "element-plus";
import { computed, onMounted, reactive, ref } from "vue";
import { api } from "../api";
import { sure, useAct } from "../ask";
import type { Materials, NewsRow, TextRow } from "../types";

const { busy, act } = useAct(), m = ref<Materials>(), tab = ref<"news" | "texts">("news"), picked = reactive<Record<number, string[]>>({});
const book = ref(""), word = ref("");
const waiting = computed(() => m.value?.news.filter(n => n.status === "pending") ?? []);
const used = computed(() => m.value?.news.filter(n => n.status === "used") ?? []);
const texts = computed(() => m.value?.texts.filter(t => (!book.value || t.book === book.value) && (!word.value || [t.title, t.author, t.about, ...t.themes].some(x => x.includes(word.value.trim())))) ?? []);
async function load() {
  m.value = await api<Materials>("/teacher/materials");
  for (const n of m.value.news) picked[n.id] ??= [...n.themes];
}
onMounted(() => act(load));

const fetching = ref(false), got = ref("");
async function fetchNews() {
  fetching.value = true;
  await act(async () => { const { count } = await api<{ count: number }>("/teacher/materials/news/fetch", {}); await load(); got.value = count ? `新取到 ${count} 条` : "没有更新的新闻"; });
  fetching.value = false;
}
const judge = (n: NewsRow, status: string, done: string) => act(async () => { await api(`/teacher/materials/news/${n.id}`, { status, themes: picked[n.id] }, "PUT"); await load(); }, done);
const setBook = (id: number, b: string) => act(async () => { await api(`/teacher/clazzes/${id}/book`, { book: b }, "PUT"); await load(); }, "改好了");
async function all(on: boolean) {
  const n = texts.value.length;
  if (on && !await sure(`${book.value}共 ${n} 篇，线索是 AI 起草的。确定已经看过，都启用？`, "都启用")) return;
  await act(async () => { await api("/teacher/materials/books", { book: book.value, on }); await load(); }, on ? "都启用了" : "都停用了");
}

const open = ref(false), id = ref<number | null>(null), f = reactive({ title: "", author: "", book: "", themes: [] as string[], about: "", enabled: true });
function edit(t?: TextRow) {
  id.value = t?.id ?? null;
  Object.assign(f, t ? { title: t.title, author: t.author, book: t.book, themes: [...t.themes], about: t.about, enabled: t.enabled } : { title: "", author: "", book: book.value, themes: [], about: "", enabled: true });
  open.value = true;
}
async function save() {
  if (await act(async () => { await api("/teacher/materials/texts" + (id.value ? `/${id.value}` : ""), f, id.value ? "PUT" : "POST"); await load(); }, "保存好了")) open.value = false;
}
</script>

<template>
  <div v-if="m" class="pg">
    <div class="hd"><div><h1>素材</h1><p class="soft">学生没思路时，AI 只能从这里给线索。</p></div>
      <div class="seg" role="group" aria-label="素材类别"><button :aria-pressed="tab === 'news'" @click="tab = 'news'">新闻</button><button :aria-pressed="tab === 'texts'" @click="tab = 'texts'">课文</button></div>
    </div>

    <template v-if="tab === 'news'">
      <section class="card">
        <div class="top"><div><h2>等你审核</h2><p class="soft sm">标题来自中国新闻网，点开可以看原文。选好主题再给学生用。</p></div><div class="row"><span class="soft sm" role="status">{{ got }}</span><button class="b" :disabled="busy" @click="fetchNews">{{ fetching ? "正在取" : "取最新新闻" }}</button></div></div>
        <p v-if="!waiting.length" class="empty">没有等审核的新闻。</p>
        <ul v-else class="long"><li v-for="n in waiting" :key="n.id">
          <div><a :href="n.url" target="_blank" rel="noopener noreferrer">{{ n.title }}</a><span class="soft sm">{{ n.date }}</span></div>
          <ElSelect v-model="picked[n.id]" multiple :multiple-limit="4" placeholder="主题" :aria-label="`${n.title}的主题`"><ElOption v-for="t in m.themes" :key="t" :value="t" :label="t" /></ElSelect>
          <div class="row"><button class="b min go" :disabled="busy || !picked[n.id]?.length" @click="judge(n, 'used', '学生可以用了')">可以用</button><button class="b min" :disabled="busy" @click="judge(n, 'no', '不用这条')">不用</button></div>
        </li></ul>
      </section>
      <section class="card">
        <div class="top"><h2>学生可用，{{ used.length }} 条</h2></div>
        <p v-if="!used.length" class="empty">还没有。</p>
        <ul v-else><li v-for="n in used" :key="n.id"><div><a :href="n.url" target="_blank" rel="noopener noreferrer">{{ n.title }}</a><span class="soft sm">{{ n.date }}，{{ n.themes.join("、") }}</span></div><button class="b min" :disabled="busy" @click="judge(n, 'pending', '收回了')">收回</button></li></ul>
      </section>
    </template>

    <template v-else>
      <section v-for="c in m.clazzes" :key="c.id" class="card pad go-to"><div><h2>{{ c.name }}学到哪一册</h2><p class="soft sm">{{ c.set ? "只用这一册和以前的课文。" : "还没有设，现在只用初中和以前的课文。" }}</p></div><ElSelect :model-value="c.book" :aria-label="`${c.name}学到哪一册`" style="width: 170px" @change="(b: string) => setBook(c.id, b)"><ElOption v-for="b in m.books" :key="b" :value="b" :label="b" /></ElSelect></section>
      <section class="card">
        <div class="top"><div><h2>课文线索，{{ texts.length }} 篇</h2><p class="soft sm">只存一句“写了什么”，不存原文。由 AI 起草，你核对后再启用。</p></div><button class="b" @click="edit()">新增课文</button></div>
        <div class="filter"><ElSelect v-model="book" clearable placeholder="全部册次" aria-label="册次"><ElOption v-for="b in m.books" :key="b" :value="b" :label="b" /></ElSelect><ElInput v-model="word" clearable placeholder="找篇名、作者或主题" aria-label="找篇名、作者或主题" /><template v-if="book && !word"><button class="b min" :disabled="busy" @click="all(true)">整册启用</button><button class="b min" :disabled="busy" @click="all(false)">整册停用</button></template></div>
        <ul class="long"><li v-for="t in texts" :key="t.id">
          <div><b>{{ t.title }}<span class="soft sm">　{{ t.author }}</span></b><p>{{ t.about }}</p><span class="soft sm">{{ t.book }}，{{ t.themes.join("、") }}</span></div>
          <span class="sm" :class="t.enabled ? 'green' : 'soft'">{{ t.enabled ? "已启用" : "没启用" }}{{ t.checked_by ? "" : "，未核对" }}</span>
          <button class="b min" :aria-label="`核对${t.title}`" @click="edit(t)">核对</button>
        </li></ul>
        <p v-if="!texts.length" class="empty">没有找到。</p>
      </section>
    </template>

    <ElDialog v-model="open" :title="id ? `《${f.title}》` : '新增课文'" width="460">
      <form class="form" @submit.prevent="save">
        <div v-if="!id" class="two"><label>篇名<ElInput v-model="f.title" maxlength="60" /></label><label>作者<ElInput v-model="f.author" maxlength="40" /></label></div>
        <label>册次<ElSelect v-model="f.book" placeholder="选一册"><ElOption v-for="b in m.books" :key="b" :value="b" :label="b" /></ElSelect></label>
        <label>主题，最多 4 个<ElSelect v-model="f.themes" multiple :multiple-limit="4" placeholder="选主题"><ElOption v-for="t in m.themes" :key="t" :value="t" :label="t" /></ElSelect></label>
        <label>写了什么，不要抄原文<ElInput v-model="f.about" type="textarea" autosize maxlength="100" /></label>
        <ElCheckbox v-model="f.enabled" label="启用" />
        <button class="b go" :disabled="busy || !f.title.trim() || !f.author.trim() || !f.book || !f.themes.length || !f.about.trim()">核对过了，保存</button>
      </form>
    </ElDialog>
  </div>
</template>

<style scoped>
.seg { width: 200px; }
.top { display: flex; justify-content: space-between; align-items: center; gap: 16px; padding: 16px 20px 12px; flex-wrap: wrap; } .top > div:first-child { flex: 1; min-width: 220px; }
li { display: grid; grid-template-columns: minmax(0, 1fr) auto auto; gap: 16px; align-items: center; padding: 12px 20px; border-top: 1px solid var(--line); }
li > div:first-child { display: grid; gap: 1px; } li a { color: inherit; font-weight: 700; } li a:hover { color: var(--green); }
li :deep(.el-select) { width: 170px; }
.long { max-height: 560px; overflow: auto; }
.go-to { display: flex; justify-content: space-between; align-items: center; gap: 16px; flex-wrap: wrap; }
.filter { display: flex; gap: 10px; padding: 0 20px 14px; align-items: center; flex-wrap: wrap; } .filter > .el-select { width: 170px; } .filter > .el-input { width: 200px; }
.green { color: #17655a; } li > span { white-space: nowrap; }
@media (max-width: 640px) { li { grid-template-columns: 1fr; gap: 8px; justify-items: start; } }
</style>
