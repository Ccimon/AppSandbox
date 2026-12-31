package com.zcode.sandbox;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** 开机后恢复主空间管控（规则存在且总开关开启时才拉起 VPN）。 */
public class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        if (!Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction())) return;
        if (MainRules.enabled(context) && !MainRules.blocked(context).isEmpty()) {
            context.startForegroundService(new Intent(context, MainNetBlockerService.class));
        }
    }
}
