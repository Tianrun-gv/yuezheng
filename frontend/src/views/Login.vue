<script setup lang="ts">
import { ElInput } from "element-plus";
import { computed, onMounted, reactive, ref } from "vue";
import { useRouter } from "vue-router";
import { api, loadSession, session } from "../api";
import { useAct } from "../ask";
import { homeOf } from "../router";
import type { Me, Role } from "../types";

const router = useRouter(), { busy, act } = useAct();
const f = reactive({ username: "", password: "" }), demo = ref<Me[]>([]);
const joining = ref(false), sent = ref(false), j = reactive({ username: "", name: "", clazz: "", password: "", again: "" });
const roles: [Role, string][] = [["STUDENT", "学生"], ["TEACHER", "老师"], ["ADMIN", "管理员"]], role = ref<Role>("STUDENT");
const samples = computed(() => demo.value.filter(u => u.role === role.value));

async function enter(run: () => Promise<Me>) {
  await act(async () => {
    session.me = await run();
    router.push(homeOf[session.me.role]);
  });
}
function turn(on: boolean) {
  joining.value = on;
  sent.value = false;
  if (on && role.value === "ADMIN") role.value = "STUDENT";
}
async function join() {
  sent.value = await act(async () => {
    if (j.password !== j.again) throw new Error("两次输入的密码不一样");
    const { again, ...rest } = j;
    await api("/signup", { ...rest, role: role.value });
  });
  if (sent.value) { f.username = j.username; Object.assign(j, { username: "", name: "", clazz: "", password: "", again: "" }); }
}
onMounted(() => act(async () => {
  if (!session.loaded) await loadSession();
  if (session.demo) demo.value = await api<Me[]>("/demo");
}));
</script>

<template>
  <main class="login">
    <section class="art"><img src="/logo.svg" alt=""><h1>阅证</h1><p>高考作文评审。AI 找依据、写草稿，老师定分。</p></section>
    <section v-if="joining" class="in">
      <h2>{{ sent ? "申请已提交" : "注册" }}</h2>
      <template v-if="sent">
        <p class="sent">等管理员通过后，就能用账号 <b>{{ f.username }}</b> 登录。想知道有没有通过，登录一次就会告诉你。</p>
        <button class="b go" @click="turn(false)">回到登录</button>
      </template>
      <template v-else>
        <div class="seg" role="group" aria-label="身份"><button v-for="[r, name] in roles.slice(0, 2)" :key="r" type="button" :aria-pressed="r === role" @click="role = r">{{ name }}</button></div>
        <form class="form" @submit.prevent="join">
          <label>账号<ElInput v-model="j.username" autocomplete="username" maxlength="32" placeholder="3 到 32 位字母、数字、- 或 _" /></label>
          <label>代号<ElInput v-model="j.name" maxlength="20" placeholder="显示给老师和同学看，不要填真名" /></label>
          <label>班级<ElInput v-model="j.clazz" maxlength="40" :placeholder="role === 'TEACHER' ? '你教的班，例如 高三（1）班' : '例如 高三（1）班'" /></label>
          <label>密码<ElInput v-model="j.password" type="password" autocomplete="new-password" show-password placeholder="至少 8 位" /></label>
          <label>再输一次密码<ElInput v-model="j.again" type="password" autocomplete="new-password" show-password /></label>
          <button class="b go" :disabled="busy || Object.values(j).some(x => !x.trim())">提交申请</button>
        </form>
        <p class="soft sm help">管理员审核通过后才能登录。已经有账号？<button class="link" @click="turn(false)">去登录</button></p>
      </template>
    </section>
    <section v-else class="in">
      <h2>登录</h2>
      <div class="seg" role="group" aria-label="身份"><button v-for="[r, name] in roles" :key="r" type="button" :aria-pressed="r === role" @click="role = r">{{ name }}</button></div>
      <form class="form" @submit.prevent="enter(() => api('/login', { ...f, role }))">
        <label>账号<ElInput v-model="f.username" autocomplete="username" size="large" /></label>
        <label>密码<ElInput v-model="f.password" type="password" autocomplete="current-password" show-password size="large" /></label>
        <button class="b go" :disabled="busy || !f.username || !f.password">登录</button>
      </form>
      <p class="soft sm help"><template v-if="role === 'ADMIN'">忘记密码，请联系部署系统的人。</template><template v-else>没有账号？<button class="link" @click="turn(true)">注册一个</button>。忘记密码请找管理员重置。</template></p>
      <div v-if="samples.length" class="demo">
        <p class="soft">演示账号，不用密码</p>
        <div class="row"><button v-for="u in samples" :key="u.id" class="b min" :disabled="busy" @click="enter(() => api('/demo-login', { username: u.username }))">{{ u.name }}</button></div>
      </div>
    </section>
  </main>
</template>

<style scoped>
.login { min-height: 100vh; display: grid; grid-template-columns: 1fr 1fr; }
.art { background: var(--deep) url(/hills.svg) 0 100%/100% 34% no-repeat; color: #f2f8f5; padding: 14vh 40px 0; }
.art img { width: 74px; transform: rotate(-3deg); } .art h1 { font-size: 54px; margin: 14px 0 8px; } .art p { color: #c3d7d9; max-width: 24em; }
.in { align-self: center; padding: 30px 40px; max-width: 480px; width: 100%; }
.seg { margin: 18px 0 20px; }
.form .go { padding: 11px; margin-top: 4px; }
.help { margin-top: 12px; } .sent { margin: 16px 0 20px; }
.demo { margin-top: 24px; padding-top: 16px; border-top: 1px solid var(--line); display: grid; gap: 8px; }
@media (max-width: 640px) { .login { grid-template-columns: 1fr; align-content: start; } .art { padding: 34px 22px 80px; } .art img { width: 52px; } .art h1 { font-size: 40px; } .in { padding: 24px 22px; } }
</style>
