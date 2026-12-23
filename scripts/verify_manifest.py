#!/usr/bin/env python3
"""CI 守卫：确保合并后的 Manifest 与源码中不存在权限申请、远控或网络依赖。"""

import glob
import re
import sys

ALLOWED_MINIMAL_BT = {
    "android.permission.BLUETOOTH",
    "android.permission.BLUETOOTH_ADMIN",
    "android.permission.BLUETOOTH_SCAN",
    "android.permission.BLUETOOTH_CONNECT",
    "android.permission.ACCESS_FINE_LOCATION",
    "android.permission.ACCESS_COARSE_LOCATION",
}

FORBIDDEN_SOURCE_PATTERNS = [
    r"requestPermissions\s*\(",
    r"android\.permission\.INTERNET",
    r"HttpURLConnection|OkHttpClient|Retrofit|WebSocket",
    r"java\.net\.Socket\s*\(",
    r"android\.intent\.action\.BOOT_COMPLETED",
    r"FirebaseMessaging|Umeng|Bugly|AgoraRtc|MQTT",
]

errors = []
manifests = sorted(glob.glob("app/build/intermediates/merged_manifest/*/debug/AndroidManifest.xml"))
if not manifests:
    errors.append("未找到合并后的 AndroidManifest.xml，构建可能未成功")

for path in manifests:
    content = open(path, encoding="utf-8").read()
    # 仅统计 uses-permission 标签内的权限
    uses = re.findall(r"<uses-permission[^>]*>", content)
    declared = set()
    for tag in uses:
        m = re.search(r'android:name="([^"]+)"', tag)
        if m:
            declared.add(m.group(1))
    if "/zeroPermission/" in path:
        if declared:
            errors.append(f"{path}: 严格零权限版本存在权限声明 {sorted(declared)}")
    else:
        unexpected = declared - ALLOWED_MINIMAL_BT
        if unexpected:
            errors.append(f"{path}: 存在非最小蓝牙权限 {sorted(unexpected)}")
    for bad in ("INTERNET", "ACCESS_NETWORK_STATE", "ACCESS_WIFI_STATE", "CAMERA", "RECORD_AUDIO",
                "READ_PHONE_STATE", "POST_NOTIFICATIONS", "REQUEST_INSTALL_PACKAGES",
                "SYSTEM_ALERT_WINDOW", "RECEIVE_BOOT_COMPLETED", "FOREGROUND_SERVICE"):
        if f"android.permission.{bad}" in content:
            errors.append(f"{path}: 包含禁止权限 android.permission.{bad}")
    if "<service" in content or "<provider" in content:
        errors.append(f"{path}: 不应包含 Service 或 Provider 组件")
    print(f"OK {path}: permissions={sorted(declared)}")

for path in glob.glob("app/src/**/*.kt", recursive=True):
    text = open(path, encoding="utf-8").read()
    for pattern in FORBIDDEN_SOURCE_PATTERNS:
        if re.search(pattern, text):
            errors.append(f"{path}: 命中禁止模式 {pattern}")

if errors:
    print("\n校验失败：")
    for e in errors:
        print(" -", e)
    sys.exit(1)

print("\n全部校验通过：无权限申请、无网络/远控依赖、无远端服务组件。")
