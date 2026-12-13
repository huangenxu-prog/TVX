package com.github.tvbox.osc.api;

import android.os.Handler;
import android.os.Looper;

import com.github.tvbox.osc.bean.SourceBean;
import com.github.tvbox.osc.util.MD5;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.net.URI;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Ordered secondary configurations. Loading one never changes the active home or live configuration. */
public final class VodRepositories {
    // Directory entries are lightweight. Bound active network/initialization work separately.
    static final int MAX_DIRECTORY_NODES = 64;
    private static final int MAX_IN_FLIGHT = 2;
    // Never evict a live crawler owner behind an existing card or playback URL.
    // A further heavy repository stays discoverable but is deferred until configuration reset.
    private static final int MAX_HEAVY_OWNERS = 8;
    private final java.util.Set<String> knownUrls = new java.util.LinkedHashSet<>();
    private static final long LOAD_TIMEOUT_MS = 25000;
    private final Handler main = new Handler(Looper.getMainLooper());
    private volatile List<Entry> entries = Collections.emptyList();

    public interface Callback { void complete(List<SourceBean> sites); }

    private static final class Entry {
        final String url;
        final String id;
        final List<Callback> callbacks = new ArrayList<>();
        volatile ApiConfig ready;
        ApiConfig loading;
        boolean queued;
        boolean heavy;

        Entry(String url) {
            this.url = url;
            id = "tvx@" + MD5.string2MD5(url);
        }
    }

    static List<String> readDirectory(String parent, JsonObject directory) {
        JsonArray entries = new JsonArray();
        if (directory.has("urls") && directory.get("urls").isJsonArray()) {
            for (JsonElement item : directory.getAsJsonArray("urls")) entries.add(item);
        }
        if (directory.has("storeHouse") && directory.get("storeHouse").isJsonArray()) {
            for (JsonElement item : directory.getAsJsonArray("storeHouse")) {
                if (!item.isJsonObject()) continue;
                JsonElement url = item.getAsJsonObject().get("sourceUrl");
                if (url == null || !url.isJsonPrimitive() || !url.getAsJsonPrimitive().isString()) continue;
                JsonObject normalized = new JsonObject();
                normalized.add("url", url);
                entries.add(normalized);
            }
        }
        return readUrls(parent, entries);
    }

    static List<String> readUrls(String parent, JsonArray urls) {
        List<String> result = new ArrayList<>();
        if (urls == null) return result;
        for (JsonElement value : urls) {
            if (!value.isJsonObject()) continue;
            JsonObject item = value.getAsJsonObject();
            JsonElement raw = item.get("url");
            if (raw == null || !raw.isJsonPrimitive() || !raw.getAsJsonPrimitive().isString()) continue;
            String address = raw.getAsString().trim();
            if (address.isEmpty()) continue;
            try {
                String[] parts = address.split(";pk;", 2);
                String root = parent.split(";pk;", 2)[0];
                if (!root.contains("://")) root = "http://" + root;
                URI target = URI.create(root).resolve(parts[0]).normalize();
                if (!"https".equalsIgnoreCase(target.getScheme()) && !"http".equalsIgnoreCase(target.getScheme())) continue;
                if (target.getHost() == null || target.getUserInfo() != null) continue;
                String resolved = target.toString();
                if (parts.length == 2 && !parts[1].isEmpty()) resolved += ";pk;" + parts[1];
                if (!result.contains(resolved)) result.add(resolved);
                if (result.size() >= MAX_DIRECTORY_NODES) break;
            } catch (IllegalArgumentException ignored) {
                // Leave invalid entries out of the ordered list.
            }
        }
        return result;
    }

    void replace(List<String> urls) {
        replace(urls, Collections.emptySet());
    }

    synchronized void replace(List<String> urls, java.util.Set<String> excluded) {
        List<Entry> previous = entries;
        List<Entry> replacement = new ArrayList<>();
        knownUrls.clear();
        knownUrls.addAll(excluded);
        for (String url : urls) {
            if (replacement.size() >= MAX_DIRECTORY_NODES || knownUrls.size() >= MAX_DIRECTORY_NODES) break;
            if (knownUrls.add(url)) replacement.add(new Entry(url));
        }
        entries = Collections.unmodifiableList(replacement);
        main.post(() -> {
            for (Entry entry : previous) {
                if (entry.loading != null) entry.loading.abandonVodRepository();
                if (entry.ready != null) entry.ready.abandonVodRepository();
                entry.loading = null;
                entry.queued = false;
                entry.heavy = false;
                List<Callback> callbacks = new ArrayList<>(entry.callbacks);
                entry.callbacks.clear();
                for (Callback callback : callbacks) callback.complete(Collections.emptyList());
            }
        });
    }

    public List<String> ids() {
        List<String> ids = new ArrayList<>();
        for (Entry entry : entries) ids.add(entry.id);
        return ids;
    }

    private Entry registeredOwner(String siteKey) {
        if (siteKey == null) return null;
        int separator = siteKey.indexOf(':');
        if (separator < 0) return null;
        String id = siteKey.substring(0, separator);
        for (Entry entry : entries) {
            if (entry.id.equals(id)) return entry;
        }
        return null;
    }

    ApiConfig owner(String siteKey) {
        Entry entry = registeredOwner(siteKey);
        return entry == null ? null : entry.ready;
    }

    public boolean hasRegisteredOwner(String siteKey) {
        return registeredOwner(siteKey) != null;
    }

    public interface SourceCallback { void complete(SourceBean site); }

    /** Restore a known secondary source on demand for history/favorite detail.
     * Never search a different source or an address outside the active directory. */
    public boolean resolveSource(String siteKey, SourceCallback callback) {
        Entry entry = registeredOwner(siteKey);
        if (entry == null) return false;
        main.post(() -> {
            if (registeredOwner(siteKey) != entry) {
                callback.complete(null);
                return;
            }
            load(entry, sites -> {
                if (registeredOwner(siteKey) == entry) {
                    for (SourceBean site : sites) {
                        if (siteKey.equals(site.getKey())) {
                            callback.complete(site);
                            return;
                        }
                    }
                }
                callback.complete(null);
            });
        });
        return true;
    }

    public void load(String id, Callback callback) {
        main.post(() -> {
            for (Entry entry : entries) {
                if (entry.id.equals(id)) {
                    load(entry, callback);
                    return;
                }
            }
            callback.complete(Collections.emptyList());
        });
    }

    private void load(Entry entry, Callback callback) {
        if (entry.ready != null) {
            callback.complete(entry.ready.getSourceBeanList());
            return;
        }
        entry.callbacks.add(callback);
        if (entry.loading != null || entry.queued) return;
        entry.queued = true;
        pump();
    }

    // All queue and load transitions occur on the main handler.
    private void pump() {
        int active = 0;
        for (Entry entry : entries) if (entry.loading != null) active++;
        for (Entry entry : entries) {
            if (active >= MAX_IN_FLIGHT) break;
            if (!entry.queued || entry.loading != null || entry.ready != null) continue;
            entry.queued = false;
            start(entry);
            active++;
        }
    }

    private boolean reserveHeavy(Entry entry, ApiConfig config) {
        boolean heavy = config.hasCrawlerSites() || config.hasJarParsers();
        if (!heavy) return true;
        int used = 0;
        for (Entry item : entries) if (item.heavy) used++;
        if (used >= MAX_HEAVY_OWNERS) {
            android.util.Log.w("TVXRepositories", "Crawler owner budget reached; deferring crawler sites of " + entry.id);
            return false;
        }
        entry.heavy = true;
        return true;
    }

    private void start(Entry entry) {
        ApiConfig config = new ApiConfig(entry.id);
        entry.loading = config;
        Runnable timeout = () -> finish(entry, config, false);
        main.postDelayed(timeout, LOAD_TIMEOUT_MS);
        ApiConfig.LoadConfigCallback result = new ApiConfig.LoadConfigCallback() {
            private void done(boolean ready) {
                main.post(() -> {
                    main.removeCallbacks(timeout);
                    finish(entry, config, ready);
                });
            }

            @Override public void success() {
                main.post(() -> {
                    if (entry.loading != config || !entries.contains(entry)) return;
                    if (!reserveHeavy(entry, config)) {
                        done(config.retainHttpSitesWithoutCrawler());
                        return;
                    }
                    if (!entry.heavy || config.getSpider().isEmpty()) done(true);
                    else config.loadJar(false, config.getSpider(), new ApiConfig.LoadConfigCallback() {
                        @Override public void success() { done(true); }

                        private void failed() {
                            main.post(() -> {
                                if (entry.loading != config || !entries.contains(entry)) return;
                                // A terminal JAR error must not discard unrelated HTTP sources.
                                // Do not do this on timeout: a loader may still be executing Init.
                                boolean retained = config.retainHttpSitesWithoutCrawler();
                                if (retained) entry.heavy = false;
                                main.removeCallbacks(timeout);
                                finish(entry, config, retained);
                            });
                        }

                        @Override public void retry() { failed(); }
                        @Override public void error(String message) { failed(); }
                    });
                });
            }
            @Override public void directory(List<String> children) {
                main.post(() -> {
                    main.removeCallbacks(timeout);
                    expand(entry, config, children);
                });
            }
            @Override public void retry() { done(false); }
            @Override public void error(String message) { done(false); }
        };
        try {
            config.loadVodRepository(entry.url, result);
        } catch (RuntimeException error) {
            result.error(error.getMessage());
        }
    }

    /** A directory has no playable sites. Replace its slot with child configurations,
     *  keeping already registered leaves and bounding traversal and loader count. */
    private void expand(Entry entry, ApiConfig config, List<String> children) {
        synchronized (this) {
            if (entry.loading != config || !entries.contains(entry)) return;
            List<Entry> next = new ArrayList<>(entries);
            int position = next.indexOf(entry);
            next.remove(position);
            for (String url : children) {
                if (next.size() >= MAX_DIRECTORY_NODES || knownUrls.size() >= MAX_DIRECTORY_NODES) break;
                if (knownUrls.add(url)) next.add(position++, new Entry(url));
            }
            entries = Collections.unmodifiableList(next);
        }
        finish(entry, config, false);
    }

    private void finish(Entry entry, ApiConfig config, boolean success) {
        if (entry.loading != config) return;
        entry.loading = null;
        if (success && entries.contains(entry)) entry.ready = config;
        else {
            entry.heavy = false;
            config.abandonVodRepository();
        }
        List<Callback> callbacks = new ArrayList<>(entry.callbacks);
        entry.callbacks.clear();
        List<SourceBean> sites = entry.ready == null ? Collections.emptyList() : entry.ready.getSourceBeanList();
        for (Callback callback : callbacks) callback.complete(sites);
        pump();
    }
}
