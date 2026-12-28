<script setup lang="ts">
import { ElCheckbox, ElDatePicker, ElDialog, ElInput } from "element-plus";
import { computed, onMounted, onUnmounted, reactive, ref } from "vue";
import { useRoute, useRouter } from "vue-router";
import { api, ApiError } from "../api";
import { sure, useAct } from "../ask";
import PhotoReader from "../components/PhotoReader.vue";
import { when } from "../text";
import type { Assignment, Row } from "../types";

const id = useRoute().params.id, router = useRouter(), { busy, act } = useAct();
const a = ref<Assignment>();
const say: Record<string, string> = { none: "没有交", queued: "排队等 AI 评", running: "AI 正在评", waiting: "请你打分", error: "AI 评分出错", attention: "有疑点，要你先看", ready: "草稿待审", published: "已发布" };
const order = ["attention", "waiting", "error", "ready", "running", "queued", "published", "none"];
const rows = computed(() => [...(a.value?.rows ?? [])].sort((x, y) => +y.asking - +x.asking || order.indexOf(x.state) - order.indexOf(y.state)));
let timer = 0;
async function load() {
  a.value = await api<Assignment>(`/teacher/assignments/${id}`);
  clearTimeout(timer);
  if (a.value.rows.some(r => ["queued", "running"].includes(r.state))) timer = window.setTimeout(() => load().catch(() => {}), 3000);
}
onMounted(() => act(load));
onUnmounted(() => clearTimeout(timer));

const edit = ref(false), f = reactive({ due_at: "", timed: false, allow_guide: false });
function start() {
  Object.assign(f, { due_at: a.value!.due_at ?? "", timed: a.value!.timed, allow_guide: a.value!.allow_guide });
  edit.value = true;
}
async function save() {
  if (await act(async () => { await api(`/teacher/assignments/${id}`, { ...f, due_at: f.due_at || "" }, "PUT"); await load(); }, "改好了")) edit.value = false;
}
async function remove() {
  if (await sure("删除这次作业？还没有学生动笔时才能删。", "删除") && await act(() => api(`/teacher/assignments/${id}`, undefined, "DELETE"), "已删除")) router.push("/teacher");
}

const shooting = ref(false), who = ref<Row | null>(null), e = reactive({ title: "", text: "" });
function enter(r: Row) {
  Object.assign(e, { title: "", text: "" });
  who.value = r;
}
async function hand(confirmed = false) {
  await act(async () => {
    try {
      await api(`/teacher/assignments/${id}/essays`, { ...e, student_id: who.value!.student_id, confirmed });
    } catch (x) {
      if (x instanceof ApiError && x.status === 422 && await sure(x.message, "仍然提交")) await api(`/teacher/assignments/${id}/essays`, { ...e, student_id: who.value!.student_id, confirmed: true });
      else if (!(x instanceof ApiError && x.status === 422)) throw x;
      else return;
    }
    who.value = null;
    await load();
  });
}
</script>

<template>
  <div v-if="a" class="pg">
    <div class="hd">
      <div><h1>{{ a.topic }}</h1><p class="soft">{{ a.clazz }}，{{ a.due_at ? when(a.due_at) + " 截止" : "不限时间" }}<template v-if="a.timed">，限时测试</template><template v-if="a.allow_guide">，允许 AI 引导构思</template></p></div>
      <div class="row"><RouterLink class="b" :to="`/teacher/topics/${a.topic_id}`">看题目</RouterLink><button class="b" @click="start">改设置</button></div>
    </div>
    <section class="card tablewrap">
      <table>
        <thead><tr><th>学生</th><th>作文</th><th>进度</th><th>总分</th><th></th></tr></thead>
        <tbody><tr v-for="r in rows" :key="r.student_id">
          <th>{{ r.student }}</th>
          <td><template v-if="r.version_id">{{ r.title || "没有标题" }}<span v-if="r.n > 1" class="soft sm">，第 {{ r.n }} 版</span></template></td>
          <td :class="{ red: ['attention', 'waiting', 'error'].includes(r.state), soft: ['none', 'queued', 'running'].includes(r.state) }">{{ say[r.state] }}<div v-if="r.asking" class="red sm">有疑问，等你回复</div><div v-if="r.shared" class="soft sm">已分享给全班</div></td>
          <td>{{ r.final ?? "" }}</td>
          <td class="act"><RouterLink v-if="r.rounds" class="b min" :class="{ red: r.care }" :to="`/teacher/assignments/${a.id}/guide/${r.student_id}`">{{ r.care ? "请当面关心" : `构思 ${r.rounds} 轮` }}</RouterLink> <RouterLink v-if="r.version_id" class="b min" :to="`/teacher/review/${r.version_id}`">{{ r.asking ? "去回复" : r.state === "published" ? "查看" : "评阅" }}</RouterLink><button v-else class="b min" @click="enter(r)">替学生录入</button></td>
        </tr></tbody>
      </table>
      <p v-if="!rows.length" class="empty">这个班还没有学生，请联系管理员添加名单。</p>
    </section>

    <ElDialog v-model="edit" title="改设置" width="420">
      <form class="form" @submit.prevent="save">
        <label>截止时间<ElDatePicker v-model="f.due_at" type="datetime" value-format="YYYY-MM-DDTHH:mm:ss" format="M 月 D 日 HH:mm" placeholder="不限时间" style="width: 100%" /></label>
        <div><ElCheckbox v-model="f.timed" label="限时测试" @change="f.allow_guide = false" /><ElCheckbox v-model="f.allow_guide" :disabled="f.timed" label="允许 AI 引导构思" /></div>
        <div class="row"><button class="b go" :disabled="busy">保存</button><button type="button" class="b" @click="remove">删除作业</button></div>
      </form>
    </ElDialog>
    <ElDialog :model-value="!!who" :title="`替${who?.student ?? ''}录入`" width="620" @close="who = null">
      <form class="form" @submit.prevent="hand()">
        <div class="row"><button type="button" class="b" @click="shooting = true">拍照转文字</button><span class="soft sm">手写的作文可以拍照，校对以后再交</span></div>
        <label>标题<ElInput v-model="e.title" maxlength="60" /></label>
        <label>正文<ElInput v-model="e.text" type="textarea" :rows="12" maxlength="4000" show-word-limit /></label>
        <button class="b go" :disabled="busy || !e.text.trim()">提交评阅</button>
      </form>
    </ElDialog>
    <PhotoReader v-if="who" v-model="shooting" teacher :path="`/teacher/assignments/${id}/students/${who.student_id}/photos`" :filled="!!e.text.trim()" @done="(t, x) => { if (t) e.title = t; e.text = x; }" />
  </div>
</template>
