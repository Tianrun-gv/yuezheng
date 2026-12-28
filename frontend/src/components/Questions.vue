<script setup lang="ts">
import { ElInput } from "element-plus";
import { reactive } from "vue";
import { when } from "../text";
import type { Question } from "../types";

/** 学生的疑问和老师的回复。老师看时传 reply，没回复的下面会有回复框。 */
defineProps<{ list: Question[]; busy?: boolean; reply?: (id: number, text: string) => unknown }>();
const text = reactive<Record<number, string>>({});
</script>

<template>
  <ul class="qs">
    <li v-for="q in list" :key="q.id">
      <p class="soft sm">第 {{ q.n }} 版，问{{ q.about }}，{{ when(q.asked_at) }}</p>
      <p class="ask">{{ q.text }}</p>
      <div v-if="q.reply" class="re"><p class="soft sm">老师回复，{{ when(q.replied_at) }}</p><p>{{ q.reply }}</p></div>
      <form v-else-if="reply" class="re" @submit.prevent="reply(q.id, text[q.id])">
        <ElInput v-model="text[q.id]" type="textarea" autosize maxlength="500" placeholder="回复学生" aria-label="回复学生" />
        <button class="b min go" :disabled="busy || !text[q.id]?.trim()">回复</button>
      </form>
      <p v-else class="soft sm">等老师回复。</p>
    </li>
  </ul>
</template>

<style scoped>
.qs { display: grid; gap: 14px; } p { white-space: pre-wrap; overflow-wrap: anywhere; }
.ask { font-weight: 700; }
.re { margin-top: 6px; padding-left: 12px; border-left: 3px solid var(--green); display: grid; gap: 6px; justify-items: start; }
.re :deep(.el-textarea) { width: 100%; }
</style>
