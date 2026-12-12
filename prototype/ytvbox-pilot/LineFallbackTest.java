import com.github.tvbox.osc.util.LineFallback;
import java.util.*;
public final class LineFallbackTest {
    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }
    public static void main(String[] args) {
        LineFallback f = new LineFallback();
        Map<String,List<String>> lines = new LinkedHashMap<>();
        lines.put("a", Arrays.asList("第05集","第06集","第07集"));
        lines.put("ambiguous", Arrays.asList("06","EP6"));
        lines.put("trailer", Arrays.asList("第06集预告"));
        lines.put("b", Arrays.asList("EP7","EP6","EP5"));
        lines.put("c", Arrays.asList("第6集"));
        LineFallback.Target t = f.next("site","vod","a",1,lines);
        check(t != null && "b".equals(t.flag) && t.index == 1, "unique episode on reversed line");
        t = f.next("site","vod","b",1,lines);
        check(t != null && "c".equals(t.flag) && t.index == 0, "next eligible line");
        check(f.next("site","vod","c",0,lines) == null, "no cycles");
        f.reset();
        check(f.next("site","vod","a",1,lines) != null, "new selection");
        check(f.next("site","vod","ambiguous",0,lines) == null, "reject ambiguous current line");
        check(LineFallback.number("第06集预告") == -1 && LineFallback.number("S2E06") == -1 && LineFallback.number("06-07") == -1, "reject unsupported labels");
        check(LineFallback.number("０６") == 6, "full width digits");
        Map<String,List<String>> many = new LinkedHashMap<>();
        for(int i=0;i<8;i++) many.put("l"+i, Arrays.asList("06"));
        f.reset();
        for(int i=0;i<3;i++) {
            t=f.next("site","vod","l"+i,0,many);
            check(t != null && t.flag.equals("l"+(i+1)), "bounded alternate order");
        }
        check(f.next("site","vod","l3",0,many) == null, "attempt ceiling");
        com.github.tvbox.osc.util.SiteMatch.Work movie = new com.github.tvbox.osc.util.SiteMatch.Work("测试电影",2026,"电影","","","","");
        Map<String,List<String>> films = new LinkedHashMap<>();
        films.put("a", Arrays.asList("正片"));
        films.put("trailer", Arrays.asList("预告"));
        films.put("b", Arrays.asList("高清"));
        f.reset();
        t=f.next("site","film","a",0,films,movie);
        check(t!=null && "b".equals(t.flag) && t.index==0,"same-site full film alternate");
        check(f.next("site","film","b",0,films,movie)==null,"film no loop or trailer");
        System.out.println("LINE_FALLBACK_TEST_OK");
    }
}
