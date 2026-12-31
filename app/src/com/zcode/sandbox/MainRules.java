package com.zcode.sandbox;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.HashSet;
import java.util.Set;

/** 主空间原地管控规则：总开关 + 被断网应用名单（持久化）。 */
public final class MainRules {

    private MainRules() {}

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("state", Context.MODE_PRIVATE);
    }

    public static boolean enabled(Context c) {
        return prefs(c).getBoolean("main_enabled", false);
    }

    public static void setEnabled(Context c, boolean enabled) {
        prefs(c).edit().putBoolean("main_enabled", enabled).apply();
    }

    /** 被管控（断网）的主空间应用名单。 */
    public static Set<String> blocked(Context c) {
        Set<String> s = prefs(c).getStringSet("main_block", null);
        return s != null ? s : new HashSet<>();
    }

    public static void setBlocked(Context c, String pkg, boolean block) {
        Set<String> s = new HashSet<>(blocked(c));
        if (block) s.add(pkg);
        else s.remove(pkg);
        prefs(c).edit().putStringSet("main_block", s).apply();
    }
}
