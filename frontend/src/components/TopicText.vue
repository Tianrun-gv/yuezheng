<script setup lang="ts">
import type { Topic } from "../types";
defineProps<{ topic: Topic }>();
</script>

<template>
  <details class="q">
    <summary><b>题目</b><span>{{ topic.material }}</span><i>看全文</i></summary>
    <div><p class="song">{{ topic.material }}</p><p class="song">{{ topic.requirements }}</p><slot /></div>
  </details>
</template>

<style scoped>
.q { border-bottom: 1px solid var(--line); background: var(--pale); }
summary { display: flex; gap: 12px; padding: 9px 20px; }
summary span { flex: 1; min-width: 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; font-family: var(--song); }
summary i { font-style: normal; color: #17655a; text-decoration: underline; text-underline-offset: 3px; }
.q[open] summary span { visibility: hidden; }
div { padding: 0 20px 14px; max-width: 56em; display: grid; gap: 10px; max-height: 50vh; overflow: auto; }
</style>
