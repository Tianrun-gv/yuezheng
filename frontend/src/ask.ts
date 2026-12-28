import { ElMessage, ElMessageBox } from "element-plus";
import { ref } from "vue";

/** 执行一个操作，出错就提示。返回是否成功；进行中 busy 为真，防止重复点。 */
export function useAct() {
  const busy = ref(false);
  async function act(run: () => Promise<unknown>, done = "") {
    if (busy.value) return false;
    busy.value = true;
    try {
      await run();
      if (done) ElMessage.success(done);
      return true;
    } catch (e) {
      ElMessage.error({ message: (e as Error).message, duration: 5000 });
      return false;
    } finally {
      busy.value = false;
    }
  }
  return { busy, act };
}

export const sure = (text: string, yes: string) =>
  ElMessageBox.confirm(text, { confirmButtonText: yes, cancelButtonText: "取消" }).then(() => true, () => false);
