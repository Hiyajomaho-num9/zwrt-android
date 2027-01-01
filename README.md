# zwrt-android

Native Android (Jetpack Compose + Material 3) companion application for ZWRT / OpenWrt routers, paired with [zwrt-agentd](https://github.com/Hiyajomaho-num9/zwrt-agentd).

## Features

- **Seamless Dual-Channel Transport:** Automatically switches between direct LAN Wi-Fi (`http://<LAN_IP>:9088`) and in-app embedded `libzt` ZeroTier P2P (`https://<ZT_IP>:9443`) without requiring a system-wide Android VPN or separate ZeroTier app.
- **Standardized Dashboard:** Live WAN status, real-time TX/RX throughput, CPU/memory/online client telemetry, 4-action quick bar (Wi-Fi QR share, Guest Wi-Fi toggle, Network Diagnostics, Speedtest), standardized physical port & optical link indicators, conditional Mesh status strip, and whole-home DPI traffic breakdown with Top 3 active clients.
- **3-Group Network Management:** Hierarchical simple/advanced sub-screens for WAN (single/dual-WAN, VLAN, multi-dial), PON/IPTV, Wi-Fi & Guest Wi-Fi, Hybrid Mesh (`prplMesh` + ZWRT cascade + ZTE stock `zMesh`), LAN/DHCP/static leases, SQM-NPU QoS, Port Forwards, and Firewall/NAT — protected by LAN Wi-Fi edit locking and 30-second Safe-Apply anti-lockout rollback.
- **Unified Client & Traffic Control:** Per-client DPI traffic stats, VIP priority forwarding, app/category blocking & schedules, bandwidth limits, and Wake-on-LAN.
- **Pro Diagnostics & Extensions:** Deep router health inspection, Cellular-Z style 2.4G/5G Wi-Fi spectrum analyzer, Wi-Fi roaming tester, dual-WAN + LAN segmented speedtest, native UCI plugin management, and SSO-authenticated LuCI WebView.

## Build

Requires JDK 17 and Android SDK (API 34).

```bash
export JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64
export ANDROID_HOME=/path/to/android-sdk
echo "sdk.dir=$ANDROID_HOME" > local.properties
gradle assembleRelease
```

APK output: `app/build/outputs/apk/release/app-release.apk`.
