<script setup lang="ts">
import { computed, onMounted, ref } from "vue";
import { api } from "../api";
import { useAct } from "../ask";
import { day, DIMS } from "../text";
import type { GrowthRow, GrowthVersion } from "../types";

const { act } = useAct(), list = ref<GrowthRow[]>();
onMounted(() => act(async () => { list.value = await api<GrowthRow[]>("/student/growth"); }));

const last = (g: GrowthRow) => g.versions[g.versions.length - 1];
const rows = computed(() => list.value?.map(g => ({ g, a: g.versions[0], b: last(g) })) ?? []);
const cut = (v: GrowthVersion) => v.deductions.typo_points + v.deductions.punct_points + v.deductions.short_points + v.deductions.title_points;
const revised = computed(() => rows.value.some(r => r.a !== r.b));
const n = (f: (v: GrowthVersion) => boolean) => rows.value.filter(r => f(r.b)).length;
/** 在几篇里丢过分。只数最后一版还有的。 */
const lost = computed(() => [
  { name: "错别字", n: n(v => v.deductions.typo_count > 0) },
  { name: "字数不够", n: n(v => v.deductions.short_points > 0) },
  { name: "没有写标题", n: n(v => v.deductions.title_missing) },
  { name: "标点", n: n(v => v.deductions.punct_points > 0) },
].filter(x => x.n).sort((a, b) => b.n - a.n));
const typos = computed(() => [...new Set(list.value?.flatMap(g => g.versions.flatMap(v => v.typos.map(t => `${t.wrong} → ${t.right}`))))]);
/** 老师看过的改稿核对。同一篇只看最后一次。 */
const fixes = computed(() => rows.value.flatMap(r => r.b.followup.map(f => ({ ...f, id: r.g.id, topic: r.g.topic }))));
const undone = computed(() => fixes.value.filter(f => f.state !== "改好了").reverse());
const recent = computed(() => [...rows.value].reverse().filter(r => r.b.advice.length || r.b.note).slice(0, 2));
</script>

<template>
  <div v-if="list" class="pg">
    <div class="hd"><div><h1>我的变化</h1><p class="soft">老师发布过的作文，从早到晚。</p></div></div>
    <p v-if="!list.length" class="card empty">老师发布第一篇以后，这里就能看到你的变化。</p>
    <template v-else>
      <section class="card pad main">
        <p v-if="revised" class="key"><span><i class="dot old" />第一版</span><span><i class="dot" />最近一版</span></p>
        <div class="grid">
          <div class="r top soft sm"><span /><span v-for="d in DIMS" :key="d">{{ d }} / 20</span><span class="f">总分</span></div>
          <RouterLink v-for="{ g, a, b } in rows" :key="g.id" class="r" :to="`/student/${g.id}`">
            <span class="nm"><b>{{ g.topic }}</b><small class="soft">{{ day(a.submitted_at) }}<template v-if="a !== b">，改 {{ b.n - a.n }} 次</template></small></span>
            <span v-for="d in DIMS" :key="d" class="c">
              <span class="tr" :aria-label="a === b ? `${d} ${b.scores[d]} 分` : `${d}从 ${a.scores[d]} 分到 ${b.scores[d]} 分`">
                <i class="ln" :style="{ left: Math.min(a.scores[d], b.scores[d]) * 5 + '%', width: Math.abs(a.scores[d] - b.scores[d]) * 5 + '%' }" />
                <i v-if="a.scores[d] !== b.scores[d]" class="dot old" :style="{ left: a.scores[d] * 5 + '%' }" /><i class="dot" :style="{ left: b.scores[d] * 5 + '%' }" />
              </span>
              <span class="v"><span v-if="a.scores[d] !== b.scores[d]" class="soft">{{ a.scores[d] }} → </span>{{ b.scores[d] }}</span>
            </span>
            <span class="f"><span v-if="a !== b" class="soft">{{ a.final }} → </span><b>{{ b.final }}</b><small v-if="cut(a) || cut(b)" class="soft">扣分 {{ a !== b && cut(a) !== cut(b) ? `${cut(a)} → ` : "" }}{{ cut(b) }}</small></span>
          </RouterLink>
        </div>
        <p class="soft sm">每次题目不一样，难易也不同，分数高低不能直接比。同一篇改之前和改之后更能看出进步。</p>
      </section>
      <div class="cols">
        <section class="card pad">
          <h2>容易丢分的地方</h2>
          <ul v-if="lost.length"><li v-for="x in lost" :key="x.name">{{ x.name }}，{{ rows.length }} 篇里有 {{ x.n }} 篇</li></ul>
          <p v-else class="soft">最近一版都没有扣分。</p>
          <template v-if="typos.length"><h3>写错过的字</h3><p class="ty"><span v-for="t in typos" :key="t">{{ t }}</span></p></template>
        </section>
        <section v-if="fixes.length" class="card pad">
          <h2>改稿时，建议改了多少</h2>
          <p>老师看过 {{ fixes.length }} 条，改好了 {{ fixes.length - undone.length }} 条。</p>
          <template v-if="undone.length"><h3>还可以接着改</h3><ul class="adv"><li v-for="(f, i) in undone" :key="i">{{ f.problem }}<RouterLink class="link sm go2" :to="`/student/${f.id}`">{{ f.topic }}，{{ f.state }}</RouterLink></li></ul></template>
        </section>
        <section v-if="recent.length" class="card pad">
          <h2>下次动笔前看一眼</h2>
          <div v-for="r in recent" :key="r.g.id"><h3>{{ r.g.topic }}</h3><p v-if="r.b.note">老师说：{{ r.b.note }}</p><ul class="adv"><li v-for="x in r.b.advice" :key="x.problem">{{ x.problem }}<p v-if="x.quote" class="q">{{ x.quote }}</p></li></ul></div>
        </section>
      </div>
    </template>
  </div>
</template>

<style scoped>
.main, .cols > * { display: grid; gap: 12px; }
.key { display: flex; gap: 18px; font-size: 14px; } .key span { display: flex; align-items: center; gap: 7px; } .key .dot { position: static; transform: none; }
.r { display: grid; grid-template-columns: minmax(7em, 1.1fr) repeat(3, minmax(0, 1fr)) 5.4em; gap: 20px; align-items: center; padding: 12px 0; border-top: 1px solid var(--line); color: inherit; text-decoration: none; }
.r.top { border: 0; padding: 0 0 6px; } a.r:hover .nm b { text-decoration: underline; text-underline-offset: 4px; }
.nm b, .nm small { display: block; } .nm small { font-size: 14px; }
.c { display: grid; gap: 3px; } .v { font-size: 14px; }
.tr { position: relative; height: 12px; margin: 0 6px; } .tr::before { content: ""; position: absolute; inset: 5px -6px; border-radius: 1px; background: #e2ebe8; }
.ln { position: absolute; top: 5px; height: 2px; background: var(--green); }
.dot { position: absolute; width: 12px; height: 12px; border-radius: 50%; transform: translateX(-50%); background: var(--green); box-shadow: 0 0 0 2px var(--card); }
.dot.old { background: var(--card); border: 2px solid var(--green); }
.f { text-align: right; } .f b { font: 24px/1 Georgia, serif; } .f small { display: block; font-size: 14px; margin-top: 4px; }
.cols { display: grid; grid-template-columns: 1fr 1fr; gap: 22px; align-items: start; }
.ty { display: flex; flex-wrap: wrap; gap: 6px 18px; font: 18px/1.6 var(--kai); }
.adv { display: grid; gap: 4px; } .go2 { display: block; }
@media (max-width: 1000px) { .r { gap: 12px; } .cols { gap: 16px; } }
@media (max-width: 640px) { .cols { grid-template-columns: 1fr; } .r.top { display: none; } .r { grid-template-columns: repeat(3, 1fr); } .nm { grid-column: 1 / 3; } .f { grid-column: 3; grid-row: 1; } }
.q { font: 16px/1.6 var(--kai); color: var(--soft); display: -webkit-box; -webkit-line-clamp: 2; -webkit-box-orient: vertical; overflow: hidden; }
</style>
