<script setup lang="ts">
import { computed } from "vue";
import { diff } from "../text";
import type { Change, Quote } from "../types";

/** 一处改动：改前和改后。点一下，在这一版作文里定位。 */
const p = defineProps<{ change: Change }>();
const emit = defineEmits<{ locate: [q: Quote] }>();
const pieces = computed(() => diff(p.change.before.text, p.change.after.text));
const title = computed(() => p.change.before.start < 0 && p.change.after.start < 0);
</script>

<template>
  <component :is="change.after.start >= 0 ? 'button' : 'div'" class="quote ch" @click="change.after.start >= 0 && emit('locate', change.after)">
    <small v-if="title" class="soft">标题</small>
    <component :is="{ same: 'span', add: 'ins', del: 'del' }[x.kind]" v-for="(x, i) in pieces" :key="i">{{ x.text }}</component>
  </component>
</template>

<style scoped>
.ch { display: block; max-height: 9.6em; overflow: auto; } .ch small { margin-right: 6px; }
ins { background: #dff0ea; text-decoration-color: var(--green); } del { color: var(--red); background: var(--redbg); }
</style>
