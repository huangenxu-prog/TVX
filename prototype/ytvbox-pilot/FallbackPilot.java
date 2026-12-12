import java.text.Normalizer;
import java.util.*;
import java.util.regex.*;

/** Android-independent prototype. No network, player, or provider dependencies. */
public final class FallbackPilot {
    private static final Pattern EP = Pattern.compile("(?:第\\s*0*([1-9][0-9]{0,2})\\s*[集话]|(?:EP?|第)?\\s*0*([1-9][0-9]{0,2}))", Pattern.CASE_INSENSITIVE);
    static String norm(String s) {
        return Normalizer.normalize(s == null ? "" : s, Normalizer.Form.NFKC).trim().toLowerCase(Locale.ROOT);
    }
    static int episode(String label) {
        Matcher m = EP.matcher(norm(label));
        if (!m.matches()) return -1;
        return Integer.parseInt(m.group(1) != null ? m.group(1) : m.group(2));
    }
    public static final class Candidate {
        final List<String> id;
        final String title, type, edition, label;
        final int year;
        final boolean allowed;
        public Candidate(String warehouse, String site, String vod, String line, String item,
                         String title, int year, String type, String edition, String label, boolean allowed) {
            this.id = Collections.unmodifiableList(Arrays.asList(warehouse, site, vod, line, item));
            for (String part : id) if (part == null || part.trim().isEmpty()) throw new IllegalArgumentException("missing identity");
            this.title = norm(title); this.year = year; this.type = norm(type);
            this.edition = norm(edition); this.label = label; this.allowed = allowed;
        }
        boolean sameVod(Candidate c) { return id.subList(0, 3).equals(c.id.subList(0, 3)); }
        boolean sameWork(Candidate c) {
            if (sameVod(c)) return true;
            return !title.isEmpty() && title.equals(c.title) && year > 0 && year == c.year
                && !type.isEmpty() && type.equals(c.type) && !edition.isEmpty() && edition.equals(c.edition);
        }
        boolean matches(Candidate c) {
            return allowed && sameWork(c) && episode(label) > 0 && episode(label) == episode(c.label);
        }
    }
    public static final class Attempt {
        public final long token;
        public final Candidate candidate;
        Attempt(long token, Candidate candidate) { this.token = token; this.candidate = candidate; }
    }
    public static final class Session {
        private final ArrayDeque<Candidate> queue = new ArrayDeque<>();
        private long generation;
        private Attempt active;
        private boolean confirmed;
        // One session per explicit user episode selection; no cross-warehouse attempts yet.
        public synchronized Attempt begin(Candidate selected, List<Candidate> candidates, int budget) {
            cancel();
            if (budget < 1) throw new IllegalArgumentException("budget");
            Set<List<String>> seen = new HashSet<>();
            queue.add(selected); seen.add(selected.id);
            for (int pass = 0; pass < 2; pass++) for (Candidate c : candidates) {
                if (queue.size() >= budget) break;
                if (!selected.id.get(0).equals(c.id.get(0)) || !selected.allowed || !c.matches(selected)) continue;
                if (c.sameVod(selected) != (pass == 0)) continue;
                if (seen.add(c.id)) queue.add(c);
            }
            return advance();
        }
        private Attempt advance() {
            confirmed = false;
            Candidate c = queue.poll();
            active = c == null ? null : new Attempt(++generation, c);
            return active;
        }
        public synchronized boolean isCurrent(long token) { return active != null && active.token == token; }
        public synchronized boolean confirm(long token, boolean playing, long progressDeltaMs) {
            if (!isCurrent(token) || !playing || progressDeltaMs < 1000) return false;
            confirmed = true; return true;
        }
        public synchronized boolean isConfirmed() { return confirmed; }
        // Call only after original player retry has exhausted, not on pause or ordinary buffering.
        public synchronized Attempt failed(long token) { return isCurrent(token) ? advance() : null; }
        public synchronized void cancel() { generation++; queue.clear(); active = null; confirmed = false; }
    }
    static Candidate c(String warehouse, String site, String vod, String line, String label, int year, String edition, boolean allowed) {
        return new Candidate(warehouse, site, vod, line, label, "Test drama", year, "series", edition, label, allowed);
    }
    static void check(boolean value, String message) { if (!value) throw new AssertionError(message); }
    public static void main(String[] args) {
        check(episode("第06集") == 6 && episode("EP6") == 6 && episode("０６") == 6, "normalization");
        for (String s : Arrays.asList("第6集预告", "06-07", "S02E06", "第06集下", "特别篇06", "2026-06-01")) check(episode(s) == -1, s);
        Candidate a = c("w", "a", "1", "l1", "第06集", 2026, "full", true);
        Candidate same = c("w", "a", "1", "l2", "EP6", 0, "", true);
        Candidate b = c("w", "b", "1", "l1", "06", 2026, "full", true);
        Candidate wrong = c("w", "c", "1", "l1", "07", 2026, "full", true);
        Candidate old = c("w", "d", "1", "l1", "06", 2020, "full", true);
        Candidate cut = c("w", "e", "1", "l1", "06", 2026, "cut", true);
        Candidate unknown = c("w", "f", "1", "l1", "06", 2026, "", true);
        Candidate locked = c("w", "g", "1", "l1", "06", 2026, "full", false);
        Candidate other = c("x", "b", "1", "l1", "06", 2026, "full", true);
        List<Candidate> all = Arrays.asList(b, wrong, old, cut, unknown, locked, other, same, b);
        Session s = new Session(); Attempt x = s.begin(a, all, 5);
        check(x.candidate == a && !s.confirm(x.token, true, 0), "initial / no false success");
        long stale = x.token; x = s.failed(x.token); check(x.candidate == same, "same site first");
        check(!s.confirm(stale, true, 5000) && s.failed(stale) == null, "ignore stale callback");
        x = s.failed(x.token); check(x.candidate == b, "cross site same episode");
        check(s.confirm(x.token, true, 1200) && s.isConfirmed(), "real progress required");
        check(s.failed(x.token) == null, "all invalid or duplicate candidates excluded");
        x = s.begin(a, all, 1); check(s.failed(x.token) == null, "bounded attempts");
        x = s.begin(a, all, 5); s.cancel(); check(!s.isCurrent(x.token), "cancel");
        System.out.println("FALLBACK_PILOT_OK");
    }
}
