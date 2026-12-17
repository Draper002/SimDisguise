"""Exercise pairing, navigation, profiles and local choices on a disposable emulator."""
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


def wait_for(check, description, seconds=32):
    deadline = time.monotonic() + seconds
    while True:
        result = check()
        if result:
            return result
        if time.monotonic() >= deadline:
            raise SystemExit("App check failed: " + description)
        time.sleep(0.6)


def snapshot():
    # Read accessibility bounds only. A secure app window cannot be screenshotted.
    shell("rm", "-f", XML)
    try:
        shell("uiautomator", "dump", XML)
        return ET.fromstring(shell("cat", XML))
    except (ET.ParseError, subprocess.CalledProcessError, subprocess.TimeoutExpired):
        # The current window may disappear while transitioning into Settings.
        return None


def center(element):
    x1, y1, x2, y2 = map(int, re.findall(r"-?\d+", element.get("bounds", "")))
    if x1 < x2 and y1 < y2:
        return ((x1 + x2) // 2, (y1 + y2) // 2)


def find(package, text=None, *, editor=False, resource=None, root=None, contains=False):
    if root is None:
        root = snapshot()
    if root is None:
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
        elif contains:
            if not any(text in node[key] for key in ("text", "content-desc")):
                continue
        elif text not in (node["text"], node["content-desc"]):
            continue
        point = center(element)
        if point:
            return point


def button(page, package, label, *, enabled):
    # Compose can expose an enabled Text child inside a disabled button.
    parents = {child: parent for parent in page.iter() for child in parent}
    for node in page.iter("node"):
        if node.get("package") != package or label not in (node.get("text"), node.get("content-desc")):
            continue
        control = node
        clickable = False
        while control is not None and control.get("package") == package:
            if control.get("enabled") == "false":
                return None if enabled else center(node)
            clickable |= control.get("clickable") == "true"
            control = parents.get(control)
        if enabled and clickable:
            return center(node)


def hide_keyboard():
    # Only dismiss a visible keyboard. Sending Back unconditionally can exit the app.
    if re.search(r"\b(?:mInputShown|mIsInputViewShown|isInputViewShown)=true\b",
                 shell("dumpsys", "input_method")):
        shell("input", "keyevent", "KEYCODE_BACK")


def check_in_app(package, field):
    def offline():
        # Fail closed. Never enable wireless debugging or submit to a real pairing session.
        if (shell("settings", "get", "global", "adb_wifi_enabled") not in ("0", "null") or
                shell("getprop", "service.adb.tls.port") not in ("", "-1", "0")):
            raise SystemExit("Expected wireless debugging off on the disposable AVD")

    def control(label, enabled):
        page = snapshot()
        if page is not None:
            return button(page, package, label, enabled=enabled)

    offline()
    shell("input", "tap", *center(field))
    wait_for(lambda: find(package, editor=True), "code input did not receive focus")
    shell("input", "text", "00123")
    hide_keyboard()
    wait_for(lambda: control("配对此手机", False), "submit should be disabled with five digits")
    shell("input", "text", "4")
    submit = wait_for(lambda: control("配对此手机", True), "six digits did not enable offline submission")
    offline()
    shell("input", "tap", *submit)
    wait_for(lambda: control("正在查找…", False), "missing in-app search progress", seconds=12)

    def ready_for_retry():
        page = snapshot()
        if page is None or not find(package, "未找到本机配对请求", contains=True, root=page):
            return None
        if button(page, package, "配对此手机", enabled=False) and any(
                n.get("package") == package and n.get("password") == "true" and n.get("enabled") == "true"
                for n in page.iter("node")):
            return button(page, package, "改用通知栏", enabled=True)

    switch = wait_for(ready_for_retry, "offline search did not report timeout and allow retry")
    print("Verified in-app code length, submission without prior discovery, timeout and retry")
    return switch


def check_local_choice(package, open_app):
    # Use accessibility labels and screen-relative scrolling. Never tap network,
    # project, restore or system-write actions, even when there is no SIM.
    width, height = map(int, re.findall(r"(\d+)x(\d+)", shell("wm", "size"))[-1])
    zh = ("首页", "配置", "检测", "设置")
    en = ("Home", "Profiles", "Check", "Settings")

    def labels(page):
        return [n.get(key, "") for n in page.iter("node") if n.get("package") == package
                for key in ("text", "content-desc") if n.get(key)]

    def tabs(names=zh):
        # Page headings repeat tab labels. Only accept the bottom navigation row.
        page = snapshot()
        if page is None:
            return None
        row = {}
        for node in page.iter("node"):
            if node.get("package") != package or node.get("enabled") != "true":
                continue
            label = node.get("text") or node.get("content-desc")
            if label in names:
                point = center(node)
                if point and point[1] > height * 0.75 and point[1] > row.get(label, (0, 0))[1]:
                    row[label] = point
        if all(name in row for name in names) and (
                max(y for x, y in row.values()) - min(y for x, y in row.values()) < height * 0.06):
            return row

    def tap(point):
        shell("input", "tap", *point)

    def go(name):
        tap(wait_for(tabs, "missing Chinese navigation bar")[name])
        # Let the previous tab release its input focus before inspecting new controls.
        time.sleep(0.4)

    def scan(check, description, *, upwards=False):
        start, end = height * 7 // 10, height * 3 // 10
        if upwards:
            start, end = end, start
        for _ in range(8):
            page = wait_for(snapshot, "could not read the app screen")
            result = check(page)
            if result:
                return result
            shell("input", "swipe", width // 2, start, width // 2, end, 420)
        raise SystemExit("App check failed: " + description)

    def target(label, upwards=False):
        return scan(lambda p: button(p, package, label, enabled=True),
                    "missing action " + label, upwards=upwards)

    def home():
        seen = []

        def footer(page):
            seen.extend(labels(page))
            return find(package, "在 GitHub 查看该项目", root=page)

        wait_for(lambda: find(package, "在通知栏配对"), "unpaired screen missing on Home")
        scan(footer, "GitHub footer not visible after scrolling")
        values = "\n".join(seen)
        if "重启手机或系统重新加载 SIM 卡" not in values or "重开 APP 或点「刷新」不会还原设置" not in values:
            raise SystemExit("App check failed: phone vs app restart guidance missing")
        return values

    values = home()
    print("Verified GitHub project footer and phone vs app restart guidance")
    go("检测")
    scan(lambda p: find(package, "系统环境", root=p), "system environment section missing")
    tap(target("查询 IP 归属地"))
    wait_for(lambda: find(package, "允许本次联网查询？"), "missing network privacy prompt")
    tap(wait_for(lambda: find(package, "取消"), "missing privacy prompt cancel"))
    print("Verified IP lookup requires consent and can be cancelled")
    go("设置")
    tap(target("English", upwards=True))
    wait_for(lambda: tabs(en), "English navigation did not appear")
    tap(target("中文", upwards=True))
    wait_for(tabs, "Chinese navigation did not return")
    print("Verified local environment inspection and both navigation languages")
    go("配置")

    # Build a named profile even if the AVD has no usable subscription.
    tap(target("新建方案"))

    def name_field():
        page = snapshot()
        if page is None or "保存方案" not in labels(page):
            return None
        fields = [node for node in page.iter("node") if node.get("package") == package
                  and node.get("class", "").endswith("EditText") and node.get("enabled") == "true"
                  and node.get("password") != "true"]
        if len(fields) == 1:
            return center(fields[0])

    tap(wait_for(name_field, "profile name dialog missing or ambiguous"))
    wait_for(lambda: find(package, editor=True), "profile name field did not receive focus")
    shell("input", "text", "Trial")
    hide_keyboard()

    def save_profile():
        page = snapshot()
        if page is not None and any(n.get("package") == package and n.get("class", "").endswith("EditText")
                                    and "Trial" in n.get("text", "") for n in page.iter("node")):
            return button(page, package, "保存方案", enabled=True)

    tap(wait_for(save_profile, "named profile was not ready to save"))
    wait_for(tabs, "profile editor did not close")
    scan(lambda p: find(package, "Trial", root=p, contains=True), "saved profile missing from Profiles")
    print("Verified reusable profile creation")

    def pending(text):
        # Some AVDs cannot read a carrier override. Unknown is distinct from mismatch.
        return re.search(r"已保存，待(?:应用|核对)", text) and re.search(r"US\s*·\s*T-Mobile", text)

    unavailable = any(s in values for s in ("还没有读到可用的 SIM 卡", "该卡尚未就绪", "SIM 卡尚未就绪"))
    if unavailable:
        print("Offline carrier choice skipped: no ready SIM on this emulator")
    else:
        # A fresh installation defaults to US. Save locally even if its current
        # SIM country already matches that preset. Never confirm a system write.
        picker = scan(lambda p: (find(package, "保持当前名称", root=p) or
                                 find(package, "选择运营商", root=p, contains=True)),
                      "missing carrier selector", upwards=True)
        tap(picker)
        tap(wait_for(lambda: find(package, "T-Mobile"), "US carrier preset not visible"))
        tap(target("保存选择"))

        def local_confirm():
            dialog = snapshot()
            if dialog is not None and find(package, "只保存到本机", root=dialog, contains=True):
                if find(package, "T-Mobile USA", root=dialog, contains=True):
                    return button(dialog, package, "保存选择", enabled=True)
            return None

        tap(wait_for(local_confirm, "local-only carrier confirmation missing"))
        wait_for(tabs, "offline save did not finish")
        scan(lambda p: pending("\n".join(labels(p))), "offline save not reflected in Profiles")

    shell("am", "force-stop", package)
    open_app()
    values = home()
    if not unavailable:
        if not pending(values):
            raise SystemExit("App check failed: offline choice did not survive restart")
        print("Verified offline US / T-Mobile save, status and persistence after restart")
    go("配置")
    scan(lambda p: find(package, "Trial", root=p, contains=True), "profile did not survive restart")
    print("Verified named profile persistence after restart")
    if not unavailable:
        go("设置")
        tap(scan(lambda page: find(package, "查看记录", root=page, contains=True), "history button missing"))
        wait_for(lambda: find(package, "已保存到本机", contains=True) or
                 find(package, "设置已一致", contains=True), "offline history missing")
        tap(wait_for(lambda: find(package, "关闭"), "history close action missing"))
        print("Verified local operation history after restart")
    shell("am", "start", "-W", "-n", f"{package}/{APP}.MainActivity", "--ez", "quick_apply", "true")
    wait_for(lambda: find(package, "在通知栏配对"), "shortcut did not open the home screen")
    print("Verified read-only shortcut navigation")


def main(package):
    if (package not in (APP, APP + ".mobile") or
            os.environ.get("ANDROID_SERIAL") != "emulator-5560" or
            "1" not in (shell("getprop", "ro.boot.qemu"), shell("getprop", "ro.kernel.qemu"))):
        raise SystemExit("Expected the isolated startup emulator")

    def posted():
        return f"|{package}|5601|" in shell("cmd", "notification", "list")

    def open_app():
        shell("input", "keyevent", "KEYCODE_WAKEUP")
        shell("wm", "dismiss-keyguard")
        started = shell("am", "start", "-W", "-n", f"{package}/{APP}.MainActivity")
        if "Status: ok" not in started and "Activity not started" not in started:
            raise SystemExit("Could not open the emulator activity")
        time.sleep(1.5)

    try:
        # This disposable emulator can go to sleep while the runner is under load.
        shell("svc", "power", "stayon", "true")
        shell("am", "force-stop", package)
        for permission in ("READ_PHONE_STATE", "POST_NOTIFICATIONS"):
            shell("pm", "grant", package, "android.permission." + permission)
        open_app()
        alternative = wait_for(lambda: find(package, "在应用内配对"), "in-app option not visible")
        shell("input", "tap", *alternative)
        wait_for(lambda: find(package, "改用通知栏"), "in-app form not visible")
        form = ET.fromstring(shell("cat", XML))
        inputs = [n for n in form.iter("node") if n.get("package") == package
                  and n.get("class", "").endswith("EditText")]
        masked = [n for n in inputs if n.get("password") == "true"]
        if len(masked) != 1 or "端口" in ET.tostring(form, encoding="unicode"):
            raise SystemExit("Expected only a single masked code input")
        print("Verified single code field in pairing form")
        switch = check_in_app(package, masked[0])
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
        check_local_choice(package, open_app)
    except BaseException:
        # No code, SIM identifiers or full system logs. Only synthetic AVD controls.
        page = snapshot()
        if page is not None:
            print("Active packages", sorted({n.get("package", "") for n in page.iter("node")}))
            print("Visible app controls", [n.get("text", "")[:22] for n in page.iter("node")
                  if n.get("package") == package and n.get("text") and n.get("password") != "true"][:26])
        else:
            print("No usable accessibility hierarchy")
        print("UI process alive", package + ":ui" in shell("ps", "-A", "-o", "NAME"))
        crash = shell("logcat", "-b", "crash", "-d", "-t", "160").splitlines()
        for line in [ln for ln in crash if "Exception" in ln or "Caused by" in ln or
                     "Error:" in ln or "at " + APP in ln][:30]:
            print(line[:240])
        raise
    finally:
        shell("rm", "-f", XML)
        shell("am", "force-stop", package)


if __name__ == "__main__":
    main(sys.argv[1])
