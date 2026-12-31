package com.zcode.sandbox;

import android.content.Context;
import android.content.Intent;
import android.app.admin.DeviceAdminReceiver;

/** Profile Owner 组件。被 dpm set-profile-owner 激活后，本应用在沙箱资料内获得管理权。 */
public class AdminReceiver extends DeviceAdminReceiver {
    @Override
    public CharSequence onDisableRequested(Context context, Intent intent) {
        return "关闭管理员将失去对沙箱的控制（断网、冻结、安装管理全部失效）。确定要关闭吗？";
    }
}
