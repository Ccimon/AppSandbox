#!/bin/bash
# 等待真机连上 adb 后自动完成 AppSandbox 装机与沙箱引导（最多等 20 分钟）
APK="D:/DevelopTool/Github/AppSandbox/AppSandbox_v0.5.0.apk"

phone=""
for i in $(seq 1 240); do
  d=$(adb devices 2>/dev/null | awk 'NR>1 && $2=="device" && $1 !~ /^127\.0\.0\.1/ {print $1}')
  if [ -n "$d" ]; then phone="$d"; break; fi
  sleep 5
done

if [ -z "$phone" ]; then
  echo "RESULT=NO_PHONE"
  exit 0
fi

echo "PHONE=$phone"
echo "MODEL=$(adb -s $phone shell getprop ro.product.model | tr -d '\r')"
echo "ANDROID=$(adb -s $phone shell getprop ro.build.version.release | tr -d '\r')"

echo "== 1) 安装 APK =="
adb -s $phone install -r "$APK" || { echo "RESULT=INSTALL_FAIL"; exit 1; }

echo "== 2) 创建沙箱资料 =="
out=$(adb -s $phone shell pm create-user --profileOf 0 --managed "AppSandbox" | tr -d '\r')
echo "CREATE_USER_OUTPUT=$out"
if ! echo "$out" | grep -qi "success"; then
  echo "RESULT=CREATE_USER_FAIL"
  exit 1
fi
uid=$(echo "$out" | grep -oE "[0-9]+" | tail -1)
echo "USER_ID=$uid"

echo "== 3) 补装进沙箱资料 =="
adb -s $phone shell pm install-existing --user $uid com.zcode.sandbox

echo "== 4) 启动资料并授予 Profile Owner =="
adb -s $phone shell am start-user $uid 2>/dev/null
sleep 3
adb -s $phone shell dpm set-profile-owner --user $uid com.zcode.sandbox/.AdminReceiver

echo "== 5) 拉起应用 =="
adb -s $phone shell am start -n com.zcode.sandbox/.MainActivity --user $uid 2>/dev/null
echo "RESULT=OK uid=$uid"
