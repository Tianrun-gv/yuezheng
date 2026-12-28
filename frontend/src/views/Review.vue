<script setup lang="ts">
import { ElCheckbox, ElDialog, ElInput, ElOption, ElSelect } from "element-plus";
import { computed, nextTick, onMounted, onUnmounted, reactive, ref } from "vue";
import { onBeforeRouteLeave, onBeforeRouteUpdate, useRoute, useRouter } from "vue-router";
import { api } from "../api";
import { sure, useAct } from "../ask";
import ChangeView from "../components/ChangeView.vue";
import Questions from "../components/Questions.vue";
import PaperCells from "../components/PaperCells.vue";
import PhotoView from "../components/PhotoView.vue";
import ScoreBar from "../components/ScoreBar.vue";
import TopicText from "../components/TopicText.vue";
import { find, when, type Mark } from "../text";
import type { Assignment, Meta, Quote, Typo, Version } from "../types";

const id = useRoute().params.id as string, router = useRouter(), { busy, act } = useAct();
const v = ref<Version>(), meta = ref<Meta>(), all = ref<Assignment>(), paper = ref<InstanceType<typeof PaperCells>>();
let timer = 0;

/** 每一项正在改的内容。选分只是选中，点保存才生效。 */
const edit = reactive<Record<string, { score: number | null; comment: string; reason: string; note: string }>>({});
const note = ref("");
/** 换上新内容。saved 是刚保存的那一项，其他改了还没保存的要留着。 */
function take(x: Version, saved = "") {
  const keep = v.value?.status === "done" && x.status === "done" ? meta.value!.dims.filter(d => d !== saved && dirty(d)) : [];
  if (v.value?.status !== "done" || saved === "note" || note.value === (v.value?.review?.note ?? "")) note.value = x.review?.note ?? "";
  v.value = x;
  for (const d of meta.value!.dims) {
    if (keep.includes(d)) continue;
    const mine = x.review?.items[d], ai = x.draft?.items[d];
    edit[d] = { score: mine?.score ?? ai?.score ?? null, comment: mine?.comment ?? ai?.reason ?? "", reason: mine?.reason ?? "", note: mine?.note ?? "" };
  }
  clearTimeout(timer);
  if (x.status === "queued" || x.status === "running") timer = window.setTimeout(() => api<Version>(`/teacher/versions/${id}`).then(y => take(y), () => {}), 1500);
}
onMounted(() => act(async () => {
  meta.value = await api<Meta>("/teacher/meta");
  take(await api<Version>(`/teacher/versions/${id}`));
  all.value = await api<Assignment>(`/teacher/assignments/${v.value!.assignment_id}`);
}));
onUnmounted(() => clearTimeout(timer));

const post = (action: string, body: { item?: string } & Record<string, unknown> = {}, done = "") =>
  act(async () => take(await api<Version>(`/teacher/versions/${id}/${action}`, body), body.item ?? action), done);

const handed = computed(() => all.value?.rows.filter(r => r.version_id) ?? []);
const at = computed(() => handed.value.findIndex(r => r.student_id === v.value?.student_id));
const go = (n: number) => router.push(`/teacher/review/${handed.value[at.value + n].version_id}`);
const old = computed(() => !!v.value && v.value.n < v.value.versions.length);
const doubt = computed(() => v.value?.draft?.status === "attention" && !v.value.review?.accepted);
const off = computed(() => v.value?.draft?.flags.some(f => f.code === "off_topic") ?? false);
const others = computed(() => v.value?.draft?.flags.filter(f => f.code !== "off_topic") ?? []);
const canAccept = computed(() => doubt.value && meta.value!.dims.every(d => v.value?.draft?.items[d]));
const typos = computed(() => [
  ...(v.value?.draft?.typos ?? []).map(t => ({ ...t, key: `${t.start}-${t.end}`, off: v.value!.review!.off_typos.includes(`${t.start}-${t.end}`) })),
  ...(v.value?.review?.more_typos ?? []).map(t => ({ ...t, key: `${t.start}-${t.end}`, off: false })),
]);
const marks = computed<Mark[]>(() => typos.value.filter(t => !t.off).map(t => ({ start: t.start, end: t.end, kind: "typo" })));
const scoreOf = (d: string) => v.value!.review!.items[d]?.score ?? (doubt.value ? null : v.value!.draft!.items[d]?.score ?? null);
const picks = (d: string) => {
  const c = edit[d].score ?? 10;
  const low = Math.max(0, Math.min(16, c - 2));
  return Array.from({ length: 5 }, (_, i) => low + i);
};
const gradeOf = (s: number | null) => Object.entries(meta.value!.bands).find(([, list]) => list.includes(s ?? -1))?.[0] ?? "";
const dirty = (d: string) => {
  const mine = v.value!.review!.items[d], ai = v.value!.draft!.items[d], e = edit[d];
  return e.score !== (mine?.score ?? ai?.score ?? null) || e.comment !== (mine?.comment ?? ai?.reason ?? "") || e.reason !== (mine?.reason ?? "") || e.note !== (mine?.note ?? "");
};
const unsaved = computed(() => v.value?.status === "done" && (meta.value!.dims.some(dirty) || note.value !== v.value.review!.note));
const leave = () => !unsaved.value || sure("还有改了没保存的内容，离开就没有了。", "离开");
onBeforeRouteLeave(leave);
onBeforeRouteUpdate(leave);
const changed = (d: string) => { const ai = v.value!.draft!.items[d]; return !!ai && edit[d].score !== ai.score; };
const raw = ref(false);
const locate = (q: Quote | Typo, kind = "on") => { raw.value = false; nextTick(() => paper.value?.goto(q, kind)); };
const where = (quote: string) => find(v.value!.text, quote);

const more = reactive({ wrong: "", right: "" });
async function addTypo() {
  if (await post("typo", { ...more })) Object.assign(more, { wrong: "", right: "" });
}
async function publish() {
  if (unsaved.value) {
    if (!await sure("还有改了没保存的内容，发布时不会带上。", "不管它，继续发布")) return;
  }
  const o = v.value!.outcome!;
  if (await sure(`把结果发给${v.value!.student}？总分 ${o.final} 分。发布后学生就能看到。${open.value ? `上次的建议还有 ${open.value} 条没确认，不会发给学生。` : ""}`, "发布")) await post("publish", {}, "已发布给学生");
}
const STATES = ["改好了", "改了一些", "没改"];
const unsure = computed(() => v.value?.recheck?.items.filter((x, i) => x.state && !v.value!.recheck!.teacher[i]).length ?? 0);
const open = computed(() => v.value?.recheck?.items.filter((_, i) => !v.value!.recheck!.teacher[i]).length ?? 0);
const reply = (question: number, text: string) => post("reply", { question_id: question, reply: text }, "回复好了");
const inviting = ref(false), why = ref("");
async function invite() {
  if (await post("share", { note: why.value }, "已经问学生了，同意后全班才能看到")) inviting.value = false;
}
async function withdraw() {
  if (await sure(v.value!.share!.status === "SHARED" ? "撤下后，同学就看不到这篇了。" : "不再询问学生？", "撤下")) await act(async () => take(await api<Version>(`/teacher/versions/${id}/share`, undefined, "DELETE"), "share"), "已撤下");
}
const rejecting = ref(false), rj = reactive({ reason: "", note: "" });
async function reject() {
  if (await post("reject", { ...rj }, meta.value!.mode === "replay" ? "已驳回，请自己打分" : "已驳回，AI 会重新评")) rejecting.value = false;
}
</script>

<template>
  <div v-if="v && meta" class="rv">
    <header class="bar">
      <RouterLink class="b min" :to="`/teacher/assignments/${v.assignment_id}`">返回</RouterLink>
      <h2>{{ v.topic.name }}</h2><span class="sp" />
      <button class="b min" aria-label="上一篇" :disabled="at <= 0" @click="go(-1)">‹</button>
      <b>{{ v.student }}</b>
      <RouterLink v-if="v.rounds" class="b min" :to="`/teacher/assignments/${v.assignment_id}/guide/${v.student_id}`">用过引导</RouterLink>
      <ElSelect v-if="v.versions.length > 1" :model-value="v.id" size="small" style="width: 88px" aria-label="第几版" @change="(x: number) => router.push(`/teacher/review/${x}`)"><ElOption v-for="x in v.versions" :key="x.id" :value="x.id" :label="`第 ${x.n} 版`" /></ElSelect>
      <button class="b min" aria-label="下一篇" :disabled="at < 0 || at >= handed.length - 1" @click="go(1)">›</button>
    </header>
    <TopicText :topic="v.topic">
      <div v-if="v.topic.card" class="sm"><b>审题卡</b>（{{ v.topic.card.by }}写的）：{{ v.topic.card.card.core }}</div>
    </TopicText>

    <div class="work">
      <div class="left"><div v-if="v.photos.length" class="seg sides"><button :aria-pressed="!raw" @click="raw = false">文字</button><button :aria-pressed="raw" @click="raw = true">手写稿</button></div>
        <PhotoView v-if="raw && v.photos.length" :ids="v.photos" /><PaperCells v-show="!raw || !v.photos.length" ref="paper" :title="v.title" :text="v.text" :marks="marks" /></div>
      <section class="sc" aria-label="评分">
        <div class="scroll">
          <div v-if="v.questions.length" class="asks">
            <h3>{{ v.questions.some(q => !q.reply) ? "学生有疑问，等你回复" : "学生问过的问题" }}</h3>
            <Questions :list="v.questions" :busy="busy" :reply="reply" />
            <p v-if="v.questions.some(q => !q.reply) && !old" class="soft sm">如果要改分，在下面改好后点“更新发布”，学生才能看到新的分数。</p>
          </div>
          <!-- 还没有草稿 -->
          <div v-if="v.status !== 'done'" class="wait">
            <h2>{{ { queued: "排队等 AI 评", running: "AI 正在评", waiting: "请你打分", error: "AI 评分没有成功" }[v.status] }}</h2>
            <p v-if="v.message" class="soft">{{ v.message }}</p>
            <ol v-if="v.steps.length" class="steps"><li v-for="(s, i) in v.steps" :key="i"><b>{{ s.name }}</b><span class="soft sm">{{ s.detail }}</span></li></ol>
            <div v-if="v.status !== 'running'" class="row"><button class="b go" :disabled="busy" @click="post('manual')">自己打分</button><button v-if="v.status === 'error' || (v.status === 'waiting' && meta.mode === 'live')" class="b" :disabled="busy" @click="post('grade')">再试一次</button></div>
          </div>

          <template v-else-if="v.draft && v.review && v.outcome">
            <div v-if="off" class="warn">
              <h3>{{ doubt ? "疑似偏题，请你判断" : "你已经看过偏题的疑点" }}</h3>
              <template v-if="v.evidence">
                <p class="sm">AI 从作文里找出了两方面的句子。点一句，在作文里定位。</p>
                <div v-if="v.evidence.on.length"><h4>像是切题</h4><button v-for="q in v.evidence.on" :key="q.start" class="quote" @click="locate(q)">{{ q.text }}</button></div>
                <div v-if="v.evidence.off.length"><h4>像是跑题</h4><button v-for="q in v.evidence.off" :key="q.start" class="quote off" @click="locate(q, 'off')">{{ q.text }}</button></div>
              </template>
              <p v-else class="sm">AI 觉得这篇可能没有扣住题目，但没找到合适的原句，请直接看作文。</p>
            </div>
            <div v-for="f in others" :key="f.code" class="warn"><p>{{ f.text }}</p></div>
            <button v-if="canAccept && !old" class="b" :disabled="busy" @click="post('accept')">我看过了，分数先用草稿的</button>

            <div>
              <div class="tot"><h2>{{ v.published_at ? "已发布" : "评分草稿" }}</h2><p v-if="v.outcome.ready"><b>{{ v.outcome.final }}</b> / 60</p></div>
              <p class="soft sm"><template v-if="v.published_at">{{ when(v.published_at) }} 发给学生。</template><template v-if="v.outcome.ready">三项合计 {{ v.outcome.base }}<template v-if="v.outcome.deduct">，扣 {{ v.outcome.deduct }}</template>。</template><template v-else>还要定分：{{ v.outcome.waiting?.join("、") }}。</template></p>
            </div>

            <div v-if="v.recheck" class="fix">
              <h3>第 {{ v.recheck.n }} 版的建议，这一版改了吗</h3>
              <p class="soft sm">AI 先看了一遍，你确认过的才发给学生。绿色是新加的，红色是删去的。</p>
              <div v-for="(x, i) in v.recheck.items" :key="i" class="adv">
                <b>{{ x.problem }}</b>
                <ChangeView v-for="(c, k) in x.changes" :key="k" :change="c" @locate="locate" />
                <p v-if="!x.changes.length" class="soft sm">没有找到相关的改动。</p>
                <div class="row st" role="group" :aria-label="`第 ${i + 1} 条改了没有`">
                  <button v-for="s in STATES" :key="s" class="b min" :class="{ maybe: !v.recheck.teacher[i] && x.state === s }" :aria-pressed="v.recheck.teacher[i] === s" :disabled="busy || old" @click="post('recheck', { index: i, state: s })">{{ s }}</button>
                  <span class="soft sm">{{ v.recheck.teacher[i] ? (x.state && x.state !== v.recheck.teacher[i] ? `已更正，AI 认为${x.state}` : "已确认") : x.state ? `AI 认为${x.state}` : "请你判断" }}</span>
                </div>
              </div>
              <button v-if="unsure && !old" class="b min" :disabled="busy" @click="post('recheck', { all: true }, '已确认')">{{ unsure === v.recheck.items.length ? "都同意" : `其余 ${unsure} 条也同意` }}</button>
            </div>

            <div>
              <ScoreBar v-for="d in meta.dims" :key="d" :name="d" :score="scoreOf(d)" :hint="v.review.items[d] && v.draft.items[d] && v.review.items[d].score !== v.draft.items[d].score ? `AI ${v.draft.items[d].score}` : ''" :open="scoreOf(d) === null">
                <template v-if="!old">
                  <div class="pick" role="group" :aria-label="d + '给分'">
                    <button v-for="s in picks(d)" :key="s" :aria-pressed="edit[d].score === s" @click="edit[d].score = s">{{ s }}</button>
                    <ElSelect v-model="edit[d].score" size="small" placeholder="其他分" style="width: 84px" :aria-label="d + '选其他分'"><ElOption v-for="s in 21" :key="s" :value="21 - s" :label="String(21 - s)" /></ElSelect>
                  </div>
                  <p v-if="edit[d].score !== null" class="soft sm">{{ gradeOf(edit[d].score) }}：{{ meta.rubric[d][gradeOf(edit[d].score)] }}</p>
                  <label class="field sm">评语，会给学生看<ElInput v-model="edit[d].comment" type="textarea" autosize maxlength="500" /></label>
                  <template v-if="changed(d)">
                    <label class="field sm">为什么改分<ElSelect v-model="edit[d].reason" placeholder="选一个原因"><ElOption v-for="r in meta.reasons" :key="r" :value="r" :label="r" /></ElSelect></label>
                    <ElInput v-model="edit[d].note" placeholder="补充说明，学生看不到" maxlength="200" />
                  </template>
                  <div class="row">
                    <button class="b min" :class="{ go: dirty(d) || scoreOf(d) === null }" :disabled="busy || edit[d].score === null || (!dirty(d) && scoreOf(d) !== null)" @click="post('item', { item: d, ...edit[d], reason: changed(d) ? edit[d].reason : '' }, '已保存')">{{ scoreOf(d) === null && !dirty(d) ? "确认这个分数" : "保存" }}</button>
                    <button v-if="v.review.items[d] && v.draft.items[d]" class="b min" :disabled="busy" @click="post('item', { item: d, undo: true })">恢复草稿</button>
                  </div>
                </template>
                <p v-else>{{ edit[d].comment }}</p>
                <div v-if="v.draft.items[d]?.quotes.length"><h4>AI 找的依据</h4><button v-for="q in v.draft.items[d].quotes" :key="q.start" class="quote" @click="locate(q)">{{ q.text }}</button></div>
              </ScoreBar>

              <details class="ded">
                <summary><h3>扣分</h3><span class="soft sm">{{ v.draft.rules.chars }} 字</span><b>{{ v.outcome.ready ? v.outcome.deduct : "—" }}</b></summary>
                <ul class="soft">
                  <li>{{ v.draft.rules.short_by > 0 ? `字数少 ${v.draft.rules.short_by} 字，扣 ${v.draft.rules.short_points} 分` : "字数够" }}</li>
                  <li>{{ v.draft.rules.title_missing ? `没有标题，扣 ${v.draft.rules.title_points} 分` : "有标题" }}</li>
                  <li v-for="n in v.outcome.notes ?? []" :key="n">{{ n }}</li>
                </ul>
                <h4>错别字</h4>
                <p v-if="!typos.length" class="soft">没有找到。</p>
                <p v-if="v.photos.length && typos.length" class="soft sm">这篇是拍照转成文字的，可能是识别读错，请先对一下手写稿。</p>
                <ul><li v-for="t in typos" :key="t.key" class="typo"><button class="link" :class="{ gone: t.off }" @click="locate(t, 'typo')">{{ t.wrong }} → {{ t.right }}</button><button v-if="!old" class="b min" :disabled="busy" @click="post('typo', { key: t.key, off: !t.off })">{{ t.off ? "恢复" : "不是错字" }}</button></li></ul>
                <form v-if="!old" class="add" @submit.prevent="addTypo"><ElInput v-model="more.wrong" size="small" placeholder="错字" aria-label="错字" maxlength="10" /><ElInput v-model="more.right" size="small" placeholder="改成" aria-label="正确写法" maxlength="10" /><button class="b min" :disabled="busy || !more.wrong || !more.right">补一个</button></form>
                <label v-if="!old" class="row">标点扣分<ElSelect :model-value="v.review.punct" size="small" style="width: 74px" @change="(p: number) => post('punct', { points: p })"><ElOption v-for="p in 6" :key="p" :value="p - 1" :label="String(p - 1)" /></ElSelect></label>
              </details>

              <details v-if="v.draft.advice.length" class="ded">
                <summary><h3>修改建议</h3><span /><span class="soft sm">{{ v.draft.advice.length - v.review.off_advice.length }} 条</span></summary>
                <div v-for="(a, i) in v.draft.advice" :key="i" class="adv" :class="{ gone: v.review.off_advice.includes(i) }">
                  <b>{{ a.problem }}</b><p>{{ a.suggestion }}</p>
                  <button v-if="where(a.quote)" class="quote" @click="locate(where(a.quote)!)">{{ a.quote }}</button>
                  <button v-if="!old" class="b min" :disabled="busy" @click="post('advice', { index: i, off: !v.review.off_advice.includes(i) })">{{ v.review.off_advice.includes(i) ? "恢复" : "不发给学生" }}</button>
                </div>
              </details>

              <details v-if="v.draft.stem" class="ded">
                <summary><h3>STEM 素养</h3><span class="soft sm">附加，不计入总分</span><span>{{ v.draft.stem.total }} / 50</span></summary>
                <ElCheckbox v-if="!old" :model-value="v.review.show_stem" label="给学生看" @change="x => post('stem', { show: !!x })" />
                <div v-for="(s, d) in v.draft.stem.dims" :key="d" class="adv"><b>{{ d }} {{ s.score }} / 10</b><p>{{ s.reason }}</p></div>
              </details>

              <details v-if="v.steps.length" class="ded">
                <summary><h3>评分过程</h3><span /><span class="soft sm">{{ v.steps.length }} 步</span></summary>
                <ol class="steps"><li v-for="(s, i) in v.steps" :key="i"><b>{{ s.name }}</b><span class="soft sm">{{ s.detail }}</span></li></ol>
                <p v-if="v.recorded_at" class="soft sm">这是 {{ when(v.recorded_at) }} 用 {{ v.draft.model }} 真实评分的回放。</p>
              </details>
            </div>

            <div v-if="!old" class="field"><label for="note">给学生的话</label><ElInput id="note" v-model="note" type="textarea" autosize maxlength="500" /><div v-if="note !== v.review.note"><button class="b min go" :disabled="busy" @click="post('note', { note }, '已保存')">保存</button></div></div>
            <div v-if="v.published_at" class="field">
              <span>分享给全班</span>
              <template v-if="!v.share"><p class="soft sm">写得好的作文可以推荐给全班看，学生同意后才会公开，不写代号和分数。</p><div><button class="b min" @click="why = ''; inviting = true">推荐这篇</button></div></template>
              <p v-else-if="v.share.status === 'DECLINED'" class="soft">学生没有同意分享这一篇。</p>
              <template v-else><p>{{ v.share.status === "SHARED" ? "学生同意了，全班能看到。" : "在等学生同意。" }}</p><p class="soft sm">推荐理由：{{ v.share.note }}</p><div><button class="b min" :disabled="busy" @click="withdraw">撤下</button></div></template>
            </div>
          </template>
        </div>
        <footer v-if="v.status === 'done'">
          <p v-if="old" class="soft">学生交了新的一版，这一版只能看。</p>
          <template v-else-if="v.outcome">
            <button class="b go" :disabled="busy || !v.outcome.ready || (!!v.published_at && !v.changed)" @click="publish">{{ v.published_at ? (v.changed ? "更新发布" : "已发布") : "确认并发布" }}</button>
            <button v-if="!v.published_at && v.draft?.status !== 'manual'" class="b" :disabled="busy" @click="Object.assign(rj, { reason: '', note: '' }); rejecting = true">驳回</button>
          </template>
        </footer>
      </section>
    </div>

    <ElDialog v-model="inviting" title="推荐这篇作文" width="420">
      <form class="form" @submit.prevent="invite">
        <label>推荐理由，学生和全班都能看到<ElInput v-model="why" type="textarea" :rows="3" maxlength="200" placeholder="好在哪里，同学可以学什么" /></label>
        <button class="b go" :disabled="busy || !why.trim()">问学生同不同意</button>
      </form>
    </ElDialog>
    <ElDialog v-model="rejecting" title="驳回这份草稿" width="420">
      <form class="form" @submit.prevent="reject">
        <p class="soft">{{ meta.mode === "replay" ? "演示模式没有连接模型，驳回后由你自己打分。" : "AI 会带着你的意见重新评一次。" }}</p>
        <label>哪里不对<ElSelect v-model="rj.reason" placeholder="选一个原因"><ElOption v-for="r in meta.rejects" :key="r" :value="r" :label="r" /></ElSelect></label>
        <label>说明<ElInput v-model="rj.note" type="textarea" :rows="3" maxlength="200" /></label>
        <button class="b go" :disabled="busy || !rj.reason || (rj.reason === '其他' && !rj.note.trim())">驳回</button>
      </form>
    </ElDialog>
  </div>
</template>

<style scoped>
.rv { height: 100%; display: flex; flex-direction: column; overflow: hidden; }
.bar { display: flex; align-items: center; gap: 12px; padding: 12px 20px; background: var(--card); border-bottom: 1px solid var(--line); }
.bar h2 { min-width: 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; } .bar .sp { flex: 1; } .bar b { white-space: nowrap; }
.work { flex: 1; min-height: 0; display: grid; grid-template-columns: minmax(0, 1fr) 372px; }
.left { overflow: auto; padding: 22px; }
.sc { background: var(--card); border-left: 1px solid var(--line); display: flex; flex-direction: column; min-height: 0; }
.scroll { flex: 1; overflow: auto; padding: 18px 20px; display: grid; gap: 16px; align-content: start; }
.scroll > .b { justify-self: start; white-space: normal; text-align: left; }
.warn > div { margin-top: 10px; } h4 { font-size: 14px; }
.tot { display: flex; justify-content: space-between; align-items: baseline; } .tot b { font: 38px/1 Georgia, serif; }
.fix { display: grid; gap: 10px; justify-items: start; padding: 14px 0; border-block: 1px solid var(--line); } .fix .adv { width: 100%; display: grid; gap: 6px; margin-top: 8px; }
.st [aria-pressed=true] { background: var(--green); color: #fff; border-color: var(--green); } .st .maybe { border-style: dashed; border-color: var(--green); }
.pick { display: flex; flex-wrap: wrap; gap: 6px; align-items: center; }
.sides { max-width: 640px; margin: 0 auto 12px; }
.pick button { min-width: 36px; padding: 3px 8px; border: 1px solid #9fb8b6; border-radius: 8px; }
.pick [aria-pressed=true] { background: var(--green); color: #fff; border-color: var(--green); }
.ded { border-top: 1px solid var(--line); }
.ded summary { display: flex; align-items: center; gap: 10px; padding: 13px 0; } .ded summary > :nth-child(2) { flex: 1; } .ded summary b { font: 24px/1 Georgia, serif; }
.ded summary:hover h3 { text-decoration: underline; text-underline-offset: 4px; }
.ded > :not(summary) { margin-bottom: 12px; }
.typo { display: flex; justify-content: space-between; align-items: center; padding: 4px 0; }
.gone { opacity: .6; text-decoration: line-through; } .gone .b { text-decoration: none; }
.add { display: grid; grid-template-columns: 1fr 1fr auto; gap: 6px; }
.adv { display: grid; gap: 4px; justify-items: start; }
.steps { display: grid; gap: 10px; } .steps li { display: grid; padding-left: 14px; border-left: 3px solid var(--grid); }
.asks { display: grid; gap: 12px; padding-bottom: 16px; border-bottom: 1px solid var(--line); }
.wait { display: grid; gap: 14px; }
footer { padding: 13px 20px; border-top: 1px solid var(--line); display: flex; gap: 10px; }
@media (max-width: 1000px) { .work { grid-template-columns: minmax(0, 1fr) 296px; } .left { padding: 12px; } .scroll { padding: 14px 16px; } footer { padding: 12px 16px; } .bar { padding: 10px 16px; gap: 8px; } }
@media (max-width: 640px) { .rv { height: auto; } .work { display: block; } .sc { border: 0; } footer { position: sticky; bottom: 0; background: var(--card); z-index: 1; } }
</style>
