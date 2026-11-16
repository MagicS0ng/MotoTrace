#!/usr/bin/env python3
"""在 Android 模拟器中导入或清理 Debug 演示数据，不修改真实行程。

先构建 ./gradlew assembleDebug，再执行：
  python3 scripts/demo_data.py --serial emulator-5554
  python3 scripts/demo_data.py --serial emulator-5554 --clear

包含 3 条合成路线、9 张原创风景示意图、15 段虚构歌曲信息（无音频）。
导入可重复运行；仅替换固定 DEMO ID 的记录。需要 Android 10+ 模拟器。
"""

import argparse
import os
from pathlib import Path
import shutil
import subprocess
import time
import uuid


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--serial", required=True, help="adb 模拟器序列号，例如 emulator-5554")
    parser.add_argument("--clear", action="store_true", help="仅清理演示行程和对应示意图")
    args = parser.parse_args()
    root = Path(__file__).resolve().parents[1]
    sdk = os.environ.get("ANDROID_HOME") or os.environ.get("ANDROID_SDK_ROOT")
    if not sdk and (root / "local.properties").exists():
        for line in (root / "local.properties").read_text().splitlines():
            if line.startswith("sdk.dir="):
                sdk = line.partition("=")[2].replace("\\:", ":").replace("\\\\", "\\")
    adb = shutil.which("adb") or (str(Path(sdk) / "platform-tools/adb") if sdk else None)
    if not adb:
        parser.error("找不到 adb，请设置 ANDROID_HOME 或将 adb 加入 PATH")

    def run(*command):
        result = subprocess.run([adb, "-s", args.serial, *command],
                                stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True)
        if result.returncode:
            raise SystemExit(result.stdout)
        return result.stdout

    if run("shell", "getprop", "ro.kernel.qemu").strip() != "1":
        parser.error("此脚本仅操作模拟器；拒绝向真实设备导入演示数据")
    if int(run("shell", "getprop", "ro.build.version.sdk").strip()) < 29:
        parser.error("需要 Android 10 或以上的模拟器")
    apk = root / "app/build/outputs/apk/debug/app-debug.apk"
    if not args.clear:
        if not apk.exists():
            parser.error("请先执行 ./gradlew assembleDebug")
        print(run("install", "-r", str(apk)).strip())
    package = "com.mototrace.app"
    run("shell", "run-as", package, "id")  # Reject non-debuggable installations.
    request = uuid.uuid4().hex
    print(run("shell", "am", "start", "-W", "-f", "0x10008000",
              "-n", package + "/.demo.DemoDataActivity", "--es", "request", request,
              "--es", "action", "clear" if args.clear else "seed").strip())
    deadline = time.monotonic() + 45
    while time.monotonic() < deadline:
        output = run("logcat", "-d", "-s", "MotoTraceDemo:I", "*:S")
        result = next((line for line in output.splitlines() if request + ":" in line), None)
        if result:
            print(result.split(request + ":", 1)[1].strip())
            if "FAILED:" in result:
                raise SystemExit(1)
            return
        time.sleep(0.5)
    raise SystemExit("等待结果超时；请查看 adb logcat -s MotoTraceDemo，不要直接重复导入")


if __name__ == "__main__":
    main()
