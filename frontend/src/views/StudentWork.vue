<script setup lang="ts">
import { ElInput, ElOption, ElSelect } from "element-plus";
import { computed, nextTick, onMounted, onUnmounted, reactive, ref, watch } from "vue";
import { useRoute } from "vue-router";
import { api, ApiError } from "../api";
import { sure, useAct } from "../ask";
import ChangeView from "../components/ChangeView.vue";
import GuidePanel from "../components/GuidePanel.vue";
import PhotoReader from "../components/PhotoReader.vue";
import PhotoView from "../components/PhotoView.vue";
import Questions from "../components/Questions.vue";
import PaperCells from "../components/PaperCells.vue";
import ScoreBar from "../components/ScoreBar.vue";
import TopicText from "../components/TopicText.vue";
import { diff, find, when, type Mark } from "../text";
import type { Quote, StudentWork, Typo } from "../types";

const base = `/student/assignments/${useRoute().params.id}`, { busy, act } = useAct();
const w = ref<StudentWork>(), n = ref(0), mode = ref<"write" | "read" | "photo" | "compare">("read"), paper = ref<InstanceType<typeof PaperCells>>();
const title = ref(""), text = ref(""), saved = ref(""), count = ref<{ chars: number; short_by: number; title_missing: boolean } | null>(null);
const last = computed(() => w.value?.versions[w.value.versions.length - 1]);
const cur = computed(() => w.value?.versions.find(v => v.n === n.value));
const prev = computed(() => w.value?.versions.find(v => v.n === n.value - 1));
const canWrite = computed(() => !!w.value && (last.value ? !!last.value.result : !w.value.closed));
const pieces = computed(() => prev.value && cur.value ? diff(prev.value.text, cur.value.text) : []);
const marks = computed<Mark[]>(() => cur.value?.result?.typos.map(t => ({ start: t.start, end: t.end, kind: "typo" })) ?? []);
const helping = ref(false), shooting = ref(false);
function fromPhoto(t: string, x: string) {
  if (t) title.value = t;
  text.value = x;
}
let timer = 0, tick = 0, ready = false;

function take(x: StudentWork) {
  w.value = x;
  n.value = x.versions.length;
  ready = false;
  title.value = x.writing?.title ?? last.value?.title ?? "";
  text.value = x.writing?.text ?? last.value?.text ?? "";
  saved.value = x.writing?.saved_at ?? "";
  mode.value = canWrite.value && (!x.versions.length || x.writing) ? "write" : "read";
  helping.value = x.guide && !text.value;  // 还没动笔时，先打开找思路
  setTimeout(() => { ready = true; });
  look();
}
onMounted(() => act(async () => take(await api<StudentWork>(base))));

/** 停笔一秒后存草稿，同时数字数。 */
const state = ref<"" | "saving" | "saved" | "failed">("");
const body = () => ({ title: title.value, text: text.value });
async function look() {
  if (canWrite.value) count.value = await api<typeof count.value>(base + "/check", body()).catch(() => count.value);
}
async function save() {
  clearTimeout(timer);
  timer = 0;
  const mine = ++tick;
  state.value = "saving";
  try {
    const r = await api<{ saved_at: string }>(base + "/writing", body(), "PUT");
    if (mine === tick) { saved.value = r.saved_at; state.value = "saved"; }
  } catch {
    if (mine === tick) { state.value = "failed"; timer = window.setTimeout(save, 5000); }
  }
}
watch([title, text], () => {
  if (!ready || mode.value !== "write") return;
  clearTimeout(timer);
  timer = window.setTimeout(() => { save(); look(); }, 1000);
});
const leaving = (e: BeforeUnloadEvent) => { if (timer) e.preventDefault(); };
window.addEventListener("beforeunload", leaving);
onUnmounted(() => {
  window.removeEventListener("beforeunload", leaving);
  if (timer) save();
});

async function submit() {
  if (!await sure("交给老师评阅？交了以后，要等老师评完才能再改。", "交作文")) return;
  clearTimeout(timer);
  timer = 0;
  await act(async () => {
    try {
      take(await api<StudentWork>(base + "/submit", body()));
    } catch (e) {
      if (!(e instanceof ApiError && e.status === 422)) throw e;
      if (await sure(e.message, "仍然提交")) take(await api<StudentWork>(base + "/submit", { ...body(), confirmed: true }));
    }
  });
}
/** 对结果有疑问。只能问最新一版，上一个问题回复了才能再问。 */
const asking = ref(false), ask = reactive({ about: "", text: "" });
const about = ["内容", "表达", "发展等级", "扣分", "修改建议", "其他"];
const canAsk = computed(() => cur.value === last.value && !w.value?.questions.some(q => q.n === n.value && !q.reply) && (w.value?.questions.filter(q => q.n === n.value).length ?? 0) < 5);
/** 换成新数据，但不动正在写的草稿和正在看的版本。 */
async function send(path: string, data: object, done: string) {
  return act(async () => { w.value = await api<StudentWork>(base + path, data); }, done);
}
async function question() {
  if (await send("/questions", { ...ask }, "已经发给老师")) { asking.value = false; Object.assign(ask, { about: "", text: "" }); }
}
async function share(agree: boolean) {
  const was = cur.value!.share!.status;
  if (agree && !await sure("同意后，同班同学能看到这一版的标题、全文和老师的推荐理由，看不到你的代号和分数。不过他们也许能从内容猜出是你写的。你随时可以收回。", "同意分享")) return;
  await send("/share", { n: n.value, agree }, agree ? "已经分享给全班" : was === "SHARED" ? "已经收回，同学看不到了" : "好的，不会分享");
}
const locate = (q: Quote | Typo | null, kind = "on") => { if (q) paper.value?.goto(q, kind); };
</script>

<template>
  <div v-if="w" class="rv" :class="{ fit: mode === 'write' && w.guide && helping }">
    <header class="bar">
      <RouterLink class="b min" to="/student">返回</RouterLink><h2>{{ w.topic.name }}</h2><span class="sp" />
      <template v-if="mode === 'write'">
        <span class="soft sm" role="status">{{ state === "saving" ? "正在保存" : state === "failed" ? "没有保存上，会自动再试" : saved ? `${when(saved)} 已保存` : "" }}</span>
        <button class="b min" @click="shooting = true">拍照转文字</button>
        <button v-if="w.guide" class="b min" :aria-pressed="helping" @click="helping = !helping">找思路</button>
        <button v-if="w.versions.length" class="b min" @click="mode = 'read'">看老师的评语</button>
      </template>
      <template v-else>
        <template v-if="w.versions.length > 1"><button v-for="v in w.versions" :key="v.n" class="b min" :aria-pressed="v.n === n" @click="n = v.n; mode = 'read'">第 {{ v.n }} 版</button></template>
        <button v-if="cur?.photos.length" class="b min" :aria-pressed="mode === 'photo'" @click="mode = mode === 'photo' ? 'read' : 'photo'">手写稿</button>
        <button v-if="prev" class="b min" :aria-pressed="mode === 'compare'" @click="mode = mode === 'compare' ? 'read' : 'compare'">和上一版比</button>
        <button v-if="canWrite" class="b min go" @click="mode = 'write'">修改再交</button>
      </template>
    </header>
    <TopicText :topic="w.topic" />

    <div v-if="mode === 'write'" class="desk" :class="{ duo: w.guide && helping }"><div class="write">
      <div class="card sheet">
        <ElInput v-model="title" class="t" placeholder="标题" aria-label="标题" maxlength="60" />
        <ElInput v-model="text" class="x" type="textarea" placeholder="从这里开始写" aria-label="正文" :autosize="{ minRows: 14 }" maxlength="4000" />
      </div>
      <footer class="end">
        <p v-if="count" class="soft">{{ count.chars }} 字<template v-if="count.short_by > 0">，还差 {{ count.short_by }} 字</template><template v-if="count.chars && count.title_missing">，还没有标题</template></p>
        <button class="b go" :disabled="busy || !text.trim()" @click="submit">交作文</button>
      </footer>
    </div><aside v-if="w.guide && helping" class="help"><GuidePanel :base="base" /></aside></div>

    <p v-else-if="!cur" class="empty">这次作业已经截止了，请联系老师。</p>
    <div v-else class="work">
      <div class="left">
        <PaperCells v-if="mode === 'read'" ref="paper" :key="n" :title="cur.title" :text="cur.text" :marks="marks" />
        <PhotoView v-else-if="mode === 'photo'" :ids="cur.photos" />
        <div v-else class="card pad"><p class="soft sm">绿色是新加的，红色划掉的是上一版删去的。</p><p class="song"><component :is="{ same: 'span', add: 'ins', del: 'del' }[p.kind]" v-for="(p, i) in pieces" :key="i">{{ p.text }}</component></p></div>
      </div>
      <section class="sc" aria-label="评阅结果">
        <div v-if="!cur.result"><h2>老师在评</h2><p class="soft">{{ when(cur.submitted_at) }} 交的。评好后在这里看结果。</p></div>
        <template v-else>
          <div class="tot"><h2>老师评好了</h2><p><b>{{ cur.result.total.final }}</b> / 60</p></div>
          <p class="soft sm">三项合计 {{ cur.result.total.base }}<template v-if="cur.result.total.deduct">，扣 {{ cur.result.total.deduct }}</template>。<template v-if="prev?.result">上一版 {{ prev.result.total.final }} 分。</template></p>
          <p v-if="cur.result.note" class="say">{{ cur.result.note }}</p>
          <div v-if="cur.share?.status === 'ASKED'" class="box"><h3>老师想把这篇分享给全班</h3><p>推荐理由：{{ cur.share.note }}</p><p class="soft sm">不写你的代号，也不显示分数。不同意也没关系。</p><div class="row"><button class="b min go" :disabled="busy" @click="share(true)">同意</button><button class="b min" :disabled="busy" @click="share(false)">不同意</button></div></div>
          <div v-if="cur.result.followup" class="fol"><h3>上次的建议，这次改了吗</h3>
            <div v-for="(f, i) in cur.result.followup" :key="i" class="adv"><p><span class="tag" :class="{ ok: f.state === '改好了' }">{{ f.state }}</span>{{ f.problem }}</p><ChangeView v-for="(c, k) in f.changes" :key="k" :change="c" @locate="q => { mode = 'read'; nextTick(() => locate(q)); }" /></div>
          </div>
          <div>
            <ScoreBar v-for="(x, d) in cur.result.items" :key="d" :name="String(d)" :score="x.score" :hint="x.grade" open>
              <p v-if="x.reason">{{ x.reason }}</p>
              <div v-if="x.quotes.length"><button v-for="q in x.quotes" :key="q.start" class="quote" @click="mode = 'read'; locate(q)">{{ q.text }}</button></div>
            </ScoreBar>
          </div>
          <div v-if="cur.result.total.deduct"><h3>扣分</h3><ul>
            <li v-if="cur.result.deductions.short_points">字数少 {{ cur.result.deductions.short_by }} 字，扣 {{ cur.result.deductions.short_points }} 分</li>
            <li v-if="cur.result.deductions.title_points">没有标题，扣 {{ cur.result.deductions.title_points }} 分</li>
            <li v-if="cur.result.deductions.typo_points">错别字 {{ cur.result.deductions.typo_count }} 个，扣 {{ cur.result.deductions.typo_points }} 分</li>
            <li v-if="cur.result.deductions.punct_points">标点，扣 {{ cur.result.deductions.punct_points }} 分</li>
          </ul></div>
          <div v-if="cur.result.typos.length"><h3>错别字</h3><ul><li v-for="t in cur.result.typos" :key="t.start"><button class="link" @click="locate(t, 'typo')">{{ t.wrong }} → {{ t.right }}</button></li></ul></div>
          <div v-if="cur.result.advice.length"><h3>可以这样改</h3><div v-for="(a, i) in cur.result.advice" :key="i" class="adv"><b>{{ a.problem }}</b><p>{{ a.suggestion }}</p><button v-if="find(cur.text, a.quote)" class="quote" @click="locate(find(cur.text, a.quote))">{{ a.quote }}</button></div></div>
          <details v-if="cur.result.stem"><summary class="link">STEM 素养 {{ cur.result.stem.total }} / 50，不计入总分</summary><div v-for="(s, d) in cur.result.stem.dims" :key="d" class="adv"><b>{{ d }} {{ s.score }} / 10</b><p>{{ s.reason }}</p></div></details>
          <div v-if="cur.share && cur.share.status !== 'ASKED'" class="box">
            <template v-if="cur.share.status === 'SHARED'"><h3>这篇已经分享给全班</h3><div class="row"><RouterLink class="b min" to="/student/showcase">去看看</RouterLink><button class="b min" :disabled="busy" @click="share(false)">收回</button></div></template>
            <p v-else class="soft sm">这篇没有分享给全班。<button class="link" :disabled="busy" @click="share(true)">改主意了，同意分享</button></p>
          </div>
        </template>
        <div v-if="w.questions.length || cur.result" class="ask">
          <h3>对结果有疑问</h3>
          <Questions v-if="w.questions.length" :list="w.questions" />
          <template v-if="cur.result && canAsk">
            <button v-if="!asking" class="b min" @click="asking = true">{{ w.questions.length ? "再问一个" : "问老师" }}</button>
            <form v-else class="form" @submit.prevent="question">
              <ElSelect v-model="ask.about" placeholder="想问哪一项" aria-label="想问哪一项"><ElOption v-for="x in about" :key="x" :value="x" :label="x" /></ElSelect>
              <ElInput v-model="ask.text" type="textarea" :autosize="{ minRows: 3 }" maxlength="300" show-word-limit placeholder="说说哪里不明白，或者为什么觉得不合适" aria-label="你的疑问" />
              <div class="row"><button class="b min go" :disabled="busy || !ask.about || !ask.text.trim()">发给老师</button><button type="button" class="b min" @click="asking = false">取消</button></div>
            </form>
          </template>
        </div>
      </section>
    </div>
    <PhotoReader v-model="shooting" :path="`${base}/photos`" :filled="!!text.trim()" @done="fromPhoto" />
  </div>
</template>

<style scoped>
.rv { min-height: 100%; display: flex; flex-direction: column; }
.bar { display: flex; align-items: center; gap: 10px; padding: 12px 20px; background: var(--card); border-bottom: 1px solid var(--line); flex-wrap: wrap; }
.bar .sp { flex: 1; } .bar [aria-pressed=true] { background: var(--pale); font-weight: 700; }
.desk { flex: 1; display: grid; } .desk.duo { grid-template-columns: minmax(0, 1fr) 372px; grid-template-rows: minmax(0, 1fr); }
.fit { height: 100%; } .fit .desk { min-height: 0; } .fit .write { overflow: auto; } .help { min-height: 0; }
.write { min-width: 0; padding: 22px 22px 0; display: flex; flex-direction: column; }
.sheet { max-width: 760px; width: 100%; margin: 0 auto; padding: 24px 30px 30px; flex: 1; }
.sheet :deep(.el-input__wrapper), .sheet :deep(textarea) { box-shadow: none !important; background: none; padding: 0; resize: none; }
.t :deep(input) { font: 30px/1.5 var(--kai); height: auto; text-align: center; color: var(--ink); }
.x { margin-top: 12px; }
.x :deep(textarea) { font: 20px/38px var(--kai); color: var(--ink); background: repeating-linear-gradient(transparent 0 37px, var(--grid) 37px 38px) local; }
.end { position: sticky; bottom: 0; max-width: 760px; width: 100%; margin: 0 auto; padding: 14px 4px; background: var(--bg); display: flex; justify-content: space-between; align-items: center; z-index: 1; }
.work { flex: 1; display: grid; grid-template-columns: minmax(0, 1fr) 372px; align-items: start; }
.left { padding: 22px; position: sticky; top: 0; max-height: 100vh; overflow: auto; }
.sc { background: var(--card); border-left: 1px solid var(--line); min-height: 100%; padding: 18px 20px 30px; display: grid; gap: 16px; align-content: start; }
.tot { display: flex; justify-content: space-between; align-items: baseline; } .tot b { font: 42px/1 Georgia, serif; }
.say { font: 20px/1.6 var(--kai); padding: 12px 16px; background: var(--pale); border-radius: 12px; white-space: pre-wrap; }
.box { padding: 14px 16px; border-radius: 12px; background: var(--pale); display: grid; gap: 8px; }
.ask { border-top: 1px solid var(--line); padding-top: 14px; display: grid; gap: 12px; justify-items: start; } .ask > * { width: 100%; } .ask > .b { width: auto; }
.tag { display: inline-block; margin-right: 8px; padding: 1px 9px; border-radius: 10px; font-size: 14px; background: var(--redbg); color: var(--red); } .tag.ok { background: var(--pale); color: var(--green); }
.adv { margin-top: 10px; display: grid; gap: 4px; }
ins { background: #dff0ea; text-decoration-color: var(--green); } del { color: var(--red); background: var(--redbg); }
@media (max-width: 1000px) { .work { grid-template-columns: minmax(0, 1fr) 296px; } .desk.duo { grid-template-columns: minmax(0, 1fr) 310px; } .left { padding: 12px; } .sc { padding: 14px 16px 26px; } .bar { padding: 10px 16px; } .write { padding: 14px 14px 0; } }
@media (max-width: 640px) { .fit { height: auto; } .fit .write { overflow: visible; } .desk.duo { display: flex; flex-direction: column-reverse; justify-content: start; } .help { padding: 14px 14px 0; } .work { display: block; } .left { position: static; max-height: none; } .sc { border: 0; } .sheet { padding: 16px; } }
</style>
