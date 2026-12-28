"""在本机跑一个只给阅证用的 MySQL，数据和密码都在 data/ 下，不装成系统服务。"""
import os, secrets, socket, subprocess, time
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
HOMES = sorted((ROOT / "runtime" / "tools").glob("mysql-*-winx64"))


def free_port():
    with socket.socket() as s:
        s.bind(("127.0.0.1", 0))
        return s.getsockname()[1]


def start(folder, port=0):
    """返回 (进程, 端口, 密码)。第一次会初始化，建好 yuezheng 库和同名账号。"""
    if not HOMES:
        raise SystemExit("runtime/tools 里没有 MySQL。请从 dev.mysql.com 下载 8.4 的 ZIP 版解压到那里，或者用 YZ_MYSQL_HOST 等环境变量连已有的数据库")
    folder, home = Path(folder).resolve(), HOMES[-1]
    data, secret, log = folder / "data", folder / "password.txt", folder / "mysql.log"
    base = [str(home / "bin" / "mysqld.exe"), "--no-defaults", f"--basedir={home}", f"--datadir={data}", f"--log-error={log}",
            "--character-set-server=utf8mb4", "--mysqlx=OFF", "--skip-log-bin"]
    if not data.exists():
        folder.mkdir(parents=True, exist_ok=True)
        subprocess.run(base + ["--initialize-insecure"], check=True)
        secret.write_text(secrets.token_urlsafe(24), encoding="utf-8")
    password = secret.read_text(encoding="utf-8").strip()
    init = folder / "init.sql"
    init.write_text(f"ALTER USER 'root'@'localhost' IDENTIFIED BY '{password}';\nCREATE DATABASE IF NOT EXISTS yuezheng;\n"
                    f"CREATE USER IF NOT EXISTS 'yuezheng'@'localhost' IDENTIFIED BY '{password}';\nGRANT ALL ON yuezheng.* TO 'yuezheng'@'localhost';\n", encoding="utf-8")
    port = port or free_port()
    p = subprocess.Popen(base + [f"--port={port}", "--bind-address=127.0.0.1", f"--init-file={init}"])
    for _ in range(600):
        if p.poll() is not None:
            raise SystemExit(f"MySQL 没有启动成功，原因见 {log}")
        # 端口通了不等于初始化文件读完了，能用普通账号登录才算好；太早删文件，MySQL 会自己退出
        if admin("status", port, password, "yuezheng"):
            break
        time.sleep(0.2)
    else:
        p.terminate()
        raise SystemExit(f"MySQL 等了很久也没有准备好，原因见 {log}")
    init.unlink(missing_ok=True)
    return p, port, password


def admin(what, port, password, user="root"):
    r = subprocess.run([str(HOMES[-1] / "bin" / "mysqladmin.exe"), "--no-defaults", "-h127.0.0.1", f"-P{port}", f"-u{user}", "--connect-timeout=2", what],
                       env={**os.environ, "MYSQL_PWD": password}, capture_output=True)
    return r.returncode == 0


def stop(p, port, password):
    """正常关闭，让它把数据写完。"""
    if not admin("shutdown", port, password):
        p.terminate()
    p.wait(30)
