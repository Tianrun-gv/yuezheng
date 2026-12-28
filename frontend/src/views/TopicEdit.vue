<script setup lang="ts">
import { ElInput, ElInputNumber, ElOption, ElSelect } from "element-plus";
import { computed, onMounted, reactive, ref } from "vue";
import { useRoute, useRouter } from "vue-router";
import { api } from "../api";
import { useAct } from "../ask";
import { when } from "../text";
import type { Exemplar, Topic } from "../types";

const id = useRoute().params.id as string, fresh = id === "new", router = useRouter(), { busy, act } = useAct();
const t = ref<Topic>(), thinking = ref(false);
const f = reactive({ name: "", source: "", genre: "不限", min_chars: 800, material: "", requirements: "", exemplars: [] as Exemplar[] });
const c = reactive({ core: "", on_topic: "", off_topic: "", limits: "" });
const own = computed(() => fresh || t.value?.own);
async function load() {
  if (fresh) return;
  const x = t.value = await api<Topic>(`/teacher/topics/${id}`);
  for (const k of ["name", "source", "genre", "min_chars", "material", "requirements", "exemplars"] as const) (f as Record<string, unknown>)[k] = structuredClone(x[k]);
  const card = x.card?.card;
  Object.assign(c, { core: card?.core ?? "", on_topic: card?.on_topic.join("\n") ?? "", off_topic: card?.off_topic.join("\n") ?? "", limits: card?.limits.join("\n") ?? "" });
}
onMounted(() => act(load));
async function save() {
  if (fresh) {
    let made = 0;
    if (await act(async () => { made = (await api<{ id: number }>("/teacher/topics", f)).id; }, "录入好了")) router.push(`/teacher/topics/${made}`);
  } else await act(async () => { await api(`/teacher/topics/${id}`, f, "PUT"); await load(); }, "改好了");
}
async function copy() {
  let made = 0;
  if (await act(async () => { made = (await api<{ id: number }>(`/teacher/topics/${id}/copy`, {})).id; }, "已复制，可以改了")) router.push(`/teacher/topics/${made}`);
}
const lines = (s: string) => s.split("\n").map(x => x.trim()).filter(Boolean);
const saveCard = () => act(async () => { await api(`/teacher/topics/${id}/card`, { core: c.core, on_topic: lines(c.on_topic), off_topic: lines(c.off_topic), limits: lines(c.limits) }, "PUT"); await load(); }, "审题卡改好了");
async function analyze() {
  thinking.value = true;
  await act(async () => { await api(`/teacher/topics/${id}/analyze`, {}); await load(); }, "写好了，请你看一遍");
  thinking.value = false;
}
</script>

<template>
  <div v-if="fresh || t" class="pg">
    <div class="hd">
      <h1>{{ fresh ? "录入新题" : t!.name }}</h1>
      <div class="row"><RouterLink class="b" to="/teacher/topics">返回</RouterLink><button v-if="!own" class="b go" :disabled="busy" @click="copy">复制一份来改</button></div>
    </div>

    <form v-if="own" class="card pad form" @submit.prevent="save">
      <div class="two"><label>题目名称<ElInput v-model="f.name" maxlength="40" /></label><label>出处<ElInput v-model="f.source" maxlength="200" placeholder="比如 2023 年全国甲卷" /></label></div>
      <label>作文材料<ElInput v-model="f.material" type="textarea" :autosize="{ minRows: 4 }" maxlength="4000" /></label>
      <label>写作要求<ElInput v-model="f.requirements" type="textarea" :autosize="{ minRows: 2 }" maxlength="2000" /></label>
      <div class="two"><label>文体<ElInput v-model="f.genre" maxlength="40" /></label><div class="field"><span>最低字数</span><ElInputNumber v-model="f.min_chars" :min="400" :max="3000" :step="50" aria-label="最低字数" /></div></div>
      <section class="ex">
        <h2>范文</h2><p class="soft sm">AI 评分时拿来对照档次，学生看不到。</p>
        <fieldset v-for="(e, i) in f.exemplars" :key="i" class="form">
          <div class="two"><label>标题<ElInput v-model="e.title" maxlength="60" /></label><label>档次<ElSelect v-model="e.grade" placeholder="选档次"><ElOption v-for="g in ['一等', '二等', '三等', '四等']" :key="g" :value="g" :label="g" /></ElSelect></label></div>
          <label>正文<ElInput v-model="e.text" type="textarea" :autosize="{ minRows: 4, maxRows: 12 }" maxlength="4000" /></label>
          <div class="two"><label>为什么是这一档<ElInput v-model="e.note" maxlength="500" /></label><label>出处<ElInput v-model="e.source" maxlength="200" /></label></div>
          <button type="button" class="b min" @click="f.exemplars.splice(i, 1)">去掉这篇</button>
        </fieldset>
        <button type="button" class="b" :disabled="f.exemplars.length >= 8" @click="f.exemplars.push({ title: '', text: '', grade: '', note: '', source: '' })">加一篇范文</button>
      </section>
      <button class="b go" :disabled="busy">{{ fresh ? "录入" : "保存题目" }}</button>
    </form>
    <section v-else class="card pad form">
      <p class="song">{{ t!.material }}</p><p class="song">{{ t!.requirements }}</p><p class="soft sm">{{ t!.source }}。文体{{ t!.genre }}，{{ t!.min_chars }} 字以上。</p>
      <details v-for="(e, i) in t!.exemplars" :key="i"><summary class="link">{{ e.grade }}范文《{{ e.title }}》</summary><p class="song">{{ e.text }}</p><p class="soft sm">{{ e.note }}（{{ e.source }}）</p></details>
    </section>

    <section v-if="!fresh" class="card pad form">
      <div class="hd"><div><h2>审题卡</h2><p class="soft sm">AI 判断切题时照着它看，学生看不到。<template v-if="t!.card">{{ t!.card.by }}写于 {{ when(t!.card.time) }}。</template></p></div><button v-if="own" class="b" :disabled="busy" @click="analyze">{{ thinking ? "AI 正在写" : "让 AI 写一份" }}</button></div>
      <p v-if="t!.card?.stale" class="warn">题目改过，这张卡还是改之前写的，请看看要不要改。</p>
      <template v-if="own">
        <label>这道题要谈什么<ElInput v-model="c.core" type="textarea" autosize maxlength="300" /></label>
        <div class="two"><label>切题的写法，一行一条<ElInput v-model="c.on_topic" type="textarea" :autosize="{ minRows: 3 }" /></label><label>跑题的写法，一行一条<ElInput v-model="c.off_topic" type="textarea" :autosize="{ minRows: 3 }" /></label></div>
        <label>限制条件，一行一条<ElInput v-model="c.limits" type="textarea" autosize /></label>
        <button class="b go" :disabled="busy || !c.core.trim()" @click="saveCard">保存审题卡</button>
      </template>
      <template v-else-if="t!.card">
        <p>{{ t!.card.card.core }}</p>
        <div class="two"><div><h3>切题的写法</h3><ul><li v-for="x in t!.card.card.on_topic" :key="x">{{ x }}</li></ul></div><div><h3>跑题的写法</h3><ul><li v-for="x in t!.card.card.off_topic" :key="x">{{ x }}</li></ul></div></div>
      </template>
      <p v-else class="soft">还没有。第一次评分时 AI 会写一份。</p>
    </section>
  </div>
</template>

<style scoped>
.form > .b { justify-self: start; }
.ex { display: grid; gap: 14px; justify-items: start; border-top: 1px solid var(--line); padding-top: 18px; }
fieldset { width: 100%; min-width: 0; margin: 0; padding: 0 0 16px; border: 0; border-bottom: 1px solid var(--line); }
li + li { margin-top: 6px; }
</style>
