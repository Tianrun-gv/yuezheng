"""备份和恢复正式使用的 MySQL 数据。先关掉阅证再运行。

  python -B tools/backup.py               备份到 data/backup/
  python -B tools/backup.py --restore 文件  用备份换掉现在的数据，换之前会先自动备份一次
"""
import argparse, os, subprocess, sys, time
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(ROOT / "tools"))
import local_mysql


def main():
    sys.stdout.reconfigure(errors="replace")
    p = argparse.ArgumentParser(description="备份或恢复")
    p.add_argument("--restore", type=Path)
    p.add_argument("--data", type=Path, default=ROOT / "data" / "mysql", help=argparse.SUPPRESS)
    a = p.parse_args()
    if not (a.data / "data").exists():
        raise SystemExit("还没有正式使用过，没有数据可以备份")
    if a.restore and not a.restore.is_file():
        raise SystemExit(f"没有找到 {a.restore}")
    server = local_mysql.start(a.data)
    _, port, password = server
    env, to = {**os.environ, "MYSQL_PWD": password}, ["-h127.0.0.1", f"-P{port}", "-uyuezheng", "--default-character-set=utf8mb4"]
    tool = lambda name: str(local_mysql.HOMES[-1] / "bin" / name)
    try:
        out = a.data.parent / "backup" / f"yuezheng-{time.strftime('%Y%m%d-%H%M%S')}.sql"
        out.parent.mkdir(exist_ok=True)
        half = out.with_suffix(".part")  # 写完才改名，中断了不会留下看着像好的备份
        with open(half, "wb") as f:
            subprocess.run([tool("mysqldump.exe"), "--no-defaults", *to, "--single-transaction", "--no-tablespaces", "yuezheng"], env=env, stdout=f, check=True)
        half.rename(out)
        print(f"已备份到 {out}")
        if a.restore:
            sql = subprocess.run([tool("mysql.exe"), "--no-defaults", *to, "-e", "DROP DATABASE yuezheng; CREATE DATABASE yuezheng"], env=env)
            with open(a.restore, "rb") as f:
                ok = sql.returncode == 0 and subprocess.run([tool("mysql.exe"), "--no-defaults", *to, "yuezheng"], env=env, stdin=f).returncode == 0
            if not ok:
                raise SystemExit(f"恢复没有成功，刚才的数据在 {out}，可以用它再恢复一次")
            print(f"已恢复成 {a.restore}")
    finally:
        local_mysql.stop(*server)


if __name__ == "__main__":
    main()
