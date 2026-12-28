<script setup lang="ts">
import { onMounted, ref } from "vue";
import { api, session } from "../api";
import { useAct } from "../ask";
import { when } from "../text";
import type { Log } from "../types";

const admin = session.me?.role === "ADMIN";
const { act } = useAct(), list = ref<Log[]>();
onMounted(() => act(async () => { list.value = await api<Log[]>(`/${admin ? "admin" : "teacher"}/logs`); }));
</script>

<template>
  <div v-if="list" class="pg">
    <div class="hd"><div><h1>记录</h1><p class="soft">{{ admin ? "谁改过账号和班级，" : "谁在什么时候做了什么，" }}只能看，不能改。</p></div><a v-if="!admin" class="b" href="/api/teacher/regression" download>导出我改过的例子</a></div>
    <section class="card tablewrap">
      <table>
        <thead><tr><th>时间</th><th>谁</th><th>做了什么</th><th>对象</th></tr></thead>
        <tbody><tr v-for="x in list" :key="x.id"><td class="soft t">{{ when(x.createdAt) }}</td><td class="t">{{ x.who }}</td><td><b>{{ x.event }}</b><p v-if="x.detail" class="soft sm">{{ x.detail }}</p></td><td>{{ x.target }}</td></tr></tbody>
      </table>
      <p v-if="!list.length" class="empty">还没有记录。</p>
    </section>
  </div>
</template>

<style scoped>.t { white-space: nowrap; } td { vertical-align: top; }</style>
