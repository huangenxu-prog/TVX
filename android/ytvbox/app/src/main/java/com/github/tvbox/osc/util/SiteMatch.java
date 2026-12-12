package com.github.tvbox.osc.util;

import java.text.Normalizer;
import java.util.*;
import java.util.regex.Pattern;

/** Conservative cross-site identity and episode matching; independent of Android. */
public final class SiteMatch {
    private SiteMatch() {}
    private static String norm(String s) {
        return Normalizer.normalize(s == null ? "" : s, Normalizer.Form.NFKC)
                .trim().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
    }
    private static boolean knownEqual(String a, String b) {
        return !norm(a).isEmpty() && norm(a).equals(norm(b));
    }
    private static boolean noConflict(String a, String b) {
        return norm(a).isEmpty() || norm(b).isEmpty() || knownEqual(a,b);
    }
    public static final class Work {
        public final String title, type, actor, director, area, language;
        public final int year;
        public Work(String title, int year, String type, String actor, String director, String area, String language) {
            this.title=title; this.year=year; this.type=type; this.actor=actor; this.director=director;
            this.area=area; this.language=language;
        }
    }
    /** Only a prefilter for sparse search results; full details must pass sameWork. */
    public static boolean mayBeWork(Work a, Work b) {
        return a != null && b != null && knownEqual(a.title,b.title)
                && (b.year <= 0 || a.year == b.year)
                && noConflict(a.type,b.type) && noConflict(a.actor,b.actor)
                && noConflict(a.director,b.director) && noConflict(a.area,b.area)
                && noConflict(a.language,b.language);
    }
    public static boolean sameWork(Work a, Work b) {
        return a != null && b != null && a.year > 0 && a.year == b.year
                && knownEqual(a.title,b.title) && knownEqual(a.type,b.type)
                && (knownEqual(a.actor,b.actor) || knownEqual(a.director,b.director))
                && noConflict(a.actor,b.actor) && noConflict(a.director,b.director)
                && noConflict(a.area,b.area) && noConflict(a.language,b.language);
    }
    private static final Pattern FILM_LABEL = Pattern.compile("(?:正片|完整版|电影|高清|超清|蓝光|hd|fhd|uhd|bd|1080p|720p|4k)");
    private static boolean filmLabel(Work work,String label) {
        String type=norm(work.type), value=norm(label);
        return type.contains("电影") && !type.contains("电视剧")
                && (knownEqual(work.title,label) || FILM_LABEL.matcher(value).matches());
    }
    public static String episodeKey(Work work, List<String> line, int index) {
        if (work == null || line == null || index < 0 || index >= line.size()) return null;
        int n=LineFallback.number(line.get(index));
        if (n > 0) {
            int count=0;
            for (String label:line) if (LineFallback.number(label)==n) count++;
            return count==1 ? "episode:"+n : null;
        }
        return line.size()==1 && filmLabel(work,line.get(index)) ? "film" : null;
    }
    public static int indexFor(Work work,List<String> line,String key) {
        if (key == null || line == null) return -1;
        int found=-1;
        for (int i=0;i<line.size();i++) if (key.equals(episodeKey(work,line,i))) {
            if (found>=0) return -1;
            found=i;
        }
        return found;
    }
}
