<script setup lang="ts">
import { computed } from "vue";
import { GRADES, gradeOf } from "../text";

/** 一项分数在四个等次里各有几个人。颜色由深到浅对应一等到四等。 */
const p = defineProps<{ name: string; rows: { student: string; score: number }[] }>();
const parts = computed(() => GRADES.map((g, i) => ({ g, i, who: p.rows.filter(r => gradeOf(r.score) === g) })).filter(x => x.who.length));
</script>

<template>
  <div class="bd">
    <h3>{{ name }}</h3>
    <div class="track">
      <span v-for="x in parts" :key="x.g" tabindex="0" :class="`g${x.i}`" :style="{ flex: x.who.length }" :aria-label="`${x.g} ${x.who.length} 人：${x.who.map(r => `${r.student} ${r.score} 分`).join('，')}`">
        {{ x.who.length }}<i class="tip"><b>{{ x.g }}，{{ x.who.length }} 人</b><br><template v-for="r in x.who" :key="r.student">{{ r.student }} {{ r.score }} 分<br></template></i>
      </span>
    </div>
  </div>
</template>

<style scoped>
.bd { display: grid; grid-template-columns: 4.6em minmax(0, 1fr); align-items: center; gap: 12px; }
.track { display: flex; gap: 2px; height: 26px; }
.track > span { position: relative; display: grid; place-items: center; font-size: 14px; min-width: 22px; }
.track > span:first-child { border-radius: 5px 0 0 5px; } .track > span:last-child { border-radius: 0 5px 5px 0; } .track > span:only-child { border-radius: 5px; }
.tip { display: none; position: absolute; bottom: calc(100% + 6px); left: 50%; transform: translateX(-50%); z-index: 5; width: max-content; max-width: 220px; padding: 8px 12px; border-radius: 9px; background: var(--ink); color: #fff; font: 14px/1.6 "Microsoft YaHei", sans-serif; }
.track > span:hover .tip, .track > span:focus .tip { display: block; }
</style>
