package com.github.tvbox.osc.util;

import java.text.Normalizer;
import java.util.*;

/** Conservative search-card grouping. This is not proof that two media files are identical. */
public final class SearchGroups<T> {
    public static final class Entry<T> {
        public final T item;
        final String site, id, title, type, actor, director, area, language;
        final int year;
        public Entry(T item, String site, String id, String title, int year, String type,
                     String actor, String director, String area, String language) {
            this.item = item; this.site = site; this.id = id;
            this.title = norm(title); this.year = year; this.type = norm(type);
            this.actor = norm(actor); this.director = norm(director);
            this.area = norm(area); this.language = norm(language);
        }
    }
    private static String norm(String text) {
        return Normalizer.normalize(text == null ? "" : text, Normalizer.Form.NFKC)
                .trim().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
    }
    private static boolean agrees(String a, String b) {
        return a.isEmpty() || b.isEmpty() || a.equals(b);
    }
    private static boolean compatible(Entry<?> a, Entry<?> b) {
        boolean sharedCredit = (!a.actor.isEmpty() && a.actor.equals(b.actor))
                || (!a.director.isEmpty() && a.director.equals(b.director));
        return sharedCredit && !a.title.isEmpty() && a.title.equals(b.title) && a.year > 0 && a.year == b.year
                && !a.type.isEmpty() && a.type.equals(b.type)
                && agrees(a.actor,b.actor) && agrees(a.director,b.director)
                && agrees(a.area,b.area) && agrees(a.language,b.language);
    }
    private final List<List<Entry<T>>> groups = new ArrayList<>();
    private final Map<List<String>,List<Entry<T>>> byResource = new HashMap<>();
    private final IdentityHashMap<T,List<Entry<T>>> byItem = new IdentityHashMap<>();
    private final Map<List<Object>,List<List<Entry<T>>>> byWork = new HashMap<>();
    public void clear() { groups.clear(); byResource.clear(); byItem.clear(); byWork.clear(); }
    /** Returns true only when a new visible card is required. */
    public boolean add(Entry<T> e) {
        if (e == null || e.item == null) return false;
        if (e.site == null || e.site.isEmpty() || e.id == null || e.id.isEmpty()) return true;
        List<String> resource = Arrays.asList(e.site,e.id);
        if (byResource.containsKey(resource)) return false;
        List<Object> key = Arrays.asList(e.title,e.year,e.type);
        List<List<Entry<T>>> bucket = byWork.get(key);
        if (bucket == null) { bucket = new ArrayList<>(); byWork.put(key,bucket); }
        List<Entry<T>> match = null;
        for (List<Entry<T>> group : bucket) {
            boolean ok = true;
            for (Entry<T> old : group) if (!compatible(old,e)) { ok = false; break; }
            if (ok) {
                // Conflicting possible groups must not be bridged by a sparse result.
                if (match != null) { match = null; break; }
                match = group;
            }
        }
        boolean visible = match == null;
        if (visible) { match = new ArrayList<>(); groups.add(match); bucket.add(match); }
        match.add(e); byResource.put(resource,match); byItem.put(e.item,match);
        return visible;
    }
    public List<T> alternatives(T item, int limit) {
        List<T> result = new ArrayList<>();
        List<Entry<T>> group = byItem.get(item);
        if (group != null && limit > 0)
            for (Entry<T> entry : group) {
                if (entry.item == item) continue;
                result.add(entry.item);
                if (result.size() >= limit) break;
            }
        return result;
    }
}
