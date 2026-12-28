<script setup lang="ts">
defineProps<{ name: string; score: number | null; hint?: string; open?: boolean }>();
</script>

<template>
  <details class="it" :open="open">
    <summary>
      <h3>{{ name }}</h3>
      <span v-if="score !== null" class="tr"><i :style="{ width: score * 5 + '%' }" /></span>
      <span v-else class="soft sm">还没定分</span>
      <span class="n"><small v-if="hint" class="soft">{{ hint }}</small><b>{{ score ?? "—" }}</b> / 20</span>
    </summary>
    <div class="body"><slot /></div>
  </details>
</template>

<style scoped>
.it { border-top: 1px solid var(--line); }
summary { display: grid; grid-template-columns: 4.6em 1fr auto; align-items: center; gap: 10px; padding: 13px 0; }
summary:hover h3 { text-decoration: underline; text-underline-offset: 4px; }
b { font: 24px/1 Georgia, serif; }
small { margin-right: 6px; }
.tr { height: 7px; border-radius: 4px; background: #e2ebe8; overflow: hidden; }
.tr i { display: block; height: 100%; background: var(--green); }
.body { padding-bottom: 16px; display: grid; gap: 10px; }
</style>
