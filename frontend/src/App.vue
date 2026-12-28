<script setup lang="ts">
import { ElConfigProvider, ElDialog, ElInput } from "element-plus";
import zhCn from "element-plus/es/locale/lang/zh-cn";
import { computed, reactive, ref } from "vue";
import { useRoute, useRouter } from "vue-router";
import { api, session } from "./api";
import { useAct } from "./ask";

const route = useRoute(), router = useRouter(), { busy, act } = useAct();
const links = computed(() => ({
  TEACHER: [["/teacher", "作业"], ["/teacher/clazz", "班级"], ["/teacher/topics", "题目"], ["/teacher/materials", "素材"], ["/teacher/logs", "记录"]],
  STUDENT: [["/student", "作业"], ["/student/growth", "变化"], ["/student/showcase", "佳作"]],
  ADMIN: [["/admin", "班级"], ["/admin/logs", "记录"]],
})[session.me?.role ?? "STUDENT"]);
const here = (to: string) => to === "/teacher" ? /^\/teacher($|\/(assignments|review))/.test(route.path)
  : to === "/student" ? /^\/student($|\/\d)/.test(route.path) : to === "/admin" ? route.path === to : route.path.startsWith(to);

async function leave() {
  if (await act(() => api("/logout", {}))) {
    session.me = null;
    router.push("/login");
  }
}
const open = ref(false), pw = reactive({ old: "", now: "", again: "" });
async function change() {
  const ok = await act(async () => {
    if (pw.now !== pw.again) throw new Error("两次输入的新密码不一样");
    await api("/password", { old: pw.old, now: pw.now });
  }, "密码改好了");
  if (ok) open.value = false;
}
</script>

<template>
  <ElConfigProvider :locale="zhCn">
    <div v-if="session.me && route.path !== '/login'" class="app">
      <aside class="side">
        <div class="brand"><img src="/logo.svg" alt=""><b>阅证</b></div>
        <nav aria-label="主导航">
          <RouterLink v-for="[to, name] in links" :key="to" :to="to" :class="{ on: here(to) }" :aria-current="here(to) ? 'page' : undefined">{{ name }}</RouterLink>
        </nav>
        <div class="who">
          <span>{{ session.me.name }}</span>
          <button v-if="!session.me.username.startsWith('demo-')" @click="Object.assign(pw, { old: '', now: '', again: '' }); open = true">改密码</button>
          <button @click="leave">{{ session.demo ? "换身份" : "退出" }}</button>
        </div>
      </aside>
      <main class="main"><RouterView :key="route.path" /></main>
    </div>
    <RouterView v-else-if="route.path === '/login'" />
    <ElDialog v-model="open" title="改密码" width="380">
      <form class="form" @submit.prevent="change">
        <label>原来的密码<ElInput v-model="pw.old" type="password" autocomplete="current-password" /></label>
        <label>新密码，至少 8 位<ElInput v-model="pw.now" type="password" autocomplete="new-password" /></label>
        <label>再输一次<ElInput v-model="pw.again" type="password" autocomplete="new-password" /></label>
        <button class="b go" :disabled="busy">保存</button>
      </form>
    </ElDialog>
  </ElConfigProvider>
</template>

<style scoped>
.app { display: grid; grid-template-columns: 148px minmax(0, 1fr); height: 100vh; }
.side { display: flex; flex-direction: column; background: var(--deep) url(/hills.svg) 0 100%/420px 110px no-repeat; color: #f2f8f5; padding: 20px 12px; }
.brand { display: flex; align-items: center; gap: 9px; margin: 0 4px 26px; }
.brand img { width: 36px; transform: rotate(-3deg); }
.brand b { font: 400 25px/1 var(--kai); }
nav { display: grid; gap: 4px; }
nav a { padding: 9px 12px; border-radius: 9px; color: #c3d7d9; text-decoration: none; }
nav a:hover { color: #fff; }
nav a.on { background: #ffffff21; color: #fff; font-weight: 700; }
.who { margin-top: auto; padding: 0 6px 64px; display: grid; gap: 2px; justify-items: start; font-size: 14px; }
.who button { padding: 2px 0; color: #c3d7d9; text-decoration: underline; text-underline-offset: 3px; }
.who button:hover { color: #fff; }
.main { min-width: 0; overflow: auto; }
@media (max-width: 1000px) {
  .app { grid-template-columns: 84px minmax(0, 1fr); }
  .side { padding: 16px 8px; background-size: 260px 80px; }
  .brand { display: grid; justify-items: center; gap: 6px; margin: 0 0 20px; } .brand b { font-size: 21px; }
  nav a { padding: 8px 4px; text-align: center; }
  .who { padding: 0 0 56px; justify-items: center; text-align: center; }
}
@media (max-width: 640px) {
  .app { display: block; height: auto; }
  .side { flex-direction: row; align-items: center; gap: 12px; padding: 10px 12px; background-size: 100% 36px; }
  .brand { display: flex; margin: 0; } .brand img { width: 28px; }
  nav { display: flex; } nav a { padding: 6px 10px; }
  .who { margin: 0 0 0 auto; padding: 0; } .who span { display: none; }
}
</style>
