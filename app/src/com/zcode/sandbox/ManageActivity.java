package com.zcode.sandbox;

import android.app.Activity;
import android.app.PendingIntent;
import android.app.admin.DevicePolicyManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.LauncherActivityInfo;
import android.content.pm.LauncherApps;
import android.content.pm.PackageInstaller;
import android.content.res.ColorStateList;
import android.content.pm.PackageManager;
import android.graphics.drawable.Drawable;
import android.net.VpnService;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.CompoundButton;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.ListView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileInputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 沙箱内管理界面（Profile Owner 侧）：
 *  - 断网开关：always-on VPN lockdown + 黑洞 NetBlockerService
 *  - 安装 APK 到沙箱（PackageInstaller，静默安装）
 *  - 冻结 / 解冻 / 卸载沙箱内应用
 */
public class ManageActivity extends Activity {

    private static final int REQ_VPN_CONSENT = 41;
    private static final int REQ_PICK_APK = 42;
    /** 临时放行窗口时长。 */
    private static final long GRANT_MS = 10 * 60 * 1000L;

    private DevicePolicyManager dpm;
    private LauncherApps launcherApps;
    private PackageManager pm;

    private Switch swNet;
    private TextView tvNetStatus;
    private TextView tvProfileStatus;
    private TextView tvProfileSub;
    private TextView tvUserChip;
    private ImageView ivShield;
    private ImageView ivNet;
    private View netCard;
    private Button btnToggleHidden;
    private ListView lstApps;

    private AppAdapter adapter;
    private boolean showingHidden = false;

    private final BroadcastReceiver installReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            new InstallStatusReceiver().onReceive(context, intent);
            loadApps();
        }
    };

    /** 每秒刷新放行倒计时显示。 */
    private final Handler uiHandler = new Handler();
    private final Runnable uiTick = new Runnable() {
        @Override
        public void run() {
            if (adapter != null && adapter.anyGranted()) {
                adapter.notifyDataSetChanged();
            }
            uiHandler.postDelayed(this, 1000);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        dpm = getSystemService(DevicePolicyManager.class);
        launcherApps = getSystemService(LauncherApps.class);
        pm = getPackageManager();

        setContentView(R.layout.activity_manage);
        tvProfileStatus = findViewById(R.id.tvProfileStatus);
        tvProfileSub = findViewById(R.id.tvProfileSub);
        tvUserChip = findViewById(R.id.tvUserChip);
        ivShield = findViewById(R.id.ivShield);
        ivNet = findViewById(R.id.ivNet);
        netCard = findViewById(R.id.netCard);
        tvNetStatus = findViewById(R.id.tvNetStatus);
        swNet = findViewById(R.id.swNet);
        Button btnInstall = findViewById(R.id.btnInstallApk);
        Button btnFreezeAll = findViewById(R.id.btnFreezeAll);
        btnToggleHidden = findViewById(R.id.btnToggleHidden);
        lstApps = findViewById(R.id.lstApps);

        adapter = new AppAdapter();
        lstApps.setAdapter(adapter);

        swNet.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(CompoundButton b, boolean checked) {
                if (!b.isPressed()) return; // 程序性变更不触发
                if (checked) enableNetCut();
                else disableNetCut();
            }
        });
        btnInstall.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                pickApk();
            }
        });
        btnFreezeAll.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                freezeAll();
            }
        });
        btnToggleHidden.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showingHidden = !showingHidden;
                btnToggleHidden.setText(showingHidden ? R.string.show_all : R.string.show_hidden);
                loadApps();
            }
        });

        // 安装/卸载结果回调（commit 时由我们自己的 broadcast 触发）
        IntentFilter f = new IntentFilter();
        f.addAction(InstallStatusReceiver.ACTION_STATUS);
        registerReceiver(installReceiver, f, Build.VERSION.SDK_INT >= 33 ? RECEIVER_NOT_EXPORTED : 0);
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshHeader();
        loadApps();
        uiHandler.postDelayed(uiTick, 1000);
    }

    @Override
    protected void onPause() {
        uiHandler.removeCallbacks(uiTick);
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        uiHandler.removeCallbacks(uiTick);
        unregisterReceiver(installReceiver);
        super.onDestroy();
    }

    // ---------- 顶部状态 ----------

    private void refreshHeader() {
        boolean po = Util.isProfileOwner(this);
        String vpnPkg = po ? dpm.getAlwaysOnVpnPackage(Util.adminComponent()) : null;
        boolean netcut = vpnPkg != null && vpnPkg.equals(Util.PKG);

        tvUserChip.setText("user " + Util.myUserId());
        if (po) {
            tvProfileStatus.setText("沙箱管理器 · Profile Owner ✓");
            tvProfileSub.setText("沙箱内应用与主空间完全隔离，互不可见");
            ivShield.setImageTintList(ColorStateList.valueOf(getColor(R.color.accent)));
        } else {
            tvProfileStatus.setText("⚠ 未授权 Profile Owner");
            tvProfileSub.setText("请按引导执行 dpm set-profile-owner");
            ivShield.setImageTintList(ColorStateList.valueOf(getColor(R.color.danger)));
        }

        netCard.setBackgroundResource(netcut ? R.drawable.bg_card_accent : R.drawable.bg_card);
        ivNet.setImageTintList(ColorStateList.valueOf(getColor(netcut ? R.color.accent : R.color.text_secondary)));
        tvNetStatus.setText(netcut ? R.string.netcut_on : R.string.netcut_off);
        swNet.setEnabled(po);
        swNet.setChecked(netcut);
    }

    // ---------- 断网 ----------

    private void enableNetCut() {
        if (!Util.isProfileOwner(this)) return;
        requestPermissionIfNeeded();
        try {
            // lockdown=true：系统强制沙箱内所有流量只能走 VPN（iptables 层），无法绕过
            // 放行名单（临时联网的应用）同时写入 lockdownAllowlist
            NetGrants.purgeUninstalled(this);
            dpm.setAlwaysOnVpnPackage(Util.adminComponent(), Util.PKG, true,
                    new HashSet<>(NetGrants.active(this).keySet()));
        } catch (Exception e) {
            Util.toast(this, "设置 always-on VPN 失败：" + e.getMessage());
            swNet.setChecked(false);
            return;
        }
        Intent prepare = VpnService.prepare(this);
        if (prepare != null) {
            startActivityForResult(prepare, REQ_VPN_CONSENT); // 首次授权弹窗
        } else {
            startNetBlocker();
        }
    }

    private void disableNetCut() {
        if (!Util.isProfileOwner(this)) return;
        try {
            dpm.setAlwaysOnVpnPackage(Util.adminComponent(), null, false);
        } catch (Exception ignored) {}
        stopService(new Intent(this, NetBlockerService.class));
        refreshHeader();
        Util.toast(this, "沙箱断网已关闭");
    }

    private void startNetBlocker() {
        startForegroundService(new Intent(this, NetBlockerService.class));
        refreshHeader();
    }

    // ---------- 临时放行（首次联网窗口） ----------

    private boolean netcutActive() {
        if (!Util.isProfileOwner(this)) return false;
        String p = dpm.getAlwaysOnVpnPackage(Util.adminComponent());
        return p != null && p.equals(Util.PKG);
    }

    /** 把当前放行名单同步进 DPM lockdownAllowlist（仅在断网开启时调用）。 */
    private void applyAllowlist() {
        NetGrants.purgeUninstalled(this);
        try {
            dpm.setAlwaysOnVpnPackage(Util.adminComponent(), Util.PKG, true,
                    new HashSet<>(NetGrants.active(this).keySet()));
        } catch (Exception e) {
            Util.toast(this, "更新放行名单失败：" + e.getMessage());
        }
    }

    private void grantNet(final AppRow row) {
        NetGrants.grant(this, row.pkg, System.currentTimeMillis() + GRANT_MS);
        if (netcutActive()) {
            applyAllowlist();
            startForegroundService(new Intent(this, NetBlockerService.class)); // 重建 tun 排除规则
        }
        Util.toast(this, "已放行 10 分钟：" + row.label);
        loadApps();
    }

    private void revokeNet(final AppRow row) {
        NetGrants.revoke(this, row.pkg);
        if (netcutActive()) {
            applyAllowlist();
            startForegroundService(new Intent(this, NetBlockerService.class));
        }
        Util.toast(this, "已收回网络：" + row.label);
        loadApps();
    }

    private void requestPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission("android.permission.POST_NOTIFICATIONS") != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 101);
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_VPN_CONSENT) {
            if (resultCode == RESULT_OK) {
                startNetBlocker();
            } else {
                try {
                    dpm.setAlwaysOnVpnPackage(Util.adminComponent(), null, false);
                } catch (Exception ignored) {}
                swNet.setChecked(false);
                refreshHeader();
                Util.toast(this, "未授权 VPN，断网未生效");
            }
        } else if (requestCode == REQ_PICK_APK) {
            if (resultCode == RESULT_OK && data != null && data.getData() != null) {
                installApk(data.getData());
            }
        }
    }

    // ---------- 应用列表 ----------

    private static class AppRow {
        String pkg;
        String label;
        Drawable icon;
        boolean hidden;
        long grantDeadline; // >now 表示已临时放行
        LauncherActivityInfo main; // null 表示已隐藏（launcher 不再列出）
    }

    // ---------- 冻结列表镜像（getHiddenPackages 非公开 API，本地记录 + 系统实态对账） ----------

    private Set<String> hiddenSet() {
        Set<String> s = getSharedPreferences("state", MODE_PRIVATE).getStringSet("hidden", null);
        return s != null ? s : new HashSet<>();
    }

    private void setHiddenPkg(String pkg, boolean hidden) {
        Set<String> s = new HashSet<>(hiddenSet());
        if (hidden) s.add(pkg);
        else s.remove(pkg);
        getSharedPreferences("state", MODE_PRIVATE).edit().putStringSet("hidden", s).apply();
    }

    private void loadApps() {
        if (!Util.isProfileOwner(this)) return;
        List<AppRow> rows = new ArrayList<>();
        Set<String> recorded = hiddenSet();
        Set<String> active = new HashSet<>();
        NetGrants.purgeUninstalled(this);

        if (!showingHidden) {
            for (LauncherActivityInfo info : launcherApps.getActivityList(null, getMainUser())) {
                String pkg = info.getComponentName().getPackageName();
                if (Util.PKG.equals(pkg) || recorded.contains(pkg)) continue;
                AppRow r = new AppRow();
                r.pkg = pkg;
                r.label = info.getLabel().toString();
                r.icon = info.getIcon(0);
                r.main = info;
                r.grantDeadline = NetGrants.deadlineOf(this, pkg);
                rows.add(r);
            }
        }
        // 已冻结的应用不会出现在 LauncherApps 里，仅在"查看已冻结"模式下从本地记录读取并与系统实态对账
        if (showingHidden) {
            for (String pkg : recorded) {
                boolean reallyHidden;
                try {
                    reallyHidden = dpm.isApplicationHidden(Util.adminComponent(), pkg);
                } catch (Exception e) {
                    reallyHidden = false;
                }
                if (!reallyHidden) {
                    setHiddenPkg(pkg, false); // 系统里已解冻/卸载，清理本地记录
                    continue;
                }
                active.add(pkg);
                AppRow r = new AppRow();
                r.pkg = pkg;
                try {
                    r.label = pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString();
                    r.icon = pm.getApplicationIcon(pkg);
                } catch (Exception e) {
                    r.label = pkg;
                }
                r.hidden = true;
                r.grantDeadline = NetGrants.deadlineOf(this, pkg);
                rows.add(r);
            }
        }
        Collections.sort(rows, new Comparator<AppRow>() {
            @Override
            public int compare(AppRow a, AppRow b) {
                return a.label.compareToIgnoreCase(b.label);
            }
        });
        adapter.setData(rows);
        adapter.notifyDataSetChanged();
    }

    private android.os.UserHandle getMainUser() {
        return android.os.Process.myUserHandle();
    }

    private void freezeAll() {
        if (!Util.isProfileOwner(this)) return;
        int n = 0;
        for (LauncherActivityInfo info : launcherApps.getActivityList(null, getMainUser())) {
            String pkg = info.getComponentName().getPackageName();
            if (Util.PKG.equals(pkg)) continue;
            try {
                if (!dpm.isApplicationHidden(Util.adminComponent(), pkg)) {
                    dpm.setApplicationHidden(Util.adminComponent(), pkg, true);
                    setHiddenPkg(pkg, true);
                    n++;
                }
            } catch (Exception ignored) {}
        }
        Util.toast(this, "已冻结 " + n + " 个应用");
        loadApps();
    }

    private void toggleFreeze(AppRow row) {
        try {
            boolean nowHidden = dpm.isApplicationHidden(Util.adminComponent(), row.pkg);
            dpm.setApplicationHidden(Util.adminComponent(), row.pkg, !nowHidden);
            setHiddenPkg(row.pkg, !nowHidden);
            Util.toast(this, nowHidden ? "已解冻：" + row.pkg : "已冻结：" + row.pkg);
        } catch (Exception e) {
            Util.toast(this, "操作失败：" + e.getMessage());
        }
        loadApps();
    }

    private void uninstall(String pkg) {
        NetGrants.revoke(this, pkg); // 卸载后清掉放行记录
        try {
            PackageInstaller pi = pm.getPackageInstaller();
            Intent done = new Intent(this, InstallStatusReceiver.class)
                    .setAction(InstallStatusReceiver.ACTION_STATUS)
                    .putExtra(InstallStatusReceiver.EXTRA_KIND, "uninstall");
            PendingIntent p = PendingIntent.getBroadcast(this, pkg.hashCode(), done, mutableFlags());
            pi.uninstall(pkg, p.getIntentSender());
        } catch (Exception e) {
            Util.toast(this, "卸载失败：" + e.getMessage());
        }
    }

    // ---------- 安装 APK ----------

    private void pickApk() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        startActivityForResult(i, REQ_PICK_APK);
    }

    private void installApk(android.net.Uri uri) {
        try {
            // 拷贝到缓存目录再交给 PackageInstaller
            File tmp = new File(getCacheDir(), "install.apk");
            try (java.io.InputStream in = getContentResolver().openInputStream(uri);
                 java.io.FileOutputStream out = new java.io.FileOutputStream(tmp)) {
                byte[] buf = new byte[65536];
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            }

            PackageInstaller pi = pm.getPackageInstaller();
            PackageInstaller.SessionParams params =
                    new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
            int sessionId = pi.createSession(params);
            PackageInstaller.Session session = pi.openSession(sessionId);
            long size = tmp.length();
            try (OutputStream out = session.openWrite("base", 0, size);
                 FileInputStream in = new FileInputStream(tmp)) {
                byte[] buf = new byte[65536];
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                session.fsync(out);
            }

            Intent status = new Intent(this, InstallStatusReceiver.class)
                    .setAction(InstallStatusReceiver.ACTION_STATUS)
                    .putExtra(InstallStatusReceiver.EXTRA_KIND, "install");
            session.commit(PendingIntent.getBroadcast(this, sessionId, status, mutableFlags()).getIntentSender());
            session.close();
            Util.toast(this, "已提交安装");
        } catch (Exception e) {
            Util.toast(this, "安装失败：" + e.getMessage());
        }
    }

    /** API 31+ 要求显式声明 PendingIntent 可变性（系统会往里填结果 extras）。 */
    private static int mutableFlags() {
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= 31) flags |= PendingIntent.FLAG_MUTABLE;
        return flags;
    }

    // ---------- 列表适配器 ----------

    private class AppAdapter extends BaseAdapter {
        private List<AppRow> data = Collections.emptyList();

        void setData(List<AppRow> rows) { data = rows; }

        boolean anyGranted() {
            long now = System.currentTimeMillis();
            for (AppRow r : data) {
                if (r.grantDeadline > now) return true;
            }
            return false;
        }

        @Override public int getCount() { return data.size(); }
        @Override public Object getItem(int position) { return data.get(position); }
        @Override public long getItemId(int position) { return position; }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            View v = convertView;
            if (v == null) {
                v = getLayoutInflater().inflate(R.layout.list_item_app, parent, false);
            }
            final AppRow row = data.get(position);
            ImageView ivIcon = v.findViewById(R.id.ivIcon);
            TextView tvLabel = v.findViewById(R.id.tvLabel);
            TextView tvPkg = v.findViewById(R.id.tvPkg);
            Button btnNet = v.findViewById(R.id.btnNet);
            Button btnFreeze = v.findViewById(R.id.btnFreeze);
            ImageButton btnUninstall = v.findViewById(R.id.btnUninstall);

            ivIcon.setImageDrawable(row.icon);
            tvLabel.setText(row.label);
            tvPkg.setText(row.pkg + (row.hidden ? "（已冻结）" : ""));

            // 放行按钮：显示剩余时间，点击切换放行/收回
            long now = System.currentTimeMillis();
            boolean granted = row.grantDeadline > now;
            if (granted) {
                long s = (row.grantDeadline - now) / 1000;
                btnNet.setText(String.format("%d:%02d", s / 60, s % 60));
                btnNet.setBackgroundResource(R.drawable.btn_pill_accent);
                btnNet.setTextColor(0xFF2DD4BF);
            } else {
                btnNet.setText(R.string.grant_net);
                btnNet.setBackgroundResource(R.drawable.btn_pill);
                btnNet.setTextColor(0xFFE8F0FA);
            }
            btnNet.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View b) {
                    if (NetGrants.deadlineOf(ManageActivity.this, row.pkg) > System.currentTimeMillis()) {
                        revokeNet(row);
                    } else {
                        grantNet(row);
                    }
                }
            });

            btnFreeze.setText(row.hidden ? R.string.unfreeze : R.string.freeze);
            btnFreeze.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View b) {
                    toggleFreeze(row);
                }
            });
            btnUninstall.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View b) {
                    Toast.makeText(ManageActivity.this, "卸载：" + row.pkg, Toast.LENGTH_SHORT).show();
                    uninstall(row.pkg);
                }
            });
            return v;
        }
    }
}
