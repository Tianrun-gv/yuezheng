<script setup lang="ts">
import type { Clue } from "../types";
defineProps<{ clue: Clue }>();
</script>

<template>
  <div class="clue">
    <template v-if="clue.kind === 'text'"><b>《{{ clue.title }}》</b><span class="soft sm">{{ clue.author.startsWith("《") ? "" : clue.author + "，" }}{{ clue.book }}</span><p>{{ clue.about }}</p></template>
    <template v-else-if="clue.kind === 'news'"><a :href="clue.url" target="_blank" rel="noopener noreferrer">{{ clue.title }}</a><span class="soft sm">{{ clue.source }}，{{ clue.date }}</span></template>
    <template v-else><b>你写过《{{ clue.title || "无题" }}》</b><p>{{ clue.text }}……</p></template>
  </div>
</template>

<style scoped>
.clue { padding: 10px 14px; border-radius: 10px; background: var(--bg); border-left: 4px solid var(--green); display: grid; gap: 2px; }
b { font: 20px/1.4 var(--kai); }
</style>
