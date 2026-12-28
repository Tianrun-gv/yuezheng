<script setup lang="ts">
import { onMounted, ref } from "vue";
import { useRouter } from "vue-router";
import { api } from "../api";
import { useAct } from "../ask";
import type { TopicRow } from "../types";

const router = useRouter(), { busy, act } = useAct(), list = ref<TopicRow[]>(), file = ref<HTMLInputElement>();
const load = () => act(async () => { list.value = await api<TopicRow[]>("/teacher/topics"); });
onMounted(load);
async function pick(e: Event) {
  const input = e.target as HTMLInputElement, f = input.files?.[0];
  if (!f) return;
  const ok = await act(async () => {
    let data: unknown;
    try { data = JSON.parse(await f.text()); } catch { throw new Error("这个文件不是 JSON"); }
    await api("/teacher/topics/import", Array.isArray(data) ? data : [data]);
  }, "导入好了");
  input.value = "";
  if (ok) await load();
}
</script>

<template>
  <div v-if="list" class="pg">
    <div class="hd"><h1>题目</h1><div class="row"><button class="b" :disabled="busy" @click="file?.click()">从文件导入</button><RouterLink class="b go" to="/teacher/topics/new">录入新题</RouterLink><input ref="file" type="file" accept=".json" hidden @change="pick"></div></div>
    <ul class="grid">
      <li v-for="t in list" :key="t.id" class="card">
        <button @click="router.push(`/teacher/topics/${t.id}`)">
          <h2>{{ t.name }}</h2><p class="song">{{ t.material }}</p>
          <span class="soft sm">{{ t.own ? "自己录入" : "内置" }}，{{ t.min_chars }} 字以上，{{ t.exemplars ? `${t.exemplars} 篇范文` : "没有范文" }}{{ t.card ? "，有审题卡" : "" }}</span>
        </button>
      </li>
    </ul>
  </div>
</template>

<style scoped>
.grid { display: grid; grid-template-columns: repeat(auto-fill, minmax(280px, 1fr)); gap: 16px; }
li button { width: 100%; height: 100%; padding: 18px 20px; text-align: left; display: flex; flex-direction: column; gap: 6px; border-radius: 14px; }
li button:hover { background: var(--pale); }
.song { display: -webkit-box; -webkit-line-clamp: 3; -webkit-box-orient: vertical; overflow: hidden; flex: 1; font-size: 15px; }
</style>
