<script setup lang="ts">
import { ElDialog, ElInput, ElOption, ElRadioButton, ElRadioGroup, ElSelect } from "element-plus";
import { computed, onMounted, reactive, ref } from "vue";
import { api, session } from "../api";
import { sure, useAct } from "../ask";
import type { Role } from "../types";

interface U { id: number; username: string; name: string; role: Role; enabled: boolean; clazzes: number[] }
interface S { id: number; username: string; name: string; role: Role; clazz: string; created_at: string }
interface Overview { clazzes: { id: number; name: string }[]; users: U[] }
interface Pw { username: string; name: string; password: string | null }
const { busy, act } = useAct(), data = ref<Overview>(), at = ref(0);
const waiting = ref<S[]>([]), to = reactive<Record<number, number | undefined>>({});
// 括号的全角半角、空格不同，也算同一个班
const plain = (s: string) => s.normalize("NFKC").replace(/\s/g, "").toLowerCase();
const say: Record<Role, string> = { TEACHER: "老师", STUDENT: "学生", ADMIN: "管理员" };
const load = async () => {
  [data.value, waiting.value] = await Promise.all([api<Overview>("/admin/overview"), api<S[]>("/admin/signups")]);
  for (const s of waiting.value) to[s.id] ??= data.value!.clazzes.find(c => plain(c.name) === plain(s.clazz))?.id;
  if (!data.value!.clazzes.some(c => c.id === at.value)) at.value = data.value!.clazzes[0]?.id ?? 0;
};
onMounted(() => act(load));
const people = computed(() => data.value?.users.filter(u => u.clazzes.includes(at.value)).sort((a, b) => a.role === b.role ? a.id - b.id : a.role === "TEACHER" ? -1 : 1) ?? []);
// 按代号或账号找人，不分在哪个班
const find = ref(""), found = computed(() => { const k = plain(find.value); return data.value?.users.filter(u => u.role !== "ADMIN" && (plain(u.name).includes(k) || plain(u.username).includes(k))) ?? []; });
const clazzesOf = (u: U) => data.value!.clazzes.filter(c => u.clazzes.includes(c.id)).map(c => c.name).join("、") || "不在班里";
const loose = computed(() => data.value?.users.filter(u => !u.clazzes.length && u.id !== session.me?.id) ?? []);

const ready = computed(() => waiting.value.filter(s => s.role === "STUDENT" && to[s.id]));
async function approve(list: S[]) {
  await act(async () => {
    try { for (const s of list) await api(`/admin/signups/${s.id}/approve`, { clazz_id: to[s.id] }); } finally { await load(); }
  }, list.length > 1 ? `通过了 ${list.length} 人` : `${list[0].name}可以登录了`);
}
async function approveAll() {
  if (await sure(`通过这 ${ready.value.length} 名学生？他们会加入各自选好的班。`, "通过")) await approve(ready.value);
}
const refusing = ref<S | null>(null), why = ref("");
async function refuse() {
  if (await act(async () => { await api(`/admin/signups/${refusing.value!.id}/reject`, { reason: why.value }); await load(); })) refusing.value = null;
}

const naming = ref(false), name = ref(""), editing = ref(0);
function rename(id: number) { editing.value = id; name.value = data.value!.clazzes.find(c => c.id === id)?.name ?? ""; naming.value = true; }
async function saveClazz() {
  const ok = await act(async () => {
    if (editing.value) await api(`/admin/clazzes/${editing.value}`, { name: name.value }, "PUT");
    else at.value = (await api<{ id: number }>("/admin/clazzes", { name: name.value })).id;
    await load();
  });
  if (ok) naming.value = false;
}
async function removeClazz() {
  if (await sure(`删除“${data.value!.clazzes.find(c => c.id === at.value)?.name}”？这个班没有人，删了不能恢复。`, "删除")) await act(async () => { await api(`/admin/clazzes/${at.value}`, undefined, "DELETE"); await load(); }, "已删除");
}
const calling = ref<U | null>(null), called = ref("");
async function rename1() {
  if (await act(async () => { await api(`/admin/users/${calling.value!.id}`, { name: called.value }, "PUT"); await load(); }, "改好了")) calling.value = null;
}
const adding = ref(false), f = reactive({ role: "STUDENT", rows: "" }), made = ref<Pw[]>([]);
async function add() {
  const ok = await act(async () => { made.value = await api<Pw[]>("/admin/users", { ...f, clazz_id: at.value }); await load(); });
  if (ok) adding.value = false;
}
async function reset(u: U) {
  if (await sure(`重置${u.name}的密码？原来的密码会马上失效。`, "重置")) await act(async () => { made.value = [await api<Pw>(`/admin/users/${u.id}/password`, {})]; });
}
async function enable(u: U) {
  if (!u.enabled || await sure(`停用${u.name}的账号？停用后不能登录，作文和成绩都会留着。`, "停用")) await act(async () => { await api(`/admin/users/${u.id}/enabled`, { on: !u.enabled }); await load(); });
}
async function leave(u: U) {
  if (await sure(`把${u.name}移出这个班？`, "移出")) await act(async () => { await api(`/admin/clazzes/${at.value}/members/${u.id}`, undefined, "DELETE"); await load(); });
}
const copy = () => act(() => navigator.clipboard.writeText(made.value.filter(x => x.password).map(x => `${x.name}\t${x.username}\t${x.password}`).join("\n")), "已复制");
</script>

<template>
  <div v-if="data" class="pg">
    <div class="hd"><div><h1>班级</h1><p class="soft">这里只管账号和名单，看不到作文和分数。</p></div><button class="b go" @click="editing = 0; name = ''; naming = true">新建班级</button></div>
    <section v-if="waiting.length" class="card tablewrap">
      <div class="hd top"><h2>等你审核（{{ waiting.length }}）</h2><button v-if="ready.length > 1" class="b min" :disabled="busy" @click="approveAll">通过选好班的 {{ ready.length }} 名学生</button></div>
      <table>
        <thead><tr><th>申请人</th><th>身份</th><th>填的班级</th><th>加入</th><th></th></tr></thead>
        <tbody><tr v-for="s in waiting" :key="s.id"><th>{{ s.name }}<div class="soft sm">{{ s.username }}</div></th><td>{{ say[s.role] }}</td><td>{{ s.clazz }}</td>
          <td><ElSelect v-model="to[s.id]" placeholder="选班级" :aria-label="`${s.name}加入的班级`" class="pick"><ElOption v-for="c in data.clazzes" :key="c.id" :value="c.id" :label="c.name" /></ElSelect></td>
          <td class="act"><button class="link" :disabled="busy || !to[s.id]" @click="approve([s])">通过</button><button class="link" :disabled="busy" @click="why = ''; refusing = s">不通过</button></td></tr></tbody>
      </table>
      <p class="soft sm note">老师通过后能看到全班的作文，请先确认是本人。</p>
    </section>
    <ElInput v-model="find" class="find" clearable placeholder="找人：输入代号或账号" aria-label="按代号或账号找人" />
    <section v-if="find.trim()" class="card tablewrap">
      <table v-if="found.length">
        <thead><tr><th>代号</th><th>角色</th><th>班级</th><th></th></tr></thead>
        <tbody><tr v-for="u in found.slice(0, 50)" :key="u.id" :class="{ soft: !u.enabled }"><th>{{ u.name }}<span v-if="!u.enabled">（已停用）</span><div class="soft sm">{{ u.username }}</div></th><td>{{ say[u.role] }}</td><td>{{ clazzesOf(u) }}</td>
          <td class="act"><button class="link" @click="called = u.name; calling = u">改代号</button><button class="link" @click="reset(u)">重置密码</button><button class="link" @click="enable(u)">{{ u.enabled ? "停用" : "启用" }}</button></td></tr></tbody>
      </table>
      <p v-else class="empty">没有找到。</p>
      <p v-if="found.length > 50" class="soft sm note">只列出前 50 个，请多输几个字。</p>
    </section>
    <template v-else>
    <div v-if="data.clazzes.length" class="row"><button v-for="c in data.clazzes" :key="c.id" class="b" :aria-pressed="c.id === at" @click="at = c.id">{{ c.name }}</button></div>
    <p v-else class="card empty">还没有班级，先建一个。</p>
    <section v-if="at" class="card tablewrap">
      <div class="hd top"><h2>{{ data.clazzes.find(c => c.id === at)?.name }}</h2><div class="row"><button v-if="!people.length" class="b min" :disabled="busy" @click="removeClazz">删除班级</button><button class="b min" @click="rename(at)">改名</button><button class="b min go" @click="f.rows = ''; adding = true">添加名单</button></div></div>
      <table v-if="people.length">
        <thead><tr><th>代号</th><th>账号</th><th>角色</th><th></th></tr></thead>
        <tbody><tr v-for="u in people" :key="u.id" :class="{ soft: !u.enabled }"><th>{{ u.name }}<span v-if="!u.enabled">（已停用）</span></th><td>{{ u.username }}</td><td>{{ say[u.role] }}</td>
          <td class="act"><button class="link" @click="called = u.name; calling = u">改代号</button><button class="link" @click="reset(u)">重置密码</button><button class="link" @click="leave(u)">移出</button><button class="link" @click="enable(u)">{{ u.enabled ? "停用" : "启用" }}</button></td></tr></tbody>
      </table>
      <p v-else class="empty">这个班还没有人。</p>
    </section>
    <section v-if="loose.length" class="card pad"><h2>不在任何班里的账号</h2><p class="soft">{{ loose.map(u => `${u.name}（${u.username}）`).join("、") }}</p></section>
    </template>

    <ElDialog v-model="naming" :title="editing ? '改班级名称' : '新建班级'" width="380"><form class="form" @submit.prevent="saveClazz"><label>班级名称<ElInput v-model="name" maxlength="40" /></label><button class="b go" :disabled="busy || !name.trim()">保存</button></form></ElDialog>
    <ElDialog :model-value="!!calling" title="改代号" width="380" @close="calling = null"><form class="form" @submit.prevent="rename1"><label>{{ calling?.username }} 的代号，不要用真名<ElInput v-model="called" maxlength="20" /></label><button class="b go" :disabled="busy || !called.trim()">保存</button></form></ElDialog>
    <ElDialog :model-value="!!refusing" :title="`不通过${refusing?.name ?? ''}的申请`" width="400" @close="refusing = null"><form class="form" @submit.prevent="refuse"><label>原因，对方登录时能看到<ElInput v-model="why" maxlength="100" placeholder="例如：班级填错了" /></label><button class="b go" :disabled="busy || !why.trim()">不通过</button></form></ElDialog>
    <ElDialog v-model="adding" title="添加名单" width="460">
      <form class="form" @submit.prevent="add">
        <ElRadioGroup v-model="f.role"><ElRadioButton value="STUDENT">学生</ElRadioButton><ElRadioButton value="TEACHER">老师</ElRadioButton></ElRadioGroup>
        <label>每行一个人：账号，代号<ElInput v-model="f.rows" type="textarea" :rows="8" placeholder="s2601，学生01&#10;s2602，学生02" /></label>
        <p class="soft sm">请用代号，不要填真名。可以从 Excel 里复制两列粘贴过来。</p>
        <button class="b go" :disabled="busy || !f.rows.trim()">添加</button>
      </form>
    </ElDialog>
    <ElDialog :model-value="made.length > 0" title="初始密码" width="460" @close="made = []">
      <p>密码只显示这一次，请现在记下来发给本人。</p>
      <div class="tablewrap pw"><table><tbody><tr v-for="x in made" :key="x.username"><th>{{ x.name }}</th><td>{{ x.username }}</td><td>{{ x.password ?? "原来就有的账号" }}</td></tr></tbody></table></div>
      <button class="b go" @click="copy">复制</button>
    </ElDialog>
  </div>
</template>

<style scoped>
[aria-pressed=true] { background: var(--deep); color: #fff; border-color: var(--deep); }
.find { max-width: 340px; } .pick { width: 150px; } .note { padding: 10px 20px 16px; } .act .link:disabled { opacity: .45; } .act { white-space: nowrap; }
.top { padding: 16px 20px 6px; } .act .link { margin-left: 14px; } .pw { margin: 14px 0; max-height: 50vh; } .pw td { font-family: Consolas, monospace; }
</style>
