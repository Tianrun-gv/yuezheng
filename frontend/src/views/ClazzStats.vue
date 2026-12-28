<script setup lang="ts">
import { ElOption, ElSelect } from "element-plus";
import { computed, onMounted, ref } from "vue";
import { useRoute, useRouter } from "vue-router";
import { api } from "../api";
import { useAct } from "../ask";
import Bands from "../components/Bands.vue";
import { day, DIMS, GRADES, median } from "../text";
import type { AssignmentStats, ClazzRow, Home } from "../types";

const route = useRoute(), router = useRouter(), { act } = useAct();
const clazzes = ref<Home["clazzes"]>(), at = ref<number>(), list = ref<ClazzRow[]>([]), id = ref<number>(), one = ref<AssignmentStats>();
const now = computed(() => list.value.find(a => a.id === id.value));

async function pick(x?: number) {
  id.value = x;
  one.value = x ? await api<AssignmentStats>(`/teacher/assignments/${x}/stats`) : undefined;
  router.replace({ query: { clazz: at.value, a: x } });
}
async function load(want?: number) {
  list.value = at.value ? await api<ClazzRow[]>(`/teacher/clazzes/${at.value}/progress`) : [];
  // 默认看最近一次有结果的
  await pick((list.value.find(a => a.id === want) ?? list.value.find(a => a.published) ?? list.value[0])?.id);
}
onMounted(() => act(async () => {
  clazzes.value = (await api<Home>("/teacher/home")).clazzes;
  at.value = clazzes.value.find(c => c.id === Number(route.query.clazz))?.id ?? clazzes.value[0]?.id;
  await load(Number(route.query.a));
}));

const rows = computed(() => one.value?.rows ?? []);
const finals = computed(() => rows.value.map(r => r.final).sort((a, b) => a - b));
/** 能由代码数清楚的问题，人多的在前。 */
const issues = computed(() => {
  const who = (f: (r: AssignmentStats["rows"][0]) => boolean) => rows.value.filter(f).map(r => r.student);
  // 同一批人在几项上都低，合成一行
  const low: { name: string; who: string[] }[] = [];
  for (const d of DIMS) {
    const w = who(r => r.scores[d] <= 10), same = low.find(x => x.who.join() === w.join());
    if (same) same.name = same.name.replace("在", `、${d}在`);
    else low.push({ name: `${d}在三等或四等`, who: w });
  }
  return [
    { name: "有错别字", who: who(r => r.deductions.typo_count > 0) },
    { name: "字数不够，扣了分", who: who(r => r.deductions.short_points > 0) },
    { name: "没有写标题", who: who(r => r.deductions.title_missing) },
    { name: "标点扣了分", who: who(r => r.deductions.punct_points > 0) },
    ...low,
  ].filter(x => x.who.length).sort((a, b) => b.who.length - a.who.length);
});
const typos = computed(() => {
  const m = new Map<string, Set<string>>();
  for (const r of rows.value) for (const t of r.typos) (m.get(`${t.wrong} → ${t.right}`) ?? m.set(`${t.wrong} → ${t.right}`, new Set()).get(`${t.wrong} → ${t.right}`)!).add(r.student);
  return [...m].map(([text, who]) => ({ text, n: who.size })).sort((a, b) => b.n - a.n);
});
const ai = computed(() => {
  const x = one.value?.ai;
  return x && { ...x, changed: x.up + x.down, all: x.same + x.up + x.down };
});
</script>

<template>
  <div v-if="clazzes" class="pg">
    <div class="hd">
      <div><h1>班级情况</h1><p class="soft">只统计你已经发布的结果。</p></div>
      <div class="row">
        <ElSelect v-if="clazzes.length > 1" v-model="at" aria-label="班级" style="width: 150px" @change="act(() => load())"><ElOption v-for="c in clazzes" :key="c.id" :value="c.id" :label="c.name" /></ElSelect>
        <ElSelect v-if="list.length" :model-value="id" aria-label="作业" style="width: 210px" @change="(x: number) => act(() => pick(x))"><ElOption v-for="a in list" :key="a.id" :value="a.id" :label="`${a.topic}，${day(a.created_at)}`" /></ElSelect>
      </div>
    </div>
    <p v-if="!clazzes.length" class="card empty">你还没有班级，请联系管理员。</p>
    <p v-else-if="!list.length" class="card empty">这个班还没有布置过作业。</p>

    <template v-if="now && one">
      <section class="card pad">
        <h2>{{ now.topic }}</h2>
        <div class="st">
          <div><b>{{ now.handed }}</b> / {{ now.total }}<p class="soft">已交</p></div>
          <div><b>{{ now.published }}</b><p class="soft">已发布</p></div>
          <div v-if="finals.length"><b>{{ finals[0] === finals[finals.length - 1] ? finals[0] : `${finals[0]}–${finals[finals.length - 1]}` }}</b> / 60<p class="soft">总分{{ finals.length > 1 ? "最低到最高" : "" }}</p></div>
          <div v-if="finals.length > 2"><b>{{ median(finals) }}</b><p class="soft">总分中位数</p></div>
        </div>
        <p v-if="now.missing.length" class="miss">还没交：{{ now.missing.join("、") }}</p>
      </section>

      <p v-if="!rows.length" class="card empty">这次作业还没有发布结果，发布以后这里才有数据。</p>
      <div v-else class="cols">
        <section class="card pad">
          <h2>三项得分</h2>
          <ul class="key"><li v-for="(g, i) in GRADES" :key="g"><i :class="`g${i}`" />{{ g }}</li></ul>
          <div class="bands"><Bands v-for="d in DIMS" :key="d" :name="d" :rows="rows.map(r => ({ student: r.student, score: r.scores[d] }))" /></div>
          <p class="soft sm">格子里是人数，指上去能看是谁。</p>
          <details><summary class="link">看每个人的分数</summary>
            <div class="tablewrap"><table class="tight"><thead><tr><th>学生</th><th v-for="d in DIMS" :key="d">{{ d }}</th><th>总分</th></tr></thead>
              <tbody><tr v-for="r in rows" :key="r.version_id"><th><RouterLink :to="`/teacher/review/${r.version_id}`">{{ r.student }}</RouterLink></th><td v-for="d in DIMS" :key="d">{{ r.scores[d] }}</td><td>{{ r.final }}</td></tr></tbody></table></div>
          </details>
        </section>
        <section class="card pad">
          <h2>常见问题</h2>
          <ul v-if="issues.length" class="iss"><li v-for="x in issues" :key="x.name"><b>{{ x.who.length }} 人</b><div>{{ x.name }}<p class="soft sm">{{ x.who.join("、") }}</p></div></li></ul>
          <p v-else class="soft">没有扣分，三项也都在二等以上。</p>
          <template v-if="typos.length"><h3>写错的字</h3><p class="ty"><span v-for="t in typos" :key="t.text">{{ t.text }}<small v-if="t.n > 1" class="soft"> {{ t.n }} 人</small></span></p></template>
        </section>
        <section v-if="rows.some(r => r.advice.length)" class="card pad wide">
          <h2>发给学生的建议</h2>
          <p class="soft sm">讲评时可以挑几条一起讲。</p>
          <ul class="adv"><li v-for="r in rows.filter(r => r.advice.length)" :key="r.version_id"><RouterLink :to="`/teacher/review/${r.version_id}`">{{ r.student }}</RouterLink><ol><li v-for="x in r.advice" :key="x.problem">{{ x.problem }}<p v-if="x.quote" class="q">{{ x.quote }}</p></li></ol></li></ul>
        </section>
        <section v-if="ai && ai.all" class="card pad wide">
          <h2>你改了 AI 多少分</h2>
          <p>{{ ai.all }} 个分数里，你改了 {{ ai.changed }} 个<template v-if="ai.changed">：调高 {{ ai.up }} 个，调低 {{ ai.down }} 个</template>。</p>
          <p v-if="Object.keys(ai.reasons).length" class="soft">原因：{{ Object.entries(ai.reasons).map(([k, n]) => `${k} ${n} 次`).join("，") }}</p>
        </section>
      </div>

      <section class="card list">
        <h2>历次作业</h2>
        <div class="tablewrap"><table>
          <thead><tr><th>题目</th><th>布置</th><th>交了</th><th>已发布</th><th>没交的</th></tr></thead>
          <tbody><tr v-for="a in list" :key="a.id"><th><button class="link" :aria-current="a.id === id" @click="act(() => pick(a.id))">{{ a.topic }}</button></th><td>{{ day(a.created_at) }}</td><td>{{ a.handed }} / {{ a.total }}</td><td>{{ a.published }}</td><td class="soft">{{ a.missing.length > 6 ? `${a.missing.slice(0, 6).join("、")}等 ${a.missing.length} 人` : a.missing.join("、") }}</td></tr></tbody>
        </table></div>
      </section>
    </template>
  </div>
</template>

<style scoped>
.st { display: flex; flex-wrap: wrap; gap: 14px 44px; margin-top: 10px; } .st b { font: 32px/1.2 Georgia, serif; }
.miss { margin-top: 12px; }
.cols { display: grid; grid-template-columns: 1fr 1fr; gap: 22px; align-items: start; } .cols > * { display: grid; gap: 12px; } .wide { grid-column: 1 / -1; }
.key { display: flex; gap: 14px; font-size: 14px; } .key li { display: flex; align-items: center; gap: 6px; } .key i { width: 12px; height: 12px; border-radius: 3px; }
.bands { display: grid; gap: 12px; }
.tight th, .tight td { padding: 8px 10px 8px 0; }
.iss { display: grid; gap: 10px; } .iss li { display: grid; grid-template-columns: 3.4em 1fr; }
.ty { display: flex; flex-wrap: wrap; gap: 6px 18px; font: 18px/1.6 var(--kai); } .ty small { font-family: "Microsoft YaHei", sans-serif; }
.adv { display: grid; gap: 12px; } .adv > li { display: grid; grid-template-columns: 4.6em 1fr; } .adv ol { display: grid; gap: 4px; }
.list { padding: 18px 0 6px; } .list h2 { padding: 0 20px 8px; } [aria-current=true] { font-weight: 700; }
@media (max-width: 1000px) { .cols { gap: 16px; } .list h2 { padding: 0 14px 8px; } }
@media (max-width: 640px) { .cols { grid-template-columns: 1fr; } }
.q { font: 16px/1.6 var(--kai); color: var(--soft); display: -webkit-box; -webkit-line-clamp: 2; -webkit-box-orient: vertical; overflow: hidden; }
</style>
