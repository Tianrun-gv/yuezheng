"""对照组：论文附录 B 的提示词原样使用，题目、作文、标准、格式拼成一段，由模型一次给出全部分数和总分。
注意：模型是本机 Qwen，不是论文里精调过的 ERNIE，所以这里比的是做法，不是论文系统的成绩。"""
import re, time
from pathlib import Path

from .pipeline import STEM_DIMS, _obj, _s

PROMPT = Path(__file__).with_name("thesis_prompt.txt").read_text(encoding="utf-8")
_item = _obj(解析=_s(160), 等级=dict(type="string", enum=["一等", "二等", "三等", "四等"]), 得分=_s(16))
SCHEMA = _obj(语言能力评价=_obj(内容项=_item, 表达项=_item, 发展等级=_item, 扣分项评定=_obj(解析=_s(160), 扣分=_s(12))),
              STEM素养分析=_obj(**{d: _obj(解析=_s(100), 案例定位=_s(60), 得分=_s(16)) for d in STEM_DIMS}),
              缺点和改进意见=_obj(缺点=_s(120), 改进建议=_s(150), 最终得分=_s(120)))


def num(s):
    m = re.search(r"\d+", s or "")
    return int(m.group()) if m else None


def grade(client, topic, essay):
    t0 = time.perf_counter()
    text = ((essay.get("title") or "") + "\n" + essay["text"]).strip()
    p = PROMPT.replace("<<TOPIC>>", topic["material"] + "\n要求：" + topic["requirements"]).replace("<<ESSAY>>", text)
    out, meta = client.chat([dict(role="user", content=p)], SCHEMA, max_tokens=2200)
    if not out:
        return dict(ok=False, error=meta.get("error"), calls=1, seconds=round(time.perf_counter() - t0, 1))
    L = out["语言能力评价"]
    s = {"内容": num(L["内容项"]["得分"]), "表达": num(L["表达项"]["得分"]), "发展等级": num(L["发展等级"]["得分"])}
    return dict(ok=True, scores=s, deduct=num(L["扣分项评定"]["扣分"]), stem=[num(v["得分"]) for v in out["STEM素养分析"].values()],
                stated=[int(x) for x in re.findall(r"\d+", out["缺点和改进意见"]["最终得分"])], raw=out, calls=1, seconds=round(time.perf_counter() - t0, 1))
