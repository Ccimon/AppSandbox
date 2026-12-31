package com.zcode.sandbox;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;

/**
 * 主空间原地管控的临时放行记录：pkg -> 放行截止时间戳（独立于沙箱的 NetGrants）。
 * 放行期间该应用被移出黑洞名单（不进 tun），流量恢复正常联网；到期自动收回。
 */
public final class MainGrants {

    private static final String KEY = "main_grants";

    private MainGrants() {}

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("state", Context.MODE_PRIVATE);
    }

    public static Map<String, Long> load(Context c) {
        Map<String, Long> m = new HashMap<>();
        String raw = prefs(c).getString(KEY, "");
        if (raw != null && !raw.isEmpty()) {
            for (String ent : raw.split(";")) {
                int i = ent.indexOf(':');
                if (i > 0) {
                    try {
                        m.put(ent.substring(0, i), Long.parseLong(ent.substring(i + 1)));
                    } catch (NumberFormatException ignored) {}
                }
            }
        }
        return m;
    }

    private static void save(Context c, Map<String, Long> m) {
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, Long> e : m.entrySet()) {
            sb.append(e.getKey()).append(':').append(e.getValue()).append(';');
        }
        prefs(c).edit().putString(KEY, sb.toString()).apply();
    }

    /** 当前仍在有效期内的放行名单。 */
    public static Map<String, Long> active(Context c) {
        long now = System.currentTimeMillis();
        Map<String, Long> out = new HashMap<>();
        for (Map.Entry<String, Long> e : load(c).entrySet()) {
            if (e.getValue() > now) out.put(e.getKey(), e.getValue());
        }
        return out;
    }

    public static long deadlineOf(Context c, String pkg) {
        Long d = load(c).get(pkg);
        return d != null ? d : 0L;
    }

    public static void grant(Context c, String pkg, long until) {
        Map<String, Long> m = load(c);
        m.put(pkg, until);
        save(c, m);
    }

    public static void revoke(Context c, String pkg) {
        Map<String, Long> m = load(c);
        m.remove(pkg);
        save(c, m);
    }

    /** 清掉已过期的记录。返回是否有变化。 */
    public static boolean expireOverdue(Context c) {
        long now = System.currentTimeMillis();
        Map<String, Long> m = load(c);
        boolean changed = false;
        Iterator<Map.Entry<String, Long>> it = m.entrySet().iterator();
        while (it.hasNext()) {
            if (it.next().getValue() <= now) {
                it.remove();
                changed = true;
            }
        }
        if (changed) save(c, m);
        return changed;
    }

    /** 清掉已卸载应用的记录。 */
    public static void purgeUninstalled(Context c) {
        Map<String, Long> m = load(c);
        boolean changed = false;
        Iterator<Map.Entry<String, Long>> it = m.entrySet().iterator();
        while (it.hasNext()) {
            String pkg = it.next().getKey();
            try {
                c.getPackageManager().getApplicationInfo(pkg, 0);
            } catch (Exception e) {
                it.remove();
                changed = true;
            }
        }
        if (changed) save(c, m);
    }
}
