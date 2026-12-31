package com.zcode.sandbox;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.LauncherActivityInfo;
import android.content.pm.LauncherApps;
import android.os.Bundle;
import android.os.Process;
import android.os.UserHandle;
import android.view.View;
import android.widget.Button;
import android.widget.TextView;

import java.util.List;

/**
 * 主空间侧：安装引导与状态检测。
 * 在工作资料内被打开时，自动转发到 ManageActivity。
 */
public class MainActivity extends Activity {

    private static final String GUIDE =
            "1) 创建沙箱资料（记住返回的 user id，一般是 10）\n"
          + "adb shell pm create-user --profileOf 0 --managed \"AppSandbox\"\n\n"
          + "2) 把本应用装进所有用户（含沙箱资料）\n"
          + "adb install -r AppSandbox.apk\n\n"
          + "3) 授予沙箱资料内本应用 Profile Owner\n"
          + "adb shell dpm set-profile-owner --user 10 com.zcode.sandbox/.AdminReceiver\n\n"
          + "真机无线调试（免电脑）：开发者选项 → 无线调试 → 配对；\n"
          + "或电脑 adb 连接手机后逐条执行上述命令。详见 README。";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        // 工作资料内打开 → 直接到管理界面
        if (Util.insideProfile(this)) {
            startActivity(new Intent(this, ManageActivity.class));
            finish();
            return;
        }

        setContentView(R.layout.activity_main);

        TextView tvStatus = findViewById(R.id.tvStatus);
        TextView tvGuide = findViewById(R.id.tvGuide);
        Button btnCopy = findViewById(R.id.btnCopy);
        Button btnOpen = findViewById(R.id.btnOpenSandbox);
        Button btnMainControl = findViewById(R.id.btnMainControl);
        Button btnCheck = findViewById(R.id.btnCheck);

        tvGuide.setText(GUIDE);
        tvStatus.setText("主空间（user " + Util.myUserId() + "）");

        btnCopy.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                ClipboardManager cm = getSystemService(ClipboardManager.class);
                cm.setPrimaryClip(ClipData.newPlainText("cmds", GUIDE));
                Util.toast(MainActivity.this, "已复制到剪贴板");
            }
        });

        btnCheck.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                tvStatus.setText(detect());
            }
        });
        btnOpen.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openManageInProfile();
            }
        });
        btnMainControl.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startActivity(new Intent(MainActivity.this, MainControlActivity.class));
            }
        });
    }

    /** 检测沙箱资料与本应用安装情况。 */
    private String detect() {
        LauncherApps la = getSystemService(LauncherApps.class);
        List<UserHandle> profiles = la.getProfiles();
        StringBuilder sb = new StringBuilder();
        sb.append("主空间：user ").append(Util.myUserId()).append('\n');
        for (UserHandle uh : profiles) {
            if (uh.hashCode() == Util.myUserId()) continue;
            List<LauncherActivityInfo> ours = la.getActivityList(Util.PKG, uh);
            sb.append("沙箱资料：user ").append(uh.hashCode());
            sb.append(ours.isEmpty() ? "（本应用未装入，执行第 2 步）" : "（本应用已装入 ✓）");
            sb.append('\n');
        }
        if (profiles.size() <= 1) sb.append("未发现沙箱资料，请先执行第 1 步\n");
        sb.append("断网/冻结需在沙箱内的管理页操作（资料应用列表里的「应用沙箱」）");
        return sb.toString();
    }

    /** 通过 LauncherApps 直接拉起沙箱资料内本应用的入口。 */
    private void openManageInProfile() {
        LauncherApps la = getSystemService(LauncherApps.class);
        for (UserHandle uh : la.getProfiles()) {
            if (uh.hashCode() == Util.myUserId()) continue;
            List<LauncherActivityInfo> ours = la.getActivityList(Util.PKG, uh);
            if (!ours.isEmpty()) {
                ComponentName cn = ours.get(0).getComponentName();
                try {
                    la.startMainActivity(cn, uh, null, null);
                    return;
                } catch (Exception e) {
                    Util.toast(this, "拉起失败：" + e.getMessage());
                    return;
                }
            }
        }
        Util.toast(this, "未检测到沙箱内的本应用，先执行第 1、2 步");
    }
}
