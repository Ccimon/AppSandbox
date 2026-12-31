package com.zcode.sandbox;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Intent;
import android.net.VpnService;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;

import java.io.FileInputStream;
import java.io.IOException;
import java.util.Map;
import java.util.Set;

/**
 * 主空间原地管控 VPN：与沙箱里的黑洞 VPN（user 10/11）相互独立、按用户隔离。
 * addAllowedApplication 只把被管控应用的流量引进 tun 黑洞，
 * 其他应用的流量完全不经过本 VPN、不受任何影响。
 *
 * 临时放行（首启联网窗口）：放行期间该应用被移出黑洞名单（流量不进 tun，正常联网），
 * 到期由 15 秒看门狗重新拉回黑洞。
 *
 * 注意：主空间无法用 always-on lockdown（需要 device owner、与手机账号冲突），
 * 所以采用 开机自启 + START_STICKY 尽量保活；VPN 掉线的短暂窗口管控会失效。
 */
public class MainNetBlockerService extends VpnService {

    private static final String CHANNEL_ID = "maincut";
    private static final int NOTIF_ID = 2;
    private static final long WATCHDOG_MS = 15_000;

    private volatile ParcelFileDescriptor tun;
    private Thread pump;
    private final Handler watchdog = new Handler(Looper.getMainLooper());
    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            if (MainGrants.expireOverdue(MainNetBlockerService.this)) {
                establishTunnel(MainRules.blocked(MainNetBlockerService.this));
                notifyStatus();
            }
            watchdog.postDelayed(this, WATCHDOG_MS);
        }
    };

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        Set<String> blocked = MainRules.blocked(this);
        if (blocked.isEmpty() || !MainRules.enabled(this)) {
            stopSelf();
            return START_NOT_STICKY;
        }
        watchdog.removeCallbacks(tick);
        watchdog.postDelayed(tick, WATCHDOG_MS);
        establishTunnel(blocked);
        return START_STICKY;
    }

    /** 重建 tun：当前被管控且未放行的应用进黑洞，放行中的恢复正常联网。 */
    private void establishTunnel(Set<String> blocked) {
        stopPump();
        Map<String, Long> grants = MainGrants.active(this);
        Builder b = new Builder()
                .setSession("AppSandbox MainCut")
                .setMtu(1500)
                .addAddress("172.19.54.1", 32)
                .addRoute("0.0.0.0", 0)
                .addAddress("fd7a:c0df::1", 128)
                .addRoute("::", 0);
        // 只有名单内的应用会进入本 tun（其他应用不受影响），包进来即销毁；
        // 放行窗口内的应用摘出名单 = 正常联网。
        // 关键：若一次 addAllowedApplication 都不调用，Builder 默认"覆盖所有应用"，
        // 会把整个主空间断网 —— 所以名单为空时把自己塞进 allowed 兜底
        // （VPN 自身流量本来就不进 tun，零副作用），保住 tun 让看门狗能收回放行。
        int cutCount = 0;
        boolean any = false;
        for (String pkg : blocked) {
            if (grants.containsKey(pkg)) continue;
            try {
                b.addAllowedApplication(pkg);
                any = true;
                cutCount++;
            } catch (Exception ignored) {}
        }
        if (!any) {
            try {
                b.addAllowedApplication(Util.PKG);
            } catch (Exception ignored) {}
        }
        startForeground(NOTIF_ID, buildNotification(cutCount, grants.size()));
        try {
            tun = b.establish();
        } catch (Exception e) {
            Util.toast(this, "管控 VPN 建立失败：" + e.getMessage());
            stopSelf();
            return;
        }
        if (tun == null) {
            stopSelf();
            return;
        }
        pump = new Thread(new Runnable() {
            @Override
            public void run() {
                drainForever();
            }
        }, "maincut-pump");
        pump.start();
    }

    private void notifyStatus() {
        establishTunnel(MainRules.blocked(this));
    }

    private void drainForever() {
        byte[] buf = new byte[32768];
        try (FileInputStream in = new FileInputStream(tun.getFileDescriptor())) {
            while (true) {
                if (in.read(buf) < 0) break; // tun 已关闭
                // 丢弃：被管控应用的包就地销毁
            }
        } catch (IOException ignored) {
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

    private Notification buildNotification(int cutCount, int grantCount) {
        NotificationManager nm = getSystemService(NotificationManager.class);
        NotificationChannel ch = new NotificationChannel(CHANNEL_ID, "主空间管控", NotificationManager.IMPORTANCE_LOW);
        nm.createNotificationChannel(ch);
        Intent open = new Intent(this, MainControlActivity.class);
        PendingIntent pi = PendingIntent.getActivity(this, 1, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        String text = cutCount + " 个应用已被断网管控";
        if (grantCount > 0) text += " · " + grantCount + " 个放行中";
        return new Notification.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat)
                .setContentTitle("主空间管控运行中")
                .setContentText(text)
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

    @Override
    public void onRevoke() {
        stopSelf();
    }
}
