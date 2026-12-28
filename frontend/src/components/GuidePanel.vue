<script setup lang="ts">
import { ElInput } from "element-plus";
import { computed, nextTick, onMounted, ref } from "vue";
import { api } from "../api";
import { useAct } from "../ask";
import type { Guide } from "../types";
import ClueCard from "./ClueCard.vue";

const { base } = defineProps<{ base: string }>();
const { busy, act } = useAct(), g = ref<Guide>(), tab = ref<"talk" | "cards">("talk"), text = ref(""), card = ref(""), pending = ref(""), list = ref<HTMLElement>();
const replay = computed(() => g.value?.suggest !== undefined);
/** 学生自己的想法才值得记；要素材、要代写、说没思路的不用。 */
const worth = (i: number) => {
  const t = g.value!.messages[i].text, next = g.value!.messages[i + 1];
  return t.length > 8 && !/[？?吗]$/.test(t) && !!next && !["decline", "care"].includes(next.kind ?? "");
};
/** AI 小结以后，等学生确认或者纠正。 */
const summed = computed(() => /^(听起来，你想说的是|你的意思是|我听下来，你想说的是|你看我理解得对不对)：/.test(g.value?.messages.at(-1)?.text ?? ""));
const fix = () => { text.value = "不太对，我的意思是"; nextTick(() => list.value?.parentElement?.querySelector("textarea")?.focus()); };
const kept = (s: string) => g.value!.cards.some(c => c.text === s.slice(0, 200));

async function take(x: Guide) {
  g.value = x;
  await nextTick();
  list.value?.lastElementChild?.scrollIntoView({ block: "nearest" });
}
onMounted(() => act(async () => take(await api<Guide>(base + "/guide"))));

async function say(s: string) {
  s = s.trim();
  if (!s || busy.value) return;
  pending.value = s;
  text.value = "";
  nextTick(() => list.value?.lastElementChild?.scrollIntoView({ block: "nearest" }));
  const ok = await act(async () => take(await api<Guide>(base + "/guide", { text: s })));
  pending.value = "";
  if (!ok && !replay.value) text.value = s;  // 没发出去，留着重发
}
function enter(e: Event) {
  const k = e as KeyboardEvent;
  if (k.isComposing || k.shiftKey) return;
  k.preventDefault();
  say(text.value);
}
const keep = (s: string) => act(async () => { g.value = await api<Guide>(base + "/cards", { text: s.slice(0, 200) }); }, "记进构思卡了");
async function add() {
  if (await act(async () => { g.value = await api<Guide>(base + "/cards", { text: card.value }); })) card.value = "";
}
const drop = (id: number) => act(async () => { g.value = await api<Guide>(`${base}/cards/${id}`, undefined, "DELETE"); });
</script>

<template>
  <section v-if="g" class="gp" aria-label="找思路">
    <div class="seg" role="group" aria-label="找思路和构思卡">
      <button :aria-pressed="tab === 'talk'" @click="tab = 'talk'">找思路</button>
      <button :aria-pressed="tab === 'cards'" @click="tab = 'cards'">构思卡{{ g.cards.length ? ` ${g.cards.length}` : "" }}</button>
    </div>

    <template v-if="tab === 'talk'">
      <div ref="list" class="talk" aria-live="polite">
        <p class="soft sm">它听你说，再接着问，帮你把想法说清楚，不替你写。老师能看到这些对话。</p>
        <template v-for="(m, i) in g.messages" :key="m.n">
          <div v-if="m.who === 'student'" class="me"><p>{{ m.text }}</p><button v-if="worth(i) && !kept(m.text)" class="link sm" :disabled="busy" @click="keep(m.text)">记进构思卡</button></div>
          <div v-else class="it" :class="{ care: m.kind === 'care' }"><ClueCard v-if="m.ref" :clue="m.ref" /><p>{{ m.text }}</p></div>
        </template>
        <div v-if="pending" class="me"><p>{{ pending }}</p></div>
        <p v-if="pending" class="soft sm">正在想……</p>
      </div>
      <div class="send">
        <template v-if="replay">
          <button v-if="g.suggest" class="b" :disabled="busy" @click="say(g.suggest)">{{ g.suggest }}</button>
          <p class="soft sm">{{ g.suggest ? "这是录好的对话，点上面这句接着往下看。" : "录好的对话到这里。接上模型后可以自由聊。" }}</p>
        </template>
        <p v-else-if="!g.left" class="soft">这次已经聊了 10 轮，先动笔试试吧。</p>
        <form v-else @submit.prevent="say(text)">
          <div v-if="summed && !text && !pending" class="row"><button type="button" class="b min" :disabled="busy" @click="say('对，就是这个意思')">对，就是这个意思</button><button type="button" class="b min" :disabled="busy" @click="fix">不太对</button></div>
          <ElInput v-model="text" type="textarea" :autosize="{ minRows: 2, maxRows: 5 }" maxlength="300" placeholder="说说你想到了什么" aria-label="说说你想到了什么" @keydown.enter="enter" />
          <div class="row"><button class="b min go" :disabled="busy || !text.trim()">发送</button><button v-if="!g.messages.length" type="button" class="b min" :disabled="busy" @click="say('我还没有思路')">我还没有思路</button><span v-if="g.left <= 3" class="soft sm">还能聊 {{ g.left }} 轮</span></div>
        </form>
      </div>
    </template>

    <template v-else>
      <div class="talk">
        <p v-if="!g.cards.length" class="soft">把想到的事、画面、看法记在这里，写的时候照着看。</p>
        <ul><li v-for="c in g.cards" :key="c.id"><p>{{ c.text }}</p><button class="link sm" :disabled="busy" :aria-label="`删掉：${c.text}`" @click="drop(c.id)">删掉</button></li></ul>
      </div>
      <form class="send" @submit.prevent="add"><ElInput v-model="card" type="textarea" :autosize="{ minRows: 2, maxRows: 5 }" maxlength="200" placeholder="用自己的话记一条" aria-label="用自己的话记一条" /><div><button class="b min go" :disabled="busy || !card.trim()">记下</button></div></form>
    </template>
  </section>
</template>

<style scoped>
.gp { display: flex; flex-direction: column; min-height: 0; height: 100%; background: var(--card); border-left: 1px solid var(--line); padding: 14px 16px; gap: 12px; }
.talk { flex: 1; min-height: 0; overflow: auto; display: flex; flex-direction: column; gap: 14px; }
.me { align-self: flex-end; max-width: 88%; display: grid; justify-items: end; gap: 2px; }
.me p { background: var(--pale); padding: 8px 13px; border-radius: 13px 13px 3px 13px; white-space: pre-wrap; overflow-wrap: anywhere; }
.it { display: grid; gap: 8px; max-width: 96%; } .it > p { font: 19px/1.6 var(--kai); white-space: pre-wrap; }
.care { background: var(--redbg); border-radius: 12px; padding: 12px 14px; } .care > p { font: inherit; }
.send { display: grid; gap: 8px; justify-items: start; } .send form, .send :deep(.el-textarea) { width: 100%; } .send form { display: grid; gap: 8px; }
.send > .b { white-space: normal; text-align: left; }
ul { display: grid; } li { display: flex; gap: 12px; justify-content: space-between; align-items: start; padding: 10px 0; border-bottom: 1px solid var(--line); }
li p { font: 19px/1.5 var(--kai); white-space: pre-wrap; overflow-wrap: anywhere; } li button { white-space: nowrap; }
@media (max-width: 640px) { .gp { border: 0; border-radius: 14px; height: auto; } .talk { max-height: 50vh; } }
</style>
