<script setup lang="ts">
import { ElCheckbox, ElDatePicker, ElDialog, ElOption, ElSelect } from "element-plus";
import { computed, onMounted, reactive, ref } from "vue";
import { useRouter } from "vue-router";
import { api } from "../api";
import { useAct } from "../ask";
import { when } from "../text";
import type { Assignment, Home, TopicRow } from "../types";

const router = useRouter(), { busy, act } = useAct();
const home = ref<Home>(), topics = ref<TopicRow[]>([]), open = ref(false);
const f = reactive({ topic_id: undefined as number | undefined, clazz_id: undefined as number | undefined, due_at: "", timed: false, allow_guide: false });
const sum = (a: Assignment, ...k: string[]) => k.reduce((n, x) => n + (a.counts[x] ?? 0), 0);
const total = (a: Assignment) => Object.values(a.counts).reduce((x, y) => x + y, 0);
const handed = (a: Assignment) => total(a) - sum(a, "none");
const todo = (a: Assignment) => handed(a) - sum(a, "published");
// 最上面放最近一次还有事要做的作业
const first = computed(() => home.value?.assignments.find(a => todo(a) > 0 || a.asking > 0) ?? home.value?.assignments[0]);
const rest = computed(() => home.value?.assignments.filter(a => a !== first.value) ?? []);

const load = () => act(async () => { home.value = await api<Home>("/teacher/home"); });
async function start() {
  await act(async () => { topics.value = await api<TopicRow[]>("/teacher/topics"); });
  Object.assign(f, { topic_id: undefined, clazz_id: home.value?.clazzes.length === 1 ? home.value.clazzes[0].id : undefined, due_at: "", timed: false, allow_guide: false });
  open.value = true;
}
async function save() {
  let id = 0;
  if (await act(async () => { id = (await api<{ id: number }>("/teacher/assignments", { ...f, due_at: f.due_at || "" })).id; }, "布置好了")) router.push(`/teacher/assignments/${id}`);
}
onMounted(load);
</script>

<template>
  <div v-if="home" class="pg">
    <div class="hd"><h1>作业</h1><button class="b go" :disabled="!home.clazzes.length" @click="start">布置作业</button></div>
    <p v-if="!home.clazzes.length" class="card empty">你还没有班级，请联系管理员。</p>
    <p v-else-if="!first" class="card empty">还没有布置过作业。</p>
    <section v-if="first" class="card hw">
      <div class="hero">
        <div><h2>{{ first.topic }}</h2><p>{{ first.clazz }}<template v-if="first.due_at">，{{ when(first.due_at) }} 截止</template><template v-if="first.timed">，限时测试</template></p></div>
        <RouterLink class="b" :to="`/teacher/assignments/${first.id}`">{{ todo(first) ? "继续评阅" : first.asking ? "回复疑问" : "看全班" }}</RouterLink>
      </div>
      <div class="st">
        <div><b>{{ handed(first) }}</b><span class="soft">已交，共 {{ total(first) }} 人</span></div>
        <div><b :class="{ red: sum(first, 'attention', 'waiting', 'error') }">{{ sum(first, "attention", "waiting", "error") }}</b><span class="soft">要你先看</span></div>
        <div><b>{{ sum(first, "ready", "queued", "running") }}</b><span class="soft">草稿待审</span></div>
        <div><b>{{ sum(first, "published") }}</b><span class="soft">已发布</span></div>
      </div>
      <p v-if="first.asking" class="asks">有 {{ first.asking }} 名学生对结果有疑问，等你回复。</p>
    </section>
    <section v-if="rest.length" class="card list">
      <h2>其他作业</h2>
      <div class="tablewrap"><table>
        <thead><tr><th>题目</th><th>班级</th><th>交了</th><th>还要评</th><th>截止</th></tr></thead>
        <tbody><tr v-for="a in rest" :key="a.id">
          <th><RouterLink :to="`/teacher/assignments/${a.id}`">{{ a.topic }}</RouterLink></th><td>{{ a.clazz }}</td><td>{{ handed(a) }} / {{ total(a) }}</td><td>{{ todo(a) || (a.asking ? "" : "没有") }}<span v-if="a.asking" class="red">{{ todo(a) ? "，" : "" }}{{ a.asking }} 人有疑问</span></td><td>{{ when(a.due_at) || "不限" }}</td>
        </tr></tbody>
      </table></div>
    </section>
    <ElDialog v-model="open" title="布置作业" width="460">
      <form class="form" @submit.prevent="save">
        <label>题目<ElSelect v-model="f.topic_id" filterable placeholder="选一道题"><ElOption v-for="t in topics" :key="t.id" :value="t.id" :label="t.name" /></ElSelect></label>
        <label>班级<ElSelect v-model="f.clazz_id" placeholder="选一个班"><ElOption v-for="c in home.clazzes" :key="c.id" :value="c.id" :label="`${c.name}，${c.students.length} 人`" /></ElSelect></label>
        <label>截止时间，可以不填<ElDatePicker v-model="f.due_at" type="datetime" value-format="YYYY-MM-DDTHH:mm:ss" format="M 月 D 日 HH:mm" style="width: 100%" /></label>
        <div><ElCheckbox v-model="f.timed" label="限时测试" @change="f.allow_guide = false" /><ElCheckbox v-model="f.allow_guide" :disabled="f.timed" label="允许 AI 引导构思" /></div>
        <p v-if="f.allow_guide" class="soft sm">学生没思路时可以找 AI 提问、要线索。它不替学生写，对话你都能看到。</p>
        <button class="b go" :disabled="busy || !f.topic_id || !f.clazz_id">布置</button>
      </form>
    </ElDialog>
  </div>
</template>

<style scoped>
.hw { overflow: hidden; } .asks { padding: 12px 24px; border-top: 1px solid var(--line); color: var(--red); }
.hero { padding: 20px 24px 54px; color: #f2f8f5; background: var(--deep) url(/hills.svg) 0 100%/100% 70px no-repeat; display: flex; justify-content: space-between; gap: 20px; align-items: start; }
.hero h2 { font-size: 30px; } .hero p { color: #c3d7d9; }
.hero .b { background: #f4faf6; color: var(--deep); border: 0; font-weight: 700; }
.st { display: grid; grid-template-columns: repeat(4, 1fr); gap: 8px; padding: 16px 24px 18px; }
.st b { display: block; font: 30px/1.2 Georgia, serif; }
.list { padding: 18px 0 6px; } .list h2 { padding: 0 20px 8px; }
@media (max-width: 1000px) { .list h2 { padding: 0 14px 8px; } }
@media (max-width: 640px) { .st { grid-template-columns: 1fr 1fr; } td, th { white-space: nowrap; } }
</style>
