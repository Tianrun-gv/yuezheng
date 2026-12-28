<script setup lang="ts">
import { onMounted, ref } from "vue";
import { useRoute } from "vue-router";
import { api } from "../api";
import { useAct } from "../ask";
import ClueCard from "../components/ClueCard.vue";
import { when } from "../text";
import type { GuideLog } from "../types";

const p = useRoute().params, { act } = useAct(), g = ref<GuideLog>();
onMounted(() => act(async () => { g.value = await api<GuideLog>(`/teacher/assignments/${p.id}/guide/${p.student}`); }));
</script>

<template>
  <div v-if="g" class="pg">
    <div class="hd"><div><h1>{{ g.student }}的构思记录</h1><p class="soft">{{ g.topic }}。课文线索只用到{{ g.clazz_book }}为止。</p></div><RouterLink class="b" :to="`/teacher/assignments/${p.id}`">返回</RouterLink></div>
    <section v-if="g.messages.some(m => m.kind === 'care')" class="warn"><h3>请尽快当面关心这位学生</h3><p>对话里有可能涉及危险的话。系统已经提示学生找信任的大人。AI 有时会看错，请看原话。</p></section>
    <section v-if="g.cards.length" class="card pad"><h2>构思卡</h2><ul class="cards"><li v-for="c in g.cards" :key="c.id">{{ c.text }}</li></ul></section>
    <section class="card pad">
      <h2>对话</h2>
      <p v-if="!g.messages.length" class="soft">还没有聊过。</p>
      <ol>
        <li v-for="m in g.messages" :key="m.n">
          <b>{{ m.who === "student" ? g.student : "引导" }}</b>
          <div>
            <ClueCard v-if="m.ref" :clue="m.ref" />
            <p :class="{ red: m.kind === 'care' }">{{ m.text }}</p>
            <details v-if="m.steps?.length" class="soft sm"><summary class="link">AI 做了什么</summary><p v-for="(s, i) in m.steps" :key="i">{{ s.name }}{{ s.detail ? `：${s.detail}` : "" }}</p></details>
          </div>
          <span class="soft sm">{{ when(m.time) }}</span>
        </li>
      </ol>
    </section>
  </div>
</template>

<style scoped>
.cards li { font: 19px/1.6 var(--kai); padding: 8px 0; border-top: 1px solid var(--line); } .cards li:first-child { border: 0; }
ol li { display: grid; grid-template-columns: 4em minmax(0, 1fr) auto; gap: 14px; padding: 13px 0; border-top: 1px solid var(--line); } ol li:first-child { border: 0; }
ol div { display: grid; gap: 6px; } p { overflow-wrap: anywhere; white-space: pre-wrap; }
@media (max-width: 640px) { ol li { grid-template-columns: 1fr; gap: 4px; } }
</style>
