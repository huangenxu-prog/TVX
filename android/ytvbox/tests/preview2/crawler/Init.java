package com.github.catvod.spider;
import android.content.Context;
public final class Init {
    public static volatile boolean ready;
    public static void init(Context context) { ready = context != null; }
}
