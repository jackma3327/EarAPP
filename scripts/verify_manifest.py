#!/usr/bin/env python3
"""CI 守卫：确保合并后的 Manifest 与源码只包含「蓝牙 / 附近设备」必要权限，
且不存在任何网络、远控、后台服务或第三方推送依赖。

允许的运行时权限申请仅限：
  BLUETOOTH_SCAN / BLUETOOTH_CONNECT（Android 12+「附近的设备」）
  ACCESS_FINE_LOCATION / ACCESS_COARSE_LOCATION（Android 6~11 BLE 扫描必需）
"""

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

# 源码里允许出现的权限常量名（Manifest.permission.X）
ALLOWED_PERMISSION_NAMES = {
    "BLUETOOTH",
    "BLUETOOTH_ADMIN",
    "BLUETOOTH_SCAN",
    "BLUETOOTH_CONNECT",
    "ACCESS_FINE_LOCATION",
    "ACCESS_COARSE_LOCATION",
}

FORBIDDEN_PERMISSIONS = [
    "INTERNET", "ACCESS_NETWORK_STATE", "ACCESS_WIFI_STATE", "CHANGE_NETWORK_STATE",
    "CHANGE_WIFI_STATE", "CAMERA", "RECORD_AUDIO", "READ_PHONE_STATE", "POST_NOTIFICATIONS",
    "REQUEST_INSTALL_PACKAGES", "SYSTEM_ALERT_WINDOW", "RECEIVE_BOOT_COMPLETED",
    "FOREGROUND_SERVICE", "READ_EXTERNAL_STORAGE", "WRITE_EXTERNAL_STORAGE",
    "ACCESS_BACKGROUND_LOCATION", "BLUETOOTH_ADVERTISE", "READ_CONTACTS", "READ_CALENDAR",
]

FORBIDDEN_SOURCE_PATTERNS = [
    r"android\.permission\.INTERNET",
    r"HttpURLConnection|OkHttpClient|Retrofit|WebSocket",
    r"java\.net\.Socket\s*\(",
    r"java\.net\.URL\s*\(",
    r"android\.intent\.action\.BOOT_COMPLETED",
    r"FirebaseMessaging|Umeng|Bugly|AgoraRtc|MQTT",
]

errors = []

# AGP 版本不同，合并产物路径不同；这里做兼容式收集
candidates = sorted(set(
    glob.glob("app/build/intermediates/merged_manifest/**/AndroidManifest.xml", recursive=True)
    + glob.glob("app/build/intermediates/merged_manifests/**/AndroidManifest.xml", recursive=True)
    + glob.glob("app/build/intermediates/**/AndroidManifest.xml", recursive=True)
))
manifests = [p for p in candidates if "merged" in p.lower()] or candidates

if not manifests:
    errors.append("未找到合并后的 AndroidManifest.xml，构建可能未成功")

for path in manifests:
    content = open(path, encoding="utf-8").read()
    declared = set()
    for tag in re.findall(r"<uses-permission[^>]*>", content):
        m = re.search(r'android:name="([^"]+)"', tag)
        if m:
            declared.add(m.group(1))

    if "zeropermission" in path.lower():
        if declared:
            errors.append(f"{path}: 严格零权限版本存在权限声明 {sorted(declared)}")
    else:
        unexpected = declared - ALLOWED_MINIMAL_BT
        if unexpected:
            errors.append(f"{path}: 存在非最小蓝牙权限 {sorted(unexpected)}")

    for bad in FORBIDDEN_PERMISSIONS:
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

    # 源码中引用的权限常量必须是蓝牙/附近设备白名单内的
    for name in re.findall(r"Manifest\.permission\.([A-Z_]+)", text):
        if name not in ALLOWED_PERMISSION_NAMES:
            errors.append(f"{path}: 引用了非白名单权限 Manifest.permission.{name}")
    for name in re.findall(r"android\.permission\.([A-Z_]+)", text):
        if f"android.permission.{name}" not in ALLOWED_MINIMAL_BT:
            errors.append(f"{path}: 引用了非白名单权限 android.permission.{name}")

if errors:
    print("\n校验失败：")
    for e in errors:
        print(" -", e)
    sys.exit(1)

print(
    f"\n全部校验通过（检查 {len(manifests)} 份合并 Manifest）："
    "仅含蓝牙/附近设备必要权限，无网络与远控依赖，无远端服务组件。"
)
