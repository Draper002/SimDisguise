"""Exercise pairing controls on check-startup.sh's disposable emulator only."""
import os
import re
import subprocess
import sys
import time
import xml.etree.ElementTree as ET


APP = "io.github.draper002.simdisguise"
SYSTEM = "com.android.systemui"
XML = "/data/local/tmp/simdisguise-check.xml"


def shell(*args):
    return subprocess.check_output(["adb", "shell", *map(str, args)], timeout=18,
                                   encoding="utf-8", errors="replace").strip()


def wait_for(check, description, seconds=20):
    deadline = time.monotonic() + seconds
    while True:
        result = check()
        if result:
            return result
        if time.monotonic() >= deadline:
            raise SystemExit("Pairing check failed: " + description)
        time.sleep(0.6)


def find(package, text=None, *, editor=False, resource=None):
    # Read accessibility bounds only. A secure app window cannot be screenshotted.
    shell("rm", "-f", XML)
    try:
        shell("uiautomator", "dump", XML)
        root = ET.fromstring(shell("cat", XML))
    except (ET.ParseError, subprocess.CalledProcessError, subprocess.TimeoutExpired):
        # The current window may disappear while transitioning into Settings.
        return None
    for element in root.iter("node"):
        node = element.attrib
        if node["package"] != package or node["enabled"] != "true":
            continue
        if editor:
            if node["focused"] != "true" or "EditText" not in node["class"]:
                continue
        elif resource:
            if not node.get("resource-id", "").endswith("/" + resource):
                continue
        elif text not in (node["text"], node["content-desc"]):
            continue
        x1, y1, x2, y2 = map(int, re.findall(r"-?\d+", node["bounds"]))
        if x1 < x2 and y1 < y2:
            return ((x1 + x2) // 2, (y1 + y2) // 2)


def main(package):
    if (package not in (APP, APP + ".mobile") or
            os.environ.get("ANDROID_SERIAL") != "emulator-5560" or
            "1" not in (shell("getprop", "ro.boot.qemu"), shell("getprop", "ro.kernel.qemu"))):
        raise SystemExit("Expected the isolated startup emulator")

    def posted():
        return f"|{package}|5601|" in shell("cmd", "notification", "list")

    def open_app():
        shell("am", "start", "-W", "-n", f"{package}/{APP}.MainActivity")

    try:
        shell("am", "force-stop", package)
        for permission in ("READ_PHONE_STATE", "POST_NOTIFICATIONS"):
            shell("pm", "grant", package, "android.permission." + permission)
        open_app()
        alternative = wait_for(lambda: find(package, "在应用内配对"), "in-app option not visible")
        shell("input", "tap", *alternative)
        switch = wait_for(lambda: find(package, "改用通知栏"), "in-app form not visible")
        form = ET.fromstring(shell("cat", XML))
        inputs = [n for n in form.iter("node") if n.get("package") == package
                  and n.get("class", "").endswith("EditText")]
        if sum(n.get("password") == "true" for n in inputs) != 1 or "端口" in ET.tostring(form, encoding="unicode"):
            raise SystemExit("Expected only a single masked code input")
        print("Verified single code field in pairing form")
        shell("input", "tap", *switch)
        start = wait_for(lambda: find(package, "在通知栏配对"), "start button not visible")
        shell("input", "tap", *start)
        wait_for(posted, "pairing notification not posted")
        # Settings starts in another task and could otherwise dismiss the shade.
        time.sleep(3)
        shell("cmd", "statusbar", "expand-notifications")
        time.sleep(1)
        reply = find(SYSTEM, "输入配对码")
        if not reply and find(SYSTEM, "等待配对"):
            expander = find(SYSTEM, resource="expand_button")
            if expander:
                shell("input", "tap", *expander)
                time.sleep(1)
                reply = find(SYSTEM, "输入配对码")
        if not reply:
            # A collapsed notification can omit action buttons from the UI tree.
            wait_for(lambda: "输入配对码" in shell("dumpsys", "notification", "--noredact"),
                     "missing reply action")
        print("Pairing notification and reply action found")

        if reply:
            shell("input", "tap", *reply)
            time.sleep(1)
            if find(SYSTEM, editor=True) or find(SYSTEM, resource="remote_input_text"):
                # One digit is deliberately invalid. Never open wireless debugging.
                shell("input", "text", "1")
                send = find(SYSTEM, resource="remote_input_send")
                if send:
                    shell("input", "tap", *send)
                else:
                    shell("input", "keyevent", "KEYCODE_ENTER")
                wait_for(lambda: "请检查输入" in shell("dumpsys", "notification", "--noredact"),
                         "invalid inline reply did not trigger validation")
                print("Invalid inline reply rejected")

        shell("cmd", "statusbar", "collapse")
        open_app()
        cancel = wait_for(lambda: find(package, "取消配对"), "cancel button not visible")
        shell("input", "tap", *cancel)
        wait_for(lambda: not posted(), "notification still active after cancel")
        print("Pairing cancellation removed the notification")
    finally:
        shell("rm", "-f", XML)
        shell("am", "force-stop", package)


if __name__ == "__main__":
    main(sys.argv[1])
