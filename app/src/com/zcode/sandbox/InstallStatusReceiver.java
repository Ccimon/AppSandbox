package com.zcode.sandbox;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInstaller;

/**
 * 接收沙箱内 PackageInstaller 的安装/卸载结果（单一 action，kind extra 区分）。
 * 系统要求用户确认时把确认界面拉起来。
 */
public class InstallStatusReceiver extends BroadcastReceiver {

    public static final String ACTION_STATUS = "com.zcode.sandbox.STATUS";
    public static final String EXTRA_KIND = "kind";

    @Override
    public void onReceive(Context context, Intent intent) {
        int status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
        String message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
        String kind = intent.getStringExtra(EXTRA_KIND);

        switch (status) {
            case PackageInstaller.STATUS_SUCCESS:
                Util.toast(context, "uninstall".equals(kind) ? "已卸载" : "安装成功");
                break;
            case PackageInstaller.STATUS_PENDING_USER_ACTION: {
                // 系统要求用户确认（弹安装确认框），EXTRA_INTENT 是要启动的确认 Activity
                Intent confirm = intent.getParcelableExtra(Intent.EXTRA_INTENT);
                if (confirm != null) {
                    confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    context.startActivity(confirm);
                }
                break;
            }
            default:
                Util.toast(context, (kind != null ? kind : "操作") + "失败："
                        + (message != null ? message : "status=" + status));
                break;
        }
    }
}
