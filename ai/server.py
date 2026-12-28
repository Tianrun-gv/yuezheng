"""阅证的 AI 服务。只给本机的 Java 后端调用，不存数据、不管权限。

python -m ai.server             实时评阅，用本机模型
python -m ai.server --replay    回放 demo/ 里录好的真实评分，不需要显卡
python -m ai.server --record    用本机模型重新录制示例；YZ_DEVICE=Vulkan1 可以改用核显
"""
import argparse, base64, hashlib, hmac, json, os, sys, threading, time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(ROOT))
from ai import ocr
from grader import recheck, rules
from guide import agent

DEMO, TOPICS = ROOT / "demo", ROOT / "data" / "topics"
MAX_BODY, SPEED = 5 * 1024 * 1024, 4  # 回放按 4 倍速
LIMIT = float(os.environ.get("YZ_REPLAY_SECONDS", 8))  # 回放一篇最多几秒，测试时设成 0
GRADES = tuple(rules.GRADES)


class Problem(Exception):
    def __init__(self, status, message):
        super().__init__(message)
        self.status = status


def sha(*parts):
    return hashlib.sha256("\0".join(parts).encode("utf-8")).hexdigest()


def topic_hash(t):
    """题目里会影响评分的部分。变了以后，旧录制和旧审题卡都对不上。"""
    keep = [t[k] for k in ("genre", "min_chars", "material", "requirements")] + [[e["title"], e["text"], e["grade"]] for e in t.get("exemplars") or []]
    return sha(json.dumps(keep, ensure_ascii=False))


def fix_key(b):
    return sha(*(b[v][k] for v in ("old", "new") for k in ("title", "text")), *(a[k] for a in b["advice"] for k in ("problem", "suggestion", "quote")))


def load(path):
    return json.loads(Path(path).read_text(encoding="utf-8"))


def meta(mode, model, guide=None):
    return dict(mode=mode, themes=agent.THEMES, guide=guide or {}, model=model, dims=rules.DIMS, rubric=rules.RUBRIC, deductions=rules.DEDUCTIONS,
                bands={g: [s for s in range(20, -1, -1) if rules.grade_of(s) == g] for g in GRADES})


class Live:
    mode = "live"

    def __init__(self, client, model):
        self.client, self.model, self.busy = client, model, threading.Lock()  # 显卡只够同时评一篇
        self.talk = threading.Semaphore(2)  # 引导很短，不等评分，但最多同时两个
        self.eyes, self.checker = threading.Lock(), None  # 识别一次一页

    def read(self, jpeg):
        with self.eyes:
            if not self.checker:
                try:
                    if not ocr.engine_ready():
                        raise ImportError
                    self.checker = ocr.Checker()
                except ImportError:
                    raise Problem(409, "这台电脑还没有装手写识别，请直接输入文字")
            try:
                return ocr.read(self.client, self.checker, jpeg)
            except ocr.Unreadable as e:
                raise Problem(422, str(e))

    def analyze(self, topic):
        from grader import pipeline
        with self.busy:
            card = pipeline.analyze_topic(self.client, topic)
        if not card:
            raise Problem(502, "这次没有写出审题卡，可以再试一次")
        return dict(card=card, topic_hash=topic_hash(topic), model=self.model)

    def grade(self, b, emit):
        from grader import evidence, pipeline
        topic, essay, card = b["topic"], b["essay"], b.get("card")
        with self.busy:
            client = self.client.with_seed(self.client.seed + b["seed"]) if b.get("seed") else self.client
            draft = pipeline.grade(client, topic, card, essay, lambda s: emit(dict(type="step", **s)), note=b.get("note") or "")
            emit(dict(type="draft", draft=draft))
            if any(f["code"] == "off_topic" for f in draft["flags"]):
                emit(dict(type="review_start"))
                emit(dict(type="review", review=evidence.second_look(client, topic, card, essay, b.get("past") or (), lambda s: emit(dict(type="review_step", **s)))))

    def recheck(self, b):
        with self.busy:
            return recheck.recheck(self.client, b["old"], b["new"], b["advice"])

    def guide(self, b):
        with self.talk:
            return agent.reply(self.client, b)


class Replay:
    mode = "replay"

    def __init__(self, demo=DEMO):
        self.model, self.grades, self.cards, self.talks = "", {}, {}, {}
        self.pages = {p["image_hash"]: p for p in map(load, sorted(demo.glob("photo-*.json")))}
        for f in sorted(demo.glob("rec-*.json")):
            r = load(f)
            self.grades[r["topic_hash"], r["essay_hash"]] = r
            self.model = r["model"]
        for f in sorted(demo.glob("card-*.json")):
            c = load(f)
            self.cards[c["topic_hash"]] = c

        self.fixes = {r["key"]: r["found"] for r in map(load, sorted(demo.glob("recheck-*.json")))}
        for f in sorted(demo.glob("guide-*.json")):
            g = load(f)
            self.talks[g["topic_hash"]] = g["turns"]

    def read(self, jpeg):
        p = self.pages.get(hashlib.sha256(jpeg).hexdigest())
        if not p:
            raise Problem(409, "演示模式没有连接模型，只能识别示例照片")
        time.sleep(min(2, LIMIT))
        return p["found"]

    def recheck(self, b):
        """没录过的，只列出代码比出来的改动，结论留给老师。"""
        return self.fixes.get(fix_key(b)) or recheck.recheck(None, b["old"], b["new"], b["advice"])

    def guide(self, b):
        """照录好的对话往下走。学生说了别的，就如实说没有模型。"""
        said = [m["text"] for m in b["messages"] if m["who"] == "student"]
        if agent.needs_care(said[-1]):
            return agent.reply(None, b)
        turns = self.talks.get(topic_hash(b["topic"])) or []
        if said != [t["student"] for t in turns[:len(said)]]:
            raise Problem(409, "演示模式没有连接模型，只能看录好的对话")
        r = dict(turns[len(said) - 1]["reply"])
        if r["ref"]:  # 录的是名字，编号各个库不一样
            row = next((x for x in b["texts" if r["ref"]["kind"] == "text" else "news"] if x["title"] == r["ref"]["title"]), None)
            if not row:
                raise Problem(409, "录制里用的素材现在没有启用，请老师在素材里启用")
            r["ref"] = dict(kind=r["ref"]["kind"], id=row["id"])
        time.sleep(min(1.5, LIMIT))
        return r

    def analyze(self, topic):
        c = self.cards.get(topic_hash(topic))
        if not c:
            raise Problem(409, "演示模式没有连接模型，审题卡可以自己写")
        return dict(card=c["card"], topic_hash=c["topic_hash"], model=c["model"])

    def grade(self, b, emit):
        r = None if b.get("seed") else self.grades.get((topic_hash(b["topic"]), sha(b["essay"]["title"], b["essay"]["text"])))
        if not r:
            raise Problem(409, "演示模式没有连接模型，这篇也没有录制过，请老师自己打分")
        steps = r["draft"]["steps"]
        end = max([s["seconds"] for s in steps] or [0])
        rate, at = min(1 / SPEED, LIMIT / end) if end else 0, 0
        for s in steps:
            time.sleep(max(0, s["seconds"] - at) * rate)
            at = max(at, s["seconds"])
            emit(dict(type="step", **s))
        emit(dict(type="draft", draft=r["draft"], recorded_at=r["recorded_at"]))
        if r.get("review"):
            emit(dict(type="review_start"))
            for s in r["review"]["trace"]:
                emit(dict(type="review_step", **s))
            emit(dict(type="review", review=r["review"]))


class Handler(BaseHTTPRequestHandler):
    desk, key = None, ""
    protocol_version = "HTTP/1.0"  # 流式输出靠断开连接表示结束

    def log_message(self, *args):
        pass

    def _json(self, data, status=200):
        raw = json.dumps(data, ensure_ascii=False).encode("utf-8")
        self.send_response(status)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(raw)))
        self.end_headers()
        self.wfile.write(raw)

    def do_GET(self):
        self._safe(lambda: self._json(meta(self.desk.mode, self.desk.model, {h: [t["student"] for t in x] for h, x in getattr(self.desk, "talks", {}).items()})) if self.path == "/meta" else self._none())

    def do_POST(self):
        self._safe(self._post)

    def _none(self):
        raise Problem(404, "没有这个接口")

    def _safe(self, run):
        try:
            if not hmac.compare_digest(self.headers.get("X-Key") or "", self.key):
                raise Problem(403, "只接受阅证后端调用")
            run()
        except Problem as e:
            self._json(dict(error=str(e)), e.status)
        except (KeyError, TypeError, ValueError) as e:
            self._json(dict(error=f"请求的内容不对：{type(e).__name__} {e}"), 400)
        except (ConnectionError, TimeoutError):
            pass

    def _post(self):
        size = int(self.headers.get("Content-Length") or 0)
        if not 0 < size <= MAX_BODY:
            raise Problem(413, "内容太大或为空")
        b = json.loads(self.rfile.read(size))
        if self.path == "/inspect":
            return self._json(rules.inspect(b["topic"], b["essay"]))
        if self.path == "/settle":
            s = rules.settle(b["scores"], b["rules"], b["typo_count"], b["punct"])
            return self._json(dict(s, grades={d: rules.grade_of(v) for d, v in s["scores"].items()}))
        if self.path == "/topic-hash":
            return self._json(dict(topic_hash=topic_hash(b)))
        if self.path == "/analyze":
            return self._json(self.desk.analyze(b))
        if self.path == "/read":
            return self._json(self.desk.read(base64.b64decode(b["image"], validate=True)))
        if self.path == "/recheck":
            return self._json(self.desk.recheck(b))
        if self.path == "/guide":
            return self._json(self.desk.guide(b))
        if self.path == "/grade":
            return self._grade(b)
        self._none()

    def _grade(self, b):
        """一行一个 JSON，边评边发。开始发送以后出错，就用 error 行告诉后端。"""
        started = False

        def emit(row):
            nonlocal started
            if not started:
                self.send_response(200)
                self.send_header("Content-Type", "application/x-ndjson; charset=utf-8")
                self.end_headers()
                started = True
            self.wfile.write(json.dumps(row, ensure_ascii=False).encode("utf-8") + b"\n")
            self.wfile.flush()
        try:
            self.desk.grade(b, emit)
            emit(dict(type="end"))
        except ConnectionError:
            raise
        except Exception as e:
            if not started:
                raise
            emit(dict(type="error", error=f"{type(e).__name__}: {e}"))


class Server(ThreadingHTTPServer):
    allow_reuse_address = False
    daemon_threads = True


def make_server(desk, port, key):
    return Server(("127.0.0.1", port), type("Bound", (Handler,), dict(desk=desk, key=key)))


def dump(path, data):
    path.write_text(json.dumps(data, ensure_ascii=False, indent=1), encoding="utf-8", newline="\n")


def record(live, only):
    now = lambda: time.strftime("%Y-%m-%dT%H:%M:%S%z")
    for e in load(DEMO / "essays.json") + load(DEMO / "history.json")["essays"]:
        if only and e["id"] not in only:
            continue
        topic = load(TOPICS / f"{e['topic']}.json")
        h, path = topic_hash(topic), DEMO / f"card-{e['topic']}.json"
        if not path.exists() or load(path)["topic_hash"] != h:
            dump(path, dict(topic=e["topic"], recorded_at=now(), **live.analyze(topic)))
        out = {}
        live.grade(dict(topic=topic, essay=dict(title=e["title"], text=e["text"]), card=load(path)["card"]),
                   lambda r: out.update({r["type"]: r}) if r["type"] in ("draft", "review") else print("  ", r.get("name") or r.get("kind") or r["type"], r.get("detail") or r.get("action") or "", flush=True))
        d = out["draft"]["draft"]
        dump(DEMO / f"rec-{e['id']}.json", dict(id=e["id"], topic=e["topic"], topic_hash=h, essay_hash=sha(e["title"], e["text"]), draft=d,
                                               review=(out.get("review") or {}).get("review"), model=live.model, recorded_at=now()))
        print(e["id"], d["status"], d["total"]["final"], [f["code"] for f in d["flags"]], d["seconds"], flush=True)


def record_fixes(live, only):
    """每一篇第二版，对照第一版录制时的建议核对一遍。"""
    essays = load(DEMO / "history.json")["essays"]
    for e in essays:
        old = next((x for x in essays if (x["topic"], x["student"], x["n"]) == (e["topic"], e["student"], e["n"] - 1)), None)
        if not old or only and e["id"] not in only:
            continue
        b = dict(old=dict(title=old["title"], text=old["text"]), new=dict(title=e["title"], text=e["text"]),
                 advice=load(DEMO / f"rec-{old['id']}.json")["draft"]["advice"])
        found = live.recheck(b)
        dump(DEMO / f"recheck-{e['id']}.json", dict(id=e["id"], key=fix_key(b), advice=b["advice"], found=found, model=live.model, recorded_at=time.strftime("%Y-%m-%dT%H:%M:%S%z")))
        print(e["id"], [g["state"] for g in found["items"]], flush=True)


def record_guide(live):
    """按 demo/guide-T07.json 里学生的话，从头录一遍引导对话。素材用内置的，算全部学过。"""
    path = DEMO / "guide-T07.json"
    script = DEMO.parent / "runs" / "guide-T07-new.json"  # 要换学生的话，就放这里
    said = [t["student"] for t in load(script if script.exists() else path)["turns"]]
    topic = {k: v for k, v in load(TOPICS / "T07.json").items() if k in ("material", "requirements", "genre", "min_chars")}
    texts = [dict(t, id=i) for i, t in enumerate(reversed(agent.load_texts(ROOT / "data" / "materials" / "texts.txt")))]
    news = [dict(id=i, title=r[0], themes=r[2].split()) for i, r in enumerate(load(DEMO / "news.json")["rows"]) if r[3]]
    messages, turns = [], []
    for s in said:
        messages.append(dict(who="student", text=s))
        r = live.guide(dict(topic=topic, messages=messages, texts=texts, news=news))
        kept = dict(r)
        if r["ref"]:
            title = next(x["title"] for x in (texts if r["ref"]["kind"] == "text" else news) if x["id"] == r["ref"]["id"])
            kept["ref"] = dict(kind=r["ref"]["kind"], title=title)
            r["ref"]["title"] = title
        messages.append(dict(who="guide", text=r["text"], question=r["question"], ref=r["ref"], steps=r["steps"]))
        turns.append(dict(student=s, reply=kept))
        print("学生：", s, "\n引导：", kept["ref"] or "", r["text"], f"（{r['seconds']} 秒）", flush=True)
    dump(path, dict(topic="T07", topic_hash=topic_hash(topic), model=live.model, recorded_at=time.strftime("%Y-%m-%dT%H:%M:%S%z"), turns=turns))


def main():
    for s in (sys.stdout, sys.stderr):
        s.reconfigure(errors="replace")
    p = argparse.ArgumentParser(description="阅证 AI 服务")
    how = p.add_mutually_exclusive_group()
    how.add_argument("--replay", action="store_true")
    how.add_argument("--record", nargs="*", metavar="E1")
    how.add_argument("--record-guide", action="store_true", help="重新录引导对话")
    p.add_argument("--port", type=int, default=8792)
    a = p.parse_args()
    key = os.environ.get("YZ_AI_KEY", "")
    if a.record is None and not a.record_guide and len(key) < 16:
        raise SystemExit("请用 start.cmd 启动，它会给后端和 AI 服务生成同一把钥匙（YZ_AI_KEY）")

    def serve(desk):
        server = make_server(desk, a.port, key)
        print(f"AI 服务已就绪，{desk.mode}，端口 {server.server_address[1]}", flush=True)
        try:
            server.serve_forever()
        except KeyboardInterrupt:
            pass
    if a.replay:
        return serve(Replay())
    from grader import engine
    (ROOT / "runs").mkdir(exist_ok=True)
    try:
        with engine.engine(ROOT / "runs" / "engine.log") as client:
            live = Live(client, engine.MODEL)
            record_guide(live) if a.record_guide else (record(live, a.record), record_fixes(live, a.record)) if a.record is not None else serve(live)
    except (OSError, RuntimeError, TimeoutError) as e:
        raise SystemExit(f"模型没有启动成功：{e}\n没有显卡时，可以用演示模式。")


if __name__ == "__main__":
    main()
