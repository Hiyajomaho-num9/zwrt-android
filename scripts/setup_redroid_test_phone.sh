#!/usr/bin/env bash
set -euo pipefail
# Run once with sudo on 10.0.0.117 to enable native-speed Redroid Android 13 test phone on :5555
sudo modprobe binder_linux devices="binder,hwbinder,vndbinder"
sudo usermod -aG docker "$USER" || true
sudo docker rm -f zwrt-test-phone 2>/dev/null || true
sudo docker run -itd --privileged --name zwrt-test-phone \
  --network host \
  redroid/redroid:13.0.0-latest \
  androidboot.redroid_width=1080 \
  androidboot.redroid_height=2340 \
  androidboot.redroid_dpi=440 \
  androidboot.redroid_gpu_mode=guest
sleep 8
/home/kuro/android-sdk/platform-tools/adb connect 127.0.0.1:5555
/home/kuro/android-sdk/platform-tools/adb devices
