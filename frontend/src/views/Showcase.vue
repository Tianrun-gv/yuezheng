<script setup lang="ts">
import { onMounted, ref } from "vue";
import { api } from "../api";
import { useAct } from "../ask";
import type { ShowcaseRow } from "../types";

const { act } = useAct(), list = ref<ShowcaseRow[]>();
onMounted(() => act(async () => { list.value = await api<ShowcaseRow[]>("/student/showcase"); }));
</script>

<template>
  <div v-if="list" class="pg">
    <div class="hd"><div><h1>本班佳作</h1><p class="soft">老师推荐、写的人同意后才会放在这里，不写是谁写的。</p></div></div>
    <p v-if="!list.length" class="card empty">还没有分享出来的作文。</p>
    <article v-for="x in list" :key="x.id" class="card pad">
      <p class="soft sm">{{ x.topic }}<template v-if="x.mine">，这是你写的，<RouterLink :to="`/student/${x.assignment_id}`">在这次作业里</RouterLink>可以收回</template></p>
      <div v-if="!x.open" class="row lock"><p>这道题你还没有交，交了以后就能看。</p><RouterLink class="b min" :to="`/student/${x.assignment_id}`">去写</RouterLink></div>
      <template v-else>
        <h2>{{ x.title || "没有标题" }}</h2>
        <p class="note"><b>老师说</b>{{ x.note }}</p>
        <details><summary class="link">读全文</summary><p class="body">{{ x.text }}</p></details>
      </template>
    </article>
  </div>
</template>

<style scoped>
article { display: grid; gap: 10px; max-width: 820px; }
.lock { justify-content: space-between; }
.note { padding: 10px 14px; border-radius: 10px; background: var(--pale); } .note b { margin-right: 10px; }
.body { margin-top: 12px; font: 19px/1.9 var(--kai); white-space: pre-wrap; overflow-wrap: anywhere; }
</style>
