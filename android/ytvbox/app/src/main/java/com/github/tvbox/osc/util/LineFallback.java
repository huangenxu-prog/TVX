package com.github.tvbox.osc.util;

import java.text.Normalizer;
import java.util.*;
import java.util.regex.*;

/** Bounded, same-detail line fallback. No network or player dependencies. */
public final class LineFallback {
    private static final Pattern NUMBER = Pattern.compile("(?:第\\s*0*([1-9][0-9]{0,2})\\s*[集话]|(?:EP)?\\s*0*([1-9][0-9]{0,2}))", Pattern.CASE_INSENSITIVE);
    private final Set<String> tried = new HashSet<>();
    private List<String> identity;
    public static final class Target {
        public final String flag;
        public final int index;
        public Target(String flag, int index) { this.flag = flag; this.index = index; }
    }
    public static int number(String label) {
        if (label == null) return -1;
        Matcher m = NUMBER.matcher(Normalizer.normalize(label, Normalizer.Form.NFKC).trim());
        return m.matches() ? Integer.parseInt(m.group(1) == null ? m.group(2) : m.group(1)) : -1;
    }
    private static int unique(List<String> labels, int number) {
        if (labels == null || number < 1) return -1;
        int found = -1;
        for (int i = 0; i < labels.size(); i++) {
            if (number(labels.get(i)) != number) continue;
            if (found >= 0) return -1;
            found = i;
        }
        return found;
    }
    public void reset() { identity = null; tried.clear(); }
    public Target next(String site, String vod, String flag, int index, Map<String,List<String>> lines) {
        return next(site,vod,flag,index,lines,null);
    }
    public Target next(String site, String vod, String flag, int index, Map<String,List<String>> lines, SiteMatch.Work work) {
        if (site == null || vod == null || flag == null || lines == null) return null;
        List<String> current = lines.get(flag);
        if (current == null || index < 0 || index >= current.size()) return null;
        int ep = number(current.get(index));
        String matchKey = work == null ? (ep > 0 && unique(current,ep)==index ? "episode:"+ep : null)
                : SiteMatch.episodeKey(work,current,index);
        if (matchKey == null) return null;
        List<String> key = Arrays.asList(site, vod, matchKey);
        if (!key.equals(identity)) { reset(); identity = key; }
        tried.add(flag);
        if (tried.size() >= 4) return null;
        for (Map.Entry<String,List<String>> entry : lines.entrySet()) {
            if (entry.getKey() == null || tried.contains(entry.getKey())) continue;
            int match = work == null ? unique(entry.getValue(),ep) : SiteMatch.indexFor(work,entry.getValue(),matchKey);
            if (match >= 0) {
                tried.add(entry.getKey());
                return new Target(entry.getKey(), match);
            }
        }
        return null;
    }
}
