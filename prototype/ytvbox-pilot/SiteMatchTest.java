import com.github.tvbox.osc.util.SiteMatch;
import java.util.*;
public final class SiteMatchTest {
    private static void check(boolean b,String m){if(!b)throw new AssertionError(m);}
    private static SiteMatch.Work work(String title,int year,String type,String actor,String director,String area,String lang){
        return new SiteMatch.Work(title,year,type,actor,director,area,lang);
    }
    public static void main(String[] args){
        SiteMatch.Work a=work("测试剧",2026,"电视剧","甲","乙","中国","国语");
        check(SiteMatch.sameWork(a,work("测试剧",2026,"电视剧","甲","乙","中国","国语")),"same work");
        check(!SiteMatch.sameWork(a,work("测试剧",2025,"电视剧","甲","乙","中国","国语")),"year");
        check(!SiteMatch.sameWork(a,work("测试剧",2026,"电视剧","丙","乙","中国","国语")),"cast conflict");
        check(!SiteMatch.sameWork(a,work("测试剧",2026,"电视剧","","","中国","国语")),"no corroboration");
        check(!SiteMatch.sameWork(a,work("测试剧",2026,"电视剧","甲","乙","中国","粤语")),"language conflict");
        check(!SiteMatch.sameWork(a,work("测试剧 第二季",2026,"电视剧","甲","乙","中国","国语")),"season");
        String key=SiteMatch.episodeKey(a,Arrays.asList("第05集","第06集","第07集"),1);
        check("episode:6".equals(key),"episode identity");
        check(SiteMatch.indexFor(a,Arrays.asList("EP7","EP6","EP5"),key)==1,"reversed line");
        check(SiteMatch.indexFor(a,Arrays.asList("EP6","第06集"),key)==-1,"ambiguous episode");
        check(SiteMatch.indexFor(a,Arrays.asList("第06集预告","06-07"),key)==-1,"no trailer or bundle");
        check(SiteMatch.indexFor(a,Arrays.asList("第07集"),key)==-1,"no fallback by index");
        SiteMatch.Work movie=work("测试电影",2026,"电影","甲","乙","中国","国语");
        check("film".equals(SiteMatch.episodeKey(movie,Arrays.asList("正片"),0)),"single film");
        check(SiteMatch.indexFor(movie,Arrays.asList("1080p"),"film")==0,"explicit full film label");
        check(SiteMatch.indexFor(movie,Arrays.asList("预告"),"film")==-1,"reject movie trailer");
        check(SiteMatch.indexFor(movie,Arrays.asList("正片","高清"),"film")==-1,"reject multiple film entries");
        check(SiteMatch.indexFor(a,Arrays.asList("正片"),"film")==-1,"series not film");
        SiteMatch.Work sparse=work("测试剧",0,"","","","","");
        check(SiteMatch.mayBeWork(a,sparse),"sparse search result eligible for detail lookup");
        check(!SiteMatch.sameWork(a,sparse),"sparse result never eligible for playback switch");
        check(!SiteMatch.mayBeWork(a,work("测试剧",2025,"电视剧","","","","")),"reject wrong year before lookup");
        check(!SiteMatch.mayBeWork(a,work("测试剧",0,"","","","","粤语")),"reject conflicting language before lookup");
        check(!SiteMatch.mayBeWork(a,work("测试剧2",0,"","","","","")),"exact title required");
        System.out.println("SITE_MATCH_TEST_OK");
    }
}
