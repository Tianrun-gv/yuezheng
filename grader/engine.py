"""本地模型的启动与调用。模型只监听本机回环地址，作文不出本机。"""
import contextlib, json, math, os, re, secrets, socket, subprocess, time
from http.client import HTTPConnection, HTTPException
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
SERVER = Path(os.environ.get("YZ_SERVER", ROOT / "runtime" / "vulkan" / "llama-server.exe"))
WEIGHTS = Path(os.environ.get("YZ_MODEL") or next(iter(sorted((ROOT / "runtime" / "model").glob("*.gguf"))), ROOT / "runtime" / "model" / "model.gguf"))
EYES = ROOT / "runtime" / "ocr" / "mmproj-F16.gguf"  # 有这个文件，模型就能看图
MODEL = "Qwen3.5-4B-Q4_K_M"
SLOTS = 4
CONTEXT = 8192  # 每个并发槽位；题目、范文、评分标准和 800 字作文要放得下


def pick_device():
    """编号会随驱动变化，所以按名称选：先独立显卡，再退到第一个可用设备。YZ_DEVICE 可以强制指定。"""
    if os.environ.get("YZ_DEVICE"):
        return os.environ["YZ_DEVICE"]
    out = subprocess.run([str(SERVER), "--list-devices"], cwd=SERVER.parent, capture_output=True, timeout=30,
                         creationflags=getattr(subprocess, "CREATE_NO_WINDOW", 0))
    found = re.findall(r"^\s*(\w+\d+): (.+?) \(", (out.stdout + out.stderr).decode("utf8", "replace"), re.M)
    if not found:
        raise RuntimeError("没有找到可用的显卡，请用回放模式")
    return next((d for d, name in found if re.search("nvidia|radeon rx|arc", name, re.I)), found[0][0])


class Client:
    """temperature 和 seed 固定在 client 上，一个 client 对应一次重复实验。"""

    def __init__(self, port, key, seed=1, temperature=0.3):
        self.port, self.key, self.seed, self.temperature = port, key, seed, temperature

    def with_seed(self, seed, temperature=None):
        return Client(self.port, self.key, seed, self.temperature if temperature is None else temperature)

    def chat(self, messages, schema, max_tokens=700, timeout=600):
        """返回 (解析后的 JSON 或 None, 元数据)。失败不抛出，由上层决定怎么处理。"""
        def parse(choice):
            if choice["finish_reason"] != "stop":
                raise ValueError("输出被截断")
            return json.loads(choice["message"]["content"])
        return self._post(dict(temperature=self.temperature, seed=self.seed, max_tokens=max_tokens, messages=messages,
                               response_format=dict(type="json_object", schema=schema)), parse, timeout)

    def choose(self, messages, letters, timeout=600):
        """不让模型选，而是读它对每个选项的概率，返回 ({字母: 概率}, 元数据)。不带随机性。"""
        def parse(choice):
            p = dict.fromkeys(letters, 0.0)
            for t in choice["logprobs"]["content"][0]["top_logprobs"]:
                k = t["token"].strip()
                if k in p:
                    p[k] += math.exp(t["logprob"])
            total = sum(p.values())
            if total < 0.5:
                raise ValueError("模型没有按选项回答")
            return {k: v / total for k, v in p.items()}
        return self._post(dict(temperature=0, max_tokens=1, logprobs=True, top_logprobs=20, messages=messages), parse, timeout)

    def read(self, prompt, image, max_tokens=2500, timeout=240):
        """看一张图，返回 ([(字, 把握)], 元数据)。image 是 data: 开头的 JPEG。"""
        def parse(choice):
            if choice["finish_reason"] != "stop":
                raise ValueError("输出被截断")
            raw, p = b"", []
            for t in choice["logprobs"]["content"]:  # 一个字可能拆在几个 token 里，按字节对回去
                x = bytes(t["bytes"])
                raw, p = raw + x, p + [math.exp(t["logprob"])] * len(x)
            out, i = [], 0
            for c in raw.decode("utf8"):
                n = len(c.encode("utf8"))
                out.append((c, min(p[i:i + n])))
                i += n
            return out
        content = [dict(type="image_url", image_url=dict(url=image)), dict(type="text", text=prompt)]
        return self._post(dict(temperature=0, max_tokens=max_tokens, logprobs=True, messages=[dict(role="user", content=content)]), parse, timeout)

    def _post(self, body, parse, timeout):
        meta, start, out = dict(tokens=0), time.perf_counter(), None
        conn = HTTPConnection("127.0.0.1", self.port, timeout=timeout)
        try:
            conn.request("POST", "/v1/chat/completions", json.dumps(dict(body, model=MODEL, stream=False), ensure_ascii=False).encode(),
                         {"Content-Type": "application/json", "Authorization": "Bearer " + self.key})
            r = conn.getresponse()
            data = json.loads(r.read())
            if r.status != 200:
                raise ValueError(f"HTTP {r.status}: {str(data)[:200]}")
            meta["tokens"] = data["usage"]["total_tokens"]
            out = parse(data["choices"][0])
        except (OSError, HTTPException, ValueError, KeyError, IndexError, TypeError) as exc:
            meta["error"] = f"{type(exc).__name__}: {exc}"
        finally:
            conn.close()
            meta["seconds"] = round(time.perf_counter() - start, 3)
        return out, meta


@contextlib.contextmanager
def engine(log_path):
    with socket.socket() as s:
        s.bind(("127.0.0.1", 0))
        port = s.getsockname()[1]
    key = secrets.token_hex(24)
    args = [str(SERVER), "-m", str(WEIGHTS), "--alias", MODEL, "--host", "127.0.0.1", "--port", str(port),
            "--offline", "--no-webui", "--no-slots", "--reasoning", "off", "--api-key", key,
            "-dev", pick_device(), "-ngl", "99", "-c", str(CONTEXT * SLOTS), "-np", str(SLOTS)]
    if EYES.exists():
        args += ["--mmproj", str(EYES)]
    with open(log_path, "w", encoding="utf8") as log:
        proc = subprocess.Popen(args, cwd=SERVER.parent, stdout=log, stderr=subprocess.STDOUT,
                                creationflags=getattr(subprocess, "CREATE_NO_WINDOW", 0))
        try:
            for _ in range(240):
                if proc.poll() is not None:
                    raise RuntimeError("llama-server 启动失败，见 " + str(log_path))
                c = HTTPConnection("127.0.0.1", port, timeout=2)
                try:
                    c.request("GET", "/health")
                    if c.getresponse().status == 200:
                        break
                except OSError:
                    pass
                finally:
                    c.close()
                time.sleep(0.5)
            else:
                raise TimeoutError("模型加载超时")
            yield Client(port, key)
        finally:
            if proc.poll() is None:
                proc.terminate()
            proc.wait(timeout=20)
