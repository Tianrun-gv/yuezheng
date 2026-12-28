"""启动阅证：AI 服务 + Java 后端（页面也由它提供）。关掉这个窗口就全部停下。"""
import argparse, os, re, secrets, shutil, socket, subprocess, sys, time, urllib.request, webbrowser, zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
sys.path[:0] = [str(ROOT), str(ROOT / "tools")]
import local_mysql

JAR, DIST = ROOT / "backend" / "target" / "yuezheng.jar", ROOT / "frontend" / "dist" / "index.html"


def find_java():
    homes = [os.environ.get("YZ_JDK"), os.environ.get("JAVA_HOME")]
    if shutil.which("java"):
        homes.append(Path(shutil.which("java")).resolve().parent.parent)
    homes += sorted(Path(os.environ.get("ProgramFiles", "C:/Program Files")).glob("*/jdk*"), reverse=True)  # 常见的安装位置
    for home in homes:
        java = Path(home or "-") / "bin" / "java.exe"
        if java.exists():
            v = re.search(r'version "(\d+)', subprocess.run([str(java), "-version"], capture_output=True, text=True).stderr)
            if v and int(v[1]) >= 17:
                return java
    raise SystemExit("需要 JDK 17 或更新的版本。装好还是找不到时，把环境变量 YZ_JDK 设成它的目录")


def newer(folder, than):
    return not than.exists() or any(f.stat().st_mtime > than.stat().st_mtime for f in folder.rglob("*") if f.is_file())


def whole(jar):
    """构建到一半被打断（比如阅证还开着，文件被占用），会留下一个不带依赖的 jar，要重新构建。"""
    try:
        with zipfile.ZipFile(jar) as z:
            return any(n.startswith("BOOT-INF/lib/") for n in z.namelist())
    except (OSError, zipfile.BadZipFile):
        return False


def build(java):
    """源码比成品新，才重新构建。"""
    if newer(ROOT / "frontend" / "src", DIST):
        print("正在构建页面……", flush=True)
        npm = shutil.which("npm")
        if not npm:
            raise SystemExit("第一次运行要构建页面，需要先装 Node.js 20 或更新的版本")
        if not (ROOT / "frontend" / "node_modules").exists():
            subprocess.run([npm, "ci", "--no-fund", "--no-audit"], cwd=ROOT / "frontend", check=True)
        subprocess.run([npm, "run", "build"], cwd=ROOT / "frontend", check=True, stdout=subprocess.DEVNULL)
    if newer(ROOT / "backend" / "src", JAR) or not whole(JAR):
        print("正在构建后端……", flush=True)
        mvn = next((ROOT / "runtime" / "tools").glob("apache-maven-*/bin/mvn.cmd"), None) or shutil.which("mvn")
        if not mvn:
            raise SystemExit("第一次运行要构建后端，需要 Maven 3.9：装好后让 mvn 能在命令行里用，或者解压到 runtime/tools")
        subprocess.run([str(mvn), "-q", "-B", "-DskipTests", f"-Dmaven.repo.local={ROOT / 'runtime' / 'm2'}", "-f", str(ROOT / "backend" / "pom.xml"), "package"],
                       env={**os.environ, "JAVA_HOME": str(java.parent.parent)})
        if not whole(JAR):
            raise SystemExit("后端没有构建成功。如果阅证正开着，请先关掉再试")


def die_together():
    """放进一个作业对象，这个进程不管怎么结束，子进程都跟着结束。"""
    import ctypes
    from ctypes import wintypes as w
    k = ctypes.WinDLL("kernel32")
    k.CreateJobObjectW.restype = k.GetCurrentProcess.restype = w.HANDLE
    k.SetInformationJobObject.argtypes = [w.HANDLE, ctypes.c_int, ctypes.c_void_p, w.DWORD]
    k.AssignProcessToJobObject.argtypes = [w.HANDLE, w.HANDLE]
    job = k.CreateJobObjectW(None, None)
    info = (ctypes.c_ulonglong * 18)()
    info[2] = 0x2000  # JOB_OBJECT_LIMIT_KILL_ON_JOB_CLOSE，在结构体第 16 字节
    if not (k.SetInformationJobObject(job, 9, info, 144) and k.AssignProcessToJobObject(job, k.GetCurrentProcess())):
        print("提醒：如果直接关窗口，请确认 java 和 python 也退出了")
    return job


def main():
    for s in (sys.stdout, sys.stderr):
        s.reconfigure(errors="replace")
    p = argparse.ArgumentParser(description="启动阅证")
    p.add_argument("--replay", action="store_true", help="回放录制，不需要显卡")
    p.add_argument("--mysql", action="store_true", help="正式使用：MySQL，不带演示账号")
    p.add_argument("--port", type=int, default=8790)
    p.add_argument("--no-open", action="store_true", help="不自动打开浏览器")
    a = p.parse_args()
    if sys.version_info < (3, 10):
        raise SystemExit("需要 Python 3.10 或更新的版本")
    with socket.socket() as probe:
        if probe.connect_ex(("127.0.0.1", a.port)) == 0:
            raise SystemExit(f"端口 {a.port} 被占用了。换一个再试，例如加上 --port {a.port + 10}")
    java = find_java()
    build(java)
    job = die_together()  # noqa: F841 要一直拿着，不能被回收
    env = {**os.environ, "PYTHONUTF8": "1", "YZ_HOME": str(ROOT), "YZ_PORT": str(a.port), "YZ_AI_KEY": secrets.token_urlsafe(32),
           "YZ_DB": os.environ.get("YZ_DB") or ("replay" if a.replay else "live"), "YZ_DEMO": "false" if a.mysql else "true"}
    ai_port, mysql = local_mysql.free_port(), None
    env["YZ_AI_URL"] = f"http://127.0.0.1:{ai_port}"
    if a.mysql:
        env["SPRING_PROFILES_ACTIVE"] = "mysql"
        if "YZ_MYSQL_HOST" not in env:
            print("正在启动 MySQL……", flush=True)
            mysql = local_mysql.start(ROOT / "data" / "mysql")
            env.update(YZ_MYSQL_HOST=f"127.0.0.1:{mysql[1]}", YZ_MYSQL_PASSWORD=mysql[2])
    (ROOT / "data" / "db").mkdir(parents=True, exist_ok=True)
    ai = subprocess.Popen([sys.executable, "-B", "-m", "ai.server", "--port", str(ai_port)] + ["--replay"] * a.replay, cwd=ROOT, env=env)
    web = None
    try:
        print("正在启动……" if a.replay else "正在载入模型，大约半分钟……", flush=True)
        wait(ai, f"http://127.0.0.1:{ai_port}/meta", 300, "AI 服务")
        web = subprocess.Popen([str(java), "-Dfile.encoding=UTF-8", "-jar", str(JAR), "--logging.level.root=WARN"], cwd=ROOT, env=env)
        url = f"http://127.0.0.1:{a.port}"
        wait(web, url + "/api/me", 90, "后端")
        print(f"\n阅证已就绪：{url}\n用完后按 Ctrl+C，或直接关掉这个窗口。", flush=True)
        if not a.no_open:
            webbrowser.open(url)
        while ai.poll() is None and web.poll() is None:
            time.sleep(1)
        raise SystemExit("有一个服务停了，请看上面的提示")
    except KeyboardInterrupt:
        print("正在关闭……")
    finally:
        for x in (web, ai):
            if x and x.poll() is None:
                x.terminate()
                x.wait(15)
        if mysql:
            local_mysql.stop(*mysql)


def wait(process, url, seconds, name):
    for _ in range(seconds * 5):
        if process.poll() is not None:
            raise SystemExit(f"{name}没有启动成功，请看上面的提示")
        try:
            urllib.request.urlopen(url, timeout=2)
            return
        except urllib.error.HTTPError:
            return  # 有回应就说明起来了
        except OSError:
            time.sleep(0.2)
    raise SystemExit(f"{name}等了 {seconds} 秒还没有就绪")


if __name__ == "__main__":
    main()
