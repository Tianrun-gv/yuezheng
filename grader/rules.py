"""高考评分里能用代码算准的部分。依据：论文附录 A。这里不调用模型。"""
import re

DIMS = ("内容", "表达", "发展等级")
GRADES = {"一等": (16, 20), "二等": (11, 15), "三等": (6, 10), "四等": (0, 5)}
RUBRIC = {
    "内容": {
        "一等": "符合题意、中心突出、内容充实、思想健康、感情真挚",
        "二等": "符合题意、主题明确、内容较充实、思想健康、感情真实",
        "三等": "基本符合题意、中心基本明确、内容单薄、思想基本健康、感情基本真实",
        "四等": "偏离题意、中心不明确、内容不当、思想不健康、感情虚假"},
    "表达": {
        "一等": "符合文体要求、结构严谨、语言流畅",
        "二等": "符合文体要求、结构完整、语言通顺",
        "三等": "基本符合文体要求、结构基本完整、语言基本通顺",
        "四等": "不符合文体要求、结构混乱、语言不通顺语病多"},
    "发展等级": {
        "一等": "深刻、丰富、有文采、有创意",
        "二等": "较深刻、较丰富、较有文采、较有创意",
        "三等": "略显深刻、略显丰富、略显文采、略显创意",
        "四等": "个别语句有深意、个别例子较好、个别语句较精彩"},
}
DEDUCTIONS = [
    "错别字：1 个扣 1 分，重复不计，最多扣 5 分",
    "标点：错 3 处以上酌情扣分，由老师判断",
    "字数：每少 50 字扣 1 分",
    "无标题：扣 2 分",
    "不足 400 字：20 分以下评分，不再扣字数分",
    "不足 200 字：10 分以下评分，不再扣字数分",
    "只写一两句话或只写标题：1 到 2 分；空白：0 分",
    "发展等级不能高于基础等级",
]
ONE_OR_TWO_SENTENCES = 60


def count_chars(text):
    """字数含标点，不含空白和标题。"""
    return len(re.sub(r"\s", "", text or ""))


def grade_of(score):
    return next(g for g, (lo, hi) in GRADES.items() if score >= lo)


def inspect(topic, essay):
    n, need = count_chars(essay.get("text")), topic.get("min_chars") or 800
    title = bool((essay.get("title") or "").strip())
    if n == 0 and not title:
        frag = dict(cap=0, text="空白卷，0 分")
    elif n < ONE_OR_TWO_SENTENCES:
        frag = dict(cap=2, text="只写了标题或一两句话，给 1 到 2 分")
    elif n < 200:
        frag = dict(cap=10, text="不足 200 字，按 10 分以下评分，不再扣字数分")
    elif n < 400:
        frag = dict(cap=20, text="不足 400 字，按 20 分以下评分，不再扣字数分")
    else:
        frag = None
    short = max(0, need - n)
    return dict(chars=n, min_chars=need, short_by=short, short_points=0 if frag else short // 50,
                title_missing=not title, title_points=0 if title else 2, typo_points=0, fragment=frag, dev_capped=None)


def settle(scores, rules, typo_count=0, punct_points=0):
    """由三项分数和扣分算总分。模型和老师给的分都走这里，只有这一处会做加减法。"""
    s, notes = {d: int(scores[d]) for d in DIMS}, []
    for d, v in s.items():
        if not 0 <= v <= 20:
            raise ValueError(f"{d} 应在 0 到 20 分之间")
    top = GRADES[grade_of((s["内容"] + s["表达"] + 1) // 2)][1]
    capped = None
    if s["发展等级"] > top:
        capped = {"from": s["发展等级"], "to": top}
        notes.append(f"发展等级不能高于基础等级，由 {s['发展等级']} 分调为 {top} 分")
        s["发展等级"] = top
    typo = min(5, max(0, int(typo_count)))
    base = sum(s.values())
    punct = min(5, max(0, int(punct_points)))  # 标点扣分由老师判断，标准没写上限，这里限 5 分
    deduct = typo + punct + rules["short_points"] + rules["title_points"]
    frag = rules["fragment"]
    # 残篇先压到规定分数以下，再扣标题和错别字，否则扣分会被封顶吃掉
    final = max(0, (min(base, frag["cap"]) if frag else base) - deduct)
    if frag:
        if frag["cap"] == 2:
            final = max(1, final)
        notes.append(frag["text"])
    return dict(base=base, deduct=deduct, final=final, notes=notes, scores=s, typo_points=typo, punct_points=punct, dev_capped=capped)
