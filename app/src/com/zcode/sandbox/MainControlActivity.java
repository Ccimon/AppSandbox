package com.zcode.sandbox;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.LauncherActivityInfo;
import android.content.pm.LauncherApps;
import android.content.pm.PackageManager;
import android.graphics.drawable.Drawable;
import android.net.VpnService;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.CompoundButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.Switch;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;

/**
 * 主空间原地管控界面：总开关 + 应用列表。
 * 被管控的应用原地保留数据，仅被断网（主空间 VPN 引流进黑洞）。
 */
public class MainControlActivity extends Activity {

    private static final int REQ_VPN_CONSENT = 51;
    /** 临时放行窗口时长。 */
    private static final long GRANT_MS = 10 * 60 * 1000L;

    private Switch swMaster;
    private TextView tvMainStatus;
    private LinearLayout masterCard;
    private ListView lstMain;
    private MainAdapter adapter;

    private final android.os.Handler uiHandler = new android.os.Handler();
    private final Runnable uiTick = new Runnable() {
        @Override
        public void run() {
            if (adapter != null && adapter.anyGranted()) {
                adapter.notifyDataSetChanged();
            }
            uiHandler.postDelayed(this, 1000);
        }
    };

    private static class Row {
        String pkg;
        String label;
        Drawable icon;
        boolean blocked;
        long grantDeadline; // >now 表示放行窗口内
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main_control);

        swMaster = findViewById(R.id.swMaster);
        tvMainStatus = findViewById(R.id.tvMainStatus);
        masterCard = findViewById(R.id.masterCard);
        lstMain = findViewById(R.id.lstMain);

        adapter = new MainAdapter();
        lstMain.setAdapter(adapter);

        swMaster.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(CompoundButton b, boolean checked) {
                if (!b.isPressed()) return; // 程序性变更不触发
                if (checked) enableMain();
                else disableMain();
            }
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshHeader();
        loadApps();
        selfHeal();
        uiHandler.postDelayed(uiTick, 1000);
    }

    @Override
    protected void onPause() {
        uiHandler.removeCallbacks(uiTick);
        super.onPause();
    }

    /** 放行 10 分钟：把该应用从黑洞名单摘出（需总开关开启才实际生效）。 */
    private void grantNet(final Row row) {
        MainGrants.grant(this, row.pkg, System.currentTimeMillis() + GRANT_MS);
        if (MainRules.enabled(this)) {
            restartMainCut();
            Util.toast(this, "已放行 10 分钟：" + row.label);
        } else {
            Util.toast(this, "放行名单已记录，总开关开启后生效");
        }
        loadApps();
    }

    private void revokeNet(final Row row) {
        MainGrants.revoke(this, row.pkg);
        if (MainRules.enabled(this)) {
            restartMainCut();
            Util.toast(this, "已收回网络：" + row.label);
        }
        loadApps();
    }

    /** 重建 tun（放行名单变化后重新建立）。 */
    private void restartMainCut() {
        startForegroundService(new Intent(this, MainNetBlockerService.class));
        refreshHeader();
    }

    /** 进程可能被系统/厂商清理：只要开关开着且名单非空，进页面就重新拉起管控 VPN。 */
    private void selfHeal() {
        if (MainRules.enabled(this) && !MainRules.blocked(this).isEmpty()
                && VpnService.prepare(this) == null) {
            startForegroundService(new Intent(this, MainNetBlockerService.class));
        }
    }

    private void refreshHeader() {
        boolean on = MainRules.enabled(this);
        int n = MainRules.blocked(this).size();
        swMaster.setChecked(on);
        tvMainStatus.setText(on
                ? "管控中 · " + n + " 个应用已被断网"
                : "未开启 · 主空间应用不受影响");
        masterCard.setBackgroundResource(on ? R.drawable.bg_card_accent : R.drawable.bg_card);
    }

    private void enableMain() {
        requestPermissionIfNeeded();
        if (MainRules.blocked(this).isEmpty()) {
            Util.toast(this, "请先在下方列表勾选要管控的应用");
            swMaster.setChecked(false);
            return;
        }
        Intent prepare = VpnService.prepare(this);
        if (prepare != null) {
            startActivityForResult(prepare, REQ_VPN_CONSENT);
            return;
        }
        startMainCut();
    }

    private void disableMain() {
        MainRules.setEnabled(this, false);
        stopService(new Intent(this, MainNetBlockerService.class));
        refreshHeader();
        Util.toast(this, "主空间管控已关闭");
    }

    private void startMainCut() {
        MainRules.setEnabled(this, true);
        startForegroundService(new Intent(this, MainNetBlockerService.class));
        refreshHeader();
    }

    private void requestPermissionIfNeeded() {
        if (android.os.Build.VERSION.SDK_INT >= 33
                && checkSelfPermission("android.permission.POST_NOTIFICATIONS") != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 201);
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_VPN_CONSENT) {
            if (resultCode == RESULT_OK) {
                startMainCut();
                Util.toast(this, "主空间管控已开启");
            } else {
                swMaster.setChecked(false);
                Util.toast(this, "未授权 VPN，管控未生效");
            }
        }
    }

    private void loadApps() {
        LauncherApps la = getSystemService(LauncherApps.class);
        List<Row> rows = new ArrayList<>();
        HashSet<String> seen = new HashSet<>();
        MainGrants.purgeUninstalled(this);
        for (LauncherActivityInfo info : la.getActivityList(null, android.os.Process.myUserHandle())) {
            String pkg = info.getComponentName().getPackageName();
            if (Util.PKG.equals(pkg) || !seen.add(pkg)) continue;
            Row r = new Row();
            r.pkg = pkg;
            r.label = info.getLabel().toString();
            r.icon = info.getIcon(0);
            r.blocked = MainRules.blocked(this).contains(pkg);
            r.grantDeadline = MainGrants.deadlineOf(this, pkg);
            rows.add(r);
        }
        Collections.sort(rows, new Comparator<Row>() {
            @Override
            public int compare(Row a, Row b) {
                return a.label.compareToIgnoreCase(b.label);
            }
        });
        adapter.setData(rows);
        adapter.notifyDataSetChanged();
    }

    private class MainAdapter extends BaseAdapter {
        private List<Row> data = Collections.emptyList();

        void setData(List<Row> rows) { data = rows; }

        boolean anyGranted() {
            long now = System.currentTimeMillis();
            for (Row r : data) {
                if (r.blocked && r.grantDeadline > now) return true;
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
                v = getLayoutInflater().inflate(R.layout.list_item_main, parent, false);
            }
            final Row row = data.get(position);
            ImageView ivIcon = v.findViewById(R.id.ivIcon);
            TextView tvLabel = v.findViewById(R.id.tvLabel);
            TextView tvPkg = v.findViewById(R.id.tvPkg);
            Button btnNet = v.findViewById(R.id.btnNet);
            Switch swBlock = v.findViewById(R.id.swBlock);

            ivIcon.setImageDrawable(row.icon);
            tvLabel.setText(row.label);
            tvPkg.setText(row.pkg);

            swBlock.setOnCheckedChangeListener(null); // 复用 View 防误触发
            swBlock.setChecked(row.blocked);
            swBlock.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
                @Override
                public void onCheckedChanged(CompoundButton b, boolean checked) {
                    MainRules.setBlocked(MainControlActivity.this, row.pkg, checked);
                    if (!checked) {
                        MainGrants.revoke(MainControlActivity.this, row.pkg); // 取消管控连带收回放行
                    }
                    if (MainRules.enabled(MainControlActivity.this)) {
                        // 重建 tun 的 allowed 名单
                        startForegroundService(new Intent(MainControlActivity.this, MainNetBlockerService.class));
                    } else if (checked) {
                        Util.toast(MainControlActivity.this, "已加入管控名单，打开总开关后生效");
                    }
                    refreshHeader();
                    loadApps();
                }
            });

            // 放行按钮：仅在管控开启时出现，放行中显示倒计时
            long now = System.currentTimeMillis();
            boolean granted = row.blocked && row.grantDeadline > now;
            if (row.blocked) {
                btnNet.setVisibility(View.VISIBLE);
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
                        if (MainGrants.deadlineOf(MainControlActivity.this, row.pkg) > System.currentTimeMillis()) {
                            revokeNet(row);
                        } else {
                            grantNet(row);
                        }
                    }
                });
            } else {
                btnNet.setVisibility(View.GONE);
            }
            return v;
        }
    }
}
