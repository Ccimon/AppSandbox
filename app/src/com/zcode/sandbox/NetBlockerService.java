package com.zcode.sandbox;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Intent;
import android.app.admin.DevicePolicyManager;
import android.net.VpnService;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;

import java.io.FileInputStream;
import java.io.IOException;
import java.util.HashSet;
import java.util.Set;

/**
 * 黑洞 VPN：向系统申请一个覆盖全部流量的 tun 口，
 * 读到的包一律丢弃 —— 沙箱内所有应用的流量都进黑洞。
 * 配合 Profile Owner 的 setAlwaysOnVpnPackage(lockdown=true)，
 * 系统会在 iptables 层禁止沙箱内流量绕过本 VPN，应用无法逃避。
 *
 * 临时放行：NetGrants 里的应用同时进入
 *  - DPM lockdownAllowlist（防 lockdown 强制拦截）
 *  - tun 的 addDisallowedApplication（流量不进黑洞）
 * 放行窗口到期由 15 秒看门狗自动收回。
 */
public class NetBlockerService extends VpnService {

    private static final String CHANNEL_ID = "netcut";
    private static final int NOTIF_ID = 1;
    private static final long WATCHDOG_MS = 15_000;

    private volatile ParcelFileDescriptor tun;
    private Thread pump;
    private final Handler watchdog = new Handler(Looper.getMainLooper());
    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            if (NetGrants.expireOverdue(NetBlockerService.this)) {
                applyAllowlist();
                establishTunnel(); // 放行名单变了，重建 tun 的排除规则
            }
            watchdog.postDelayed(this, WATCHDOG_MS);
        }
    };

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        startForeground(NOTIF_ID, buildNotification());
        watchdog.removeCallbacks(tick);
        watchdog.postDelayed(tick, WATCHDOG_MS);
        establishTunnel();
        return START_STICKY;
    }

    /** 把当前放行名单同步进 DPM lockdownAllowlist。 */
    private void applyAllowlist() {
        NetGrants.purgeUninstalled(this);
        Set<String> allow = new HashSet<>(NetGrants.active(this).keySet());
        try {
            getSystemService(DevicePolicyManager.class)
                    .setAlwaysOnVpnPackage(Util.adminComponent(), Util.PKG, true, allow);
        } catch (Exception ignored) {}
    }

    private void establishTunnel() {
        stopPump();
        Builder b = new Builder()
                .setSession("AppSandbox NetCut")
                .setMtu(1500)
                // dummy 地址 + 默认路由，IPv4 / IPv6 全覆盖
                .addAddress("172.19.53.1", 32)
                .addRoute("0.0.0.0", 0)
                .addAddress("fd7a:c0de::1", 128)
                .addRoute("::", 0);
        // 临时放行的应用：流量不进黑洞
        for (String pkg : NetGrants.active(this).keySet()) {
            try {
                b.addDisallowedApplication(pkg);
            } catch (Exception ignored) {}
        }
        try {
            tun = b.establish();
        } catch (Exception e) {
            Util.toast(this, "VPN 建立失败：" + e.getMessage());
            stopSelf();
            return;
        }
        if (tun == null) {
            Util.toast(this, "VPN 被拒绝建立");
            stopSelf();
            return;
        }
        pump = new Thread(new Runnable() {
            @Override
            public void run() {
                drainForever();
            }
        }, "netcut-pump");
        pump.start();
    }

    /** 从 tun 读包并直接丢弃。 */
    private void drainForever() {
        byte[] buf = new byte[32768];
        try (FileInputStream in = new FileInputStream(tun.getFileDescriptor())) {
            while (true) {
                int n = in.read(buf);
                if (n < 0) break; // tun 已关闭
                // 什么都不做：包就地销毁
            }
        } catch (IOException ignored) {
            // 正常关闭路径
        }
    }

    private void stopPump() {
        Thread t = pump;
        pump = null;
        if (t != null) t.interrupt();
        ParcelFileDescriptor p = tun;
        tun = null;
        if (p != null) {
            try { p.close(); } catch (IOException ignored) {}
        }
    }

    private Notification buildNotification() {
        NotificationManager nm = getSystemService(NotificationManager.class);
        NotificationChannel ch = new NotificationChannel(CHANNEL_ID, "沙箱断网", NotificationManager.IMPORTANCE_LOW);
        nm.createNotificationChannel(ch);
        Intent open = new Intent(this, ManageActivity.class);
        PendingIntent pi = PendingIntent.getActivity(this, 0, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat)
                .setContentTitle("沙箱断网运行中")
                .setContentText("沙箱内所有应用的网络已被切断")
                .setOngoing(true)
                .setContentIntent(pi)
                .build();
    }

    @Override
    public void onDestroy() {
        watchdog.removeCallbacks(tick);
        stopPump();
        super.onDestroy();
    }

    /** 用户在系统设置里删除/覆盖 VPN 时回调。 */
    @Override
    public void onRevoke() {
        stopSelf();
    }
}
