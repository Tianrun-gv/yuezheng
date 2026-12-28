<script setup lang="ts">
import { ref } from "vue";

/** 交作文时附的手写稿。点一下放大。 */
defineProps<{ ids: number[] }>();
const big = ref(0);
</script>

<template>
  <div class="list"><img v-for="(id, i) in ids" :key="id" :src="`/api/photos/${id}`" :alt="`手写稿第 ${i + 1} 页`" :class="{ big: big === id }" @click="big = big === id ? 0 : id" /></div>
</template>

<style scoped>
.list { display: grid; gap: 14px; overflow-x: auto; }
img { width: 100%; border-radius: 10px; box-shadow: 0 0 0 1px var(--line); cursor: zoom-in; } .big { width: 200%; max-width: none; cursor: zoom-out; }
</style>
