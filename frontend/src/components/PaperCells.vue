<script setup lang="ts">
import { computed, nextTick, ref } from "vue";
import { layout, type Mark } from "../text";

/** 作文稿纸。marks 按位置标出引文和错别字，goto 把某一处滚到眼前。 */
const props = defineProps<{ title: string; text: string; marks?: Mark[] }>();
const box = ref<HTMLElement>();
const focus = ref<Mark | null>(null);
const rows = computed(() => layout(props.title, props.text));
const kinds = computed(() => {
  const m = new Map<number, string>();
  for (const x of [...(props.marks ?? []), ...(focus.value ? [focus.value] : [])])
    for (let i = x.start; i < x.end; i++) m.set(i, x.kind === "typo" ? `${m.get(i) ?? ""} typo` : x.kind + (m.get(i)?.includes("typo") ? " typo" : ""));
  return m;
});
function goto(q: { start: number; end: number }, kind = "on") {
  focus.value = { start: q.start, end: q.end, kind };
  nextTick(() => box.value?.querySelector(`[data-i="${q.start}"]`)?.scrollIntoView({ block: "center", behavior: "smooth" }));
}
defineExpose({ goto });
</script>

<template>
  <div class="holder">
    <div class="card paper">
      <div ref="box" class="cells" aria-hidden="true">
        <p v-for="(r, k) in rows" :key="k"><i v-for="(c, j) in r" :key="j" :data-i="c.i < 0 ? undefined : c.i" :class="kinds.get(c.i)">{{ c.c }}</i></p>
      </div>
      <div class="read"><h3>{{ title }}</h3><p v-for="(p, i) in text.split('\n')" :key="i">{{ p }}</p></div>
    </div>
  </div>
</template>

<style scoped>
.holder { container-type: inline-size; }
.paper { padding: 22px 10px 30px; max-width: 640px; margin: auto; position: relative; }
.cells { --c: clamp(15px, calc((100cqw - 26px) / 20), 27px); width: calc(var(--c) * 20 + 1px); max-width: 100%; margin: auto; overflow: hidden; padding: .5px; font: calc(var(--c) * .72)/1 var(--kai); }
p { display: grid; grid-template-columns: repeat(20, var(--c)); row-gap: 9px; margin-bottom: 9px; }
i { font-style: normal; height: var(--c); line-height: var(--c); text-align: center; box-shadow: inset 0 0 0 .5px var(--grid), 0 0 0 .5px var(--grid); }
.on { background: #e4f2ec; border-bottom: 3px solid var(--green); }
.off { background: #fbe6e0; border-bottom: 3px solid var(--red); }
.typo { color: var(--red); font-weight: 700; background: #fbe6e0; }
/* 读屏软件读整段，不一格一格念 */
.read { position: absolute; width: 1px; height: 1px; overflow: hidden; clip-path: inset(50%); }
</style>
