<script setup lang="ts">
import { onMounted, ref } from "vue";
import { api } from "../api";
import { useAct } from "../ask";
import { when } from "../text";
import type { StudentRow } from "../types";

const { act } = useAct(), list = ref<StudentRow[]>();
onMounted(() => act(async () => { list.value = await api<StudentRow[]>("/student/assignments"); }));
const say = (a: StudentRow) => a.state === "published" ? "老师评好了" : a.state === "reviewing" ? "已交，老师在评" : a.closed ? "已截止" : a.state === "writing" ? "写到一半" : "还没写";
const go = (a: StudentRow) => a.state === "published" ? "看结果" : a.state === "reviewing" || a.closed ? "查看" : a.state === "writing" ? "接着写" : "开始写";
</script>

<template>
  <div v-if="list" class="pg">
    <div class="hd"><h1>作业</h1></div>
    <p v-if="!list.length" class="card empty">老师还没有布置作业。</p>
    <ul>
      <li v-for="a in list" :key="a.id" class="card pad">
        <div><h2>{{ a.topic }}</h2><p class="soft">{{ say(a) }}<template v-if="a.due_at">，{{ when(a.due_at) }} 截止</template><template v-if="a.timed">，限时测试</template></p><p v-if="a.asked" class="sm" :class="{ soft: a.asked === 'waiting' }">{{ a.asked === "waiting" ? "你的疑问在等老师回复" : "老师回复了你的疑问" }}</p><p v-if="a.invited" class="sm">老师想把你这篇分享给全班，等你决定</p></div>
        <p v-if="a.final !== null" class="s"><b>{{ a.final }}</b> / 60</p>
        <RouterLink class="b" :class="{ go: ['new', 'writing', 'published'].includes(a.state) && !(a.closed && a.state !== 'published') }" :to="`/student/${a.id}`">{{ go(a) }}</RouterLink>
      </li>
    </ul>
  </div>
</template>

<style scoped>
ul { display: grid; gap: 14px; } li { display: flex; align-items: center; gap: 20px; } li > div { flex: 1; min-width: 0; }
.s b { font: 32px/1 Georgia, serif; }
</style>
