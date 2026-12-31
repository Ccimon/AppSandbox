package com.zcode.sandbox;

import android.app.admin.DevicePolicyManager;
import android.content.ComponentName;
import android.content.Context;
import android.os.Process;
import android.os.UserManager;
import android.widget.Toast;

/** 小工具函数。 */
public final class Util {
    public static final String PKG = "com.zcode.sandbox";

    private Util() {}

    public static ComponentName adminComponent() {
        return new ComponentName(PKG, AdminReceiver.class.getName());
    }

    /** 当前进程是否运行在工作资料（沙箱）内。 */
    public static boolean insideProfile(Context ctx) {
        return ctx.getSystemService(UserManager.class).isManagedProfile();
    }

    /** 本应用是否已经是该资料的 Profile Owner。 */
    public static boolean isProfileOwner(Context ctx) {
        DevicePolicyManager dpm = ctx.getSystemService(DevicePolicyManager.class);
        return dpm.isProfileOwnerApp(PKG);
    }

    public static void toast(Context ctx, String msg) {
        Toast.makeText(ctx, msg, Toast.LENGTH_LONG).show();
    }

    public static int myUserId() {
        return Process.myUserHandle().hashCode();
    }
}
