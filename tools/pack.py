"""打一个演示包：已经构建好，只要有 JDK 17 和 Python 3.10 就能看，不需要显卡、Node、Maven，也不用联网。"""
import sys, time, zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
sys.path[:0] = [str(ROOT), str(ROOT / "tools")]
from start import build, find_java

# 只放回放用得到的。数据库、真实学生作文、评测记录都不在里面
TAKE = ["start.cmd", "tools/start.py", "tools/local_mysql.py", "ai/*.py", "grader/*.py", "guide/*.py", "demo/*.json", "data/topics/*.json", "data/materials/*.txt",
        "frontend/dist/**/*", "backend/target/yuezheng.jar", "docs/部署说明.md", "docs/演示脚本.md"]


def main():
    sys.stdout.reconfigure(errors="replace")
    build(find_java())
    out = ROOT / "runs" / f"阅证-演示包-{time.strftime('%Y%m%d')}.zip"
    out.parent.mkdir(exist_ok=True)
    with zipfile.ZipFile(out, "w", zipfile.ZIP_DEFLATED) as z:
        for pattern in TAKE:
            files = [f for f in sorted(ROOT.glob(pattern)) if f.is_file()]
            if not files:
                raise SystemExit(f"缺少 {pattern}")
            for f in files:
                z.write(f, "yuezheng/" + f.relative_to(ROOT).as_posix())
    print(f"{out}，{out.stat().st_size / 1e6:.0f} MB")


if __name__ == "__main__":
    main()
