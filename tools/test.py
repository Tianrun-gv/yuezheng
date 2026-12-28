"""跑全部测试：Python、前端、后端（H2 和 MySQL 各一遍，同一组用例）。能同时跑的同时跑。"""
import os, re, shutil, subprocess, sys, tempfile
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
sys.path[:0] = [str(ROOT), str(ROOT / "tools")]
import local_mysql
from start import find_java

ENV = {**os.environ, "PYTHONUTF8": "1", "YZ_PYTHON": sys.executable, "JAVA_HOME": str(find_java().parent.parent)}
MVN = [str(next((ROOT / "runtime" / "tools").glob("apache-maven-*/bin/mvn.cmd"))), "-B", f"-Dmaven.repo.local={ROOT / 'runtime' / 'm2'}", "-f", str(ROOT / "backend" / "pom.xml")]


def run(name, cmd, cwd=ROOT, **env):
    r = subprocess.run(cmd, cwd=cwd, env={**ENV, **env}, capture_output=True, text=True, encoding="utf-8", errors="replace")
    out = r.stdout + r.stderr
    count = re.findall(r"Tests run: \d+[^\n]*|Ran \d+ tests?[^\n]*|Tests +\d+ passed[^\n]*", re.sub(r"\x1b\[[0-9;]*m", "", out))
    print(f"{'通过' if r.returncode == 0 else '没过'}  {name}  {count[-1] if count else ''}", flush=True)
    if r.returncode:
        print("\n".join([x for x in out.splitlines() if re.search(r"ERROR|FAIL|Error|expected|assert", x)][:40]))
    return r.returncode == 0


def mysql_tests():
    folder = Path(tempfile.mkdtemp(prefix="yz-mysql-"))
    p, port, password = local_mysql.start(folder / "db")
    try:
        return run("后端，MySQL", MVN + ["surefire:test", "-Dsurefire.reportNameSuffix=mysql"], YZ_TEST_MYSQL=f"jdbc:mysql://127.0.0.1:{port}/yuezheng?characterEncoding=utf8&connectionTimeZone=LOCAL",
                   YZ_TEST_MYSQL_USER="yuezheng", YZ_TEST_MYSQL_PASSWORD=password)
    finally:
        local_mysql.stop(p, port, password)
        shutil.rmtree(folder, ignore_errors=True)


def main():
    if not run("后端编译", MVN + ["-q", "test-compile"]):
        raise SystemExit(1)
    npx = shutil.which("npx")
    jobs = [lambda: run("评分流程", [sys.executable, "-B", "-m", "unittest", "tests.test_grader", "tests.test_review", "tests.test_ai", "tests.test_guide", "tests.test_ocr"]),
            lambda: run("前端类型", [npx, "vue-tsc", "--noEmit"], ROOT / "frontend"), lambda: run("前端", [npx, "vitest", "run"], ROOT / "frontend"),
            lambda: run("后端，H2", MVN + ["surefire:test", "-Dsurefire.reportNameSuffix=h2"]), mysql_tests]
    with ThreadPoolExecutor(3) as pool:
        ok = [f.result() for f in [pool.submit(j) for j in jobs]]
    raise SystemExit(0 if all(ok) else 1)


if __name__ == "__main__":
    main()
