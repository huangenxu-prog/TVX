package com.github.tvbox.osc.util;

/** Normalize local shared-storage locations without altering remote URLs. */
public final class ConfigInput {
    private ConfigInput() { }

    public static String location(String input) {
        if (input == null) return "";
        String value = input.trim();
        if (value.startsWith("./")) return "clan://localhost/" + value.substring(2);
        if (value.startsWith("file://")) {
            String path = value.substring(7);
            String shared = sharedRelative(path);
            if (shared != null) return "clan://localhost/" + shared;
            if (!path.startsWith("/")) return "clan://localhost/" + path;
            return value;
        }
        String shared = sharedRelative(value);
        return shared == null ? value : "clan://localhost/" + shared;
    }

    private static String sharedRelative(String path) {
        for (String prefix : new String[]{"/storage/emulated/0/", "/sdcard/", "/mnt/sdcard/"}) {
            if (path.startsWith(prefix)) return path.substring(prefix.length());
        }
        return null;
    }

    public static boolean isLocal(String address) {
        if (address == null) return false;
        if (address.startsWith("clan://localhost/") || address.startsWith("file://")) return true;
        // A directory resolves its relative child paths through the same local file server.
        // Treat those aliases as local too; otherwise stale on-disk HTTP cache wins on reload.
        try {
            java.net.URI uri = java.net.URI.create(address.split(";pk;", 2)[0]);
            return "http".equalsIgnoreCase(uri.getScheme())
                    && ("127.0.0.1".equals(uri.getHost()) || "localhost".equalsIgnoreCase(uri.getHost()))
                    && uri.getUserInfo() == null && uri.getPath() != null
                    && uri.getPath().startsWith("/file/");
        } catch (IllegalArgumentException ignored) {
            return false;
        }
    }

    /** Strip only leading BOM, whitespace and comments; preserve quoted content. */
    public static String plainObject(String input) {
        if (input == null) return null;
        int pos = 0;
        while (pos < input.length()) {
            char ch = input.charAt(pos);
            if (ch == '\uFEFF' || Character.isWhitespace(ch)) { pos++; continue; }
            if (input.startsWith("//", pos)) {
                int end = input.indexOf('\n', pos + 2);
                if (end < 0) return null;
                pos = end + 1;
                continue;
            }
            if (input.startsWith("/*", pos)) {
                int end = input.indexOf("*/", pos + 2);
                if (end < 0) return null;
                pos = end + 2;
                continue;
            }
            return ch == '{' ? input.substring(pos) : null;
        }
        return null;
    }
}
