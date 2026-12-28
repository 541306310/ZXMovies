package cn.zx.movies;

import android.app.Activity;
import android.app.Instrumentation;
import android.os.Bundle;
import org.json.*;
import java.util.*;

public final class CatalogChecks extends Instrumentation {
    private boolean online,coverage;
    @Override public void onCreate(Bundle args){
        super.onCreate(args);online=args!=null&&"true".equals(args.getString("playlists"));coverage=args!=null&&"true".equals(args.getString("coverage"));start();
    }
    String titleAudit()throws Exception{
        JSONArray sample=new JSONArray(Catalog.text(getContext().getAssets().open("channel-titles.json")));
        StringBuilder out=new StringBuilder();
        int[] hits=new int[3];int[] counts=new int[3];
        java.util.concurrent.ExecutorService workers=java.util.concurrent.Executors.newFixedThreadPool(3);
        try{
            List<java.util.concurrent.Callable<String>> jobs=new ArrayList<>();
            for(int i=0;i<sample.length();i++){
                JSONArray tuple=sample.getJSONArray(i);
                String title=tuple.getString(1);
                int group=tuple.getInt(0);counts[group]++;
                String kind=new String[]{"movie","series","show"}[group];
                jobs.add(()->{
                    String key=TitleSearch.normalize(title);
                    for(String name:new String[]{"红牛","魔都","量子","无尽","最大","极速","虎牙","百度资源"}){
                        String api=Sources.DEFAULTS.get(name);
                        try{
                            List<Film> rows=Sources.browseOnly(api)?RecentIndex.search(getTargetContext(),name,api,title,1,new boolean[1],true)
                                    :Catalog.query(name,api,title,1,"",0,new boolean[1],true);
                            for(Film row:rows){
                                String match=TitleSearch.normalize(row.title);
                                if(!kind.equals(row.kind())||!row.matches(key)||row.episodes.isEmpty())continue;
                                if(!match.equals(key)&&!match.equals(key+row.year)&&!match.matches(java.util.regex.Pattern.quote(key)+"(普通话|国语|粤语)版?")
                                        &&!match.equals(key.replaceAll("第([0-9]+)季","$1")))continue;
                                String ep=row.latestEpisode();
                                if(row.genre.contains("综艺")&&Film.bonus(ep))continue;
                                for(String link:row.episodes.get(ep).values()){
                                    if(Playlist.supports(link)&&Playlist.inspect(link).state==Playlist.State.READY)
                                        return title+" -> "+row.title+" "+ep+" "+name+(row.ongoing?" (ongoing)":"");
                                }
                            }
                        }catch(Exception ignored){}
                    }
                    return "MISS "+title;
                });
            }
            int pos=0;
            for(java.util.concurrent.Future<String> job:workers.invokeAll(jobs,150,java.util.concurrent.TimeUnit.SECONDS)){
                String row=job.isCancelled()?"MISS timeout":job.get();
                if(!row.startsWith("MISS"))hits[sample.getJSONArray(pos).getInt(0)]++;
                out.append(row).append("\n");pos++;
            }
            return out.append("Titles with readable playlist ").append(Arrays.toString(hits)).append(" of ").append(Arrays.toString(counts)).append("\n").toString();
        }finally{workers.shutdownNow();}
    }
    static String playlistAudit()throws Exception{
        java.util.concurrent.ExecutorService workers=java.util.concurrent.Executors.newFixedThreadPool(6);
        try{
            List<java.util.concurrent.Callable<String>> jobs=new ArrayList<>();
            for(Map.Entry<String,String> source:Sources.DEFAULTS.entrySet()){
                for(int section=0;section<4;section++){
                    int tab=section;
                    jobs.add(()->{
                        String url=source.getValue();
                        int type=Sources.type(url,tab,Sources.homeGenre(url,tab));
                        try{
                            List<Film> rows=Catalog.query(source.getKey(),url,"",1,"",type,new boolean[1],tab==3);
                            if(tab==3)rows.removeIf(f->!f.ongoing);
                            for(Film row:rows){
                                String ep=row.latestEpisode();
                                if(row.genre.contains("综艺")&&Film.bonus(ep))continue;
                                for(String link:row.episodes.get(ep).values()){
                                    if(Playlist.supports(link))return source.getKey()+" "+Sources.TABS[tab]+" "+row.title+" "+ep+" "+Playlist.inspect(link).state;
                                }
                            }
                            return source.getKey()+" "+Sources.TABS[tab]+" NO_MATCH";
                        }catch(Exception ex){return source.getKey()+" "+Sources.TABS[tab]+" "+ex.getClass().getSimpleName();}
                    });
                }
            }
            StringBuilder output=new StringBuilder();
            for(java.util.concurrent.Future<String> job:workers.invokeAll(jobs,80,java.util.concurrent.TimeUnit.SECONDS))
                output.append(job.isCancelled()?"timeout":job.get()).append("\n");
            return output.toString();
        }finally{workers.shutdownNow();}
    }
    private static void check(boolean ok,String reason){if(!ok)throw new AssertionError(reason);}
    @Override public void onStart(){
        Bundle result=new Bundle();
        try{
            String sample="{\"sites\":[{\"name\":\"甲\",\"api\":\"https://a.example/xml\",\"type\":0},"
                    +"{\"name\":\"乙\",\"api\":\"https://b.example/json\",\"type\":1},"
                    +"{\"name\":\"插件\",\"api\":\"csp_Example\",\"type\":3}]}";
            check(Catalog.importConfig(sample).size()==2,"config import");
            Film a=Catalog.xml("甲","<rss><list><video><name><![CDATA[连续剧]]></name><year>2026</year>"
                    +"<dl><dd flag=\"hls\"><![CDATA[01$https://a.example/1.m3u8#02$https://a.example/2.m3u8]]></dd></dl></video></list></rss>").get(0);
            Film b=Catalog.json("乙","{\"list\":[{\"vod_name\":\"连续剧\",\"vod_year\":\"2026\","
                    +"\"vod_play_from\":\"mp4$$$hls\",\"vod_play_url\":\"第1集$https://b.example/1.mp4#第2集$https://b.example/2.mp4$$$第2集$https://b.example/2.m3u8\"}]}").get(0);
            check(a.key().equals(b.key()),"matching results");a.merge(b);a.merge(b);
            Film copy=Film.read(new JSONObject(a.encode()));
            check(copy.episodes.size()==2&&copy.episodes.get("第1集").size()==2&&copy.episodes.get("第2集").size()==3,"episode alignment and saved routes");
            check(copy.episodes.get("第2集").values().iterator().next().endsWith("/2.m3u8"),"line order");
            Film direct=new Film("电影");Catalog.parseLinks(direct,"线路","HD$https://a.example/movie.mp4#BD$https://a.example/movie2.mp4#file:///no");
            check(direct.episodes.size()==1&&direct.episodes.get("正片").size()==2,"movie routes");
            List<Film> films=Film.list(Catalog.text(getTargetContext().getAssets().open("movies.json")));
            check(films.size()==20&&films.get(0).episodes.get("正片").size()==5,"bundled films");
            for(Film f:films)check(!f.episodes.isEmpty(),"empty film");
            check("1:30:10".equals(Screen.clock(5410000)),"long film time");
            List<Film> index=Cctv.index(getTargetContext());
            check(index.size()>4000,"CCTV catalogue");
            List<Film> hits=Cctv.match(index,"全部来源","《西 游 记》");
            check(hits.size()>=3&&hits.get(0).id.equals("VIDA1355733203894570"),"Chinese title matching");
            check(Cctv.match(index,"电视剧","六小龄童").size()>=2,"actor matching");
            check(!Cctv.match(index,"动画片","熊出没").isEmpty(),"cartoon filter");
            check(!Cctv.match(index,"纪录片","舌尖上的中国").isEmpty(),"documentaries");
            Film tv=new Film("央视");
            String id="1234567890abcdef1234567890abcdef";
            JSONArray data=new JSONArray().put(new JSONObject().put("vip_flag","0").put("guid",id).put("title","西游记 第7集 计收猪八戒"))
                .put(new JSONObject().put("vip_flag","1").put("guid",id).put("part",8));
            Cctv.append(tv,data);
            check(tv.episodes.size()==1&&Film.read(new JSONObject(tv.encode())).episodes.containsKey("第7集"),"public episode filter and restore");
            JSONObject stream=new JSONObject().put("play","1").put("public","1").put("is_preview","0")
                .put("is_invalid_copyright","0").put("is_protected","0").put("hls_url","https://example.org/test.m3u8");
            check(Cctv.playlist(stream).endsWith(".m3u8"),"HLS");
            try{Cctv.playlist(stream.put("is_preview","1"));throw new AssertionError("preview");}catch(java.io.IOException expected){}
            List<List<Film>> seed=Sources.seed(getTargetContext(),Sources.DEFAULTS);
            List<Film> dramas=Sources.combine(seed.get(1),true,"");
            Film dx=dramas.stream().filter(f->f.title.equals("多喜一家人")).findFirst().get();
            check(dx.episodes.size()==34,"34 episodes");
            Set<String> urls=new HashSet<>();
            for(int n=1;n<=34;n++){
                Map<String,String> routes=dx.episodes.get("第"+n+"集");
                check(routes!=null&&routes.size()==6,"routes for "+n);
                for(String url:routes.values())check(Catalog.media(url)&&urls.add(url),"unique direct stream");
            }
            check(!Catalog.media("https://a.example/watch?url=a.m3u8"),"web query");
            check(Catalog.media("https://a.example/a.m3u8?t=1"),"signed link");
            Film incomplete=new Film("片名");incomplete.genre="国产剧";incomplete.remarks="全3集";
            Catalog.parseLinks(incomplete,"甲","第01集$https://a.example/1.m3u8#第2集$https://a.example/watch#第3集已完结$https://a.example/3.m3u8");
            check(!Catalog.usable(incomplete),"missing episode");
            Catalog.parseLinks(incomplete,"甲","第2集$https://a.example/2.m3u8");
            check(Catalog.usable(incomplete),"complete series");
            Film show=new Film("节目");show.genre="大陆综艺";
            Catalog.parseLinks(show,"甲","第20261221期$https://a.example/1.m3u8#20261222上$https://a.example/2.m3u8#预告$https://a.example/3.m3u8");
            check(show.episodes.size()==2&&show.episodes.containsKey("20261221"),"variety");
            Film live=new Film("追更样本");live.year="2026";live.genre="国产剧";
            live.total=10;live.remarks="更新至第2集";
            Catalog.parseLinks(live,"甲","第1集$https://a.example/1.m3u8#第2集$https://a.example/2.m3u8");
            check(!Catalog.usable(live)&&Catalog.usable(live,true)&&live.ongoing,"ongoing opt-in");
            Film restored=Film.read(new JSONObject(live.encode()));
            check(restored.ongoing&&restored.refreshable(),"restore follow state");
            Film next=new Film("追更样本");next.year="2026";next.genre="国产剧";next.remarks="第3集";
            Catalog.parseLinks(next,"甲","第1集$https://a.example/new1.m3u8#第3集$https://a.example/new3.m3u8");
            check(!Catalog.usable(next,true),"gap in current releases");
            Catalog.parseLinks(next,"甲","第2集$https://a.example/new2.m3u8");
            check(Catalog.usable(next,true),"new episodes");
            next.year="2025";check(!restored.updateFrom(next,"第2集"),"remake isolation");next.year="2026";
            check(!restored.updateFrom(next,"第4集"),"episode isolation");
            check(restored.updateFrom(next,"第2集")&&restored.episodes.size()==3,"update episode count");
            check(restored.episodes.get("第2集").get("甲").endsWith("/new2.m3u8"),"replace stale route");
            check(!restored.updateFrom(next,"第2集"),"dedup on repeated refresh");
            check(Sources.combine(Arrays.asList(live,next),true,"").get(0).episodes.size()==3,"merge latest");
            check(!dx.updateFrom(next,"第2集"),"prevent unrelated route");
            check(!films.get(0).refreshable(),"local playback privacy");
            for(int t=0;t<Sources.TABS.length;t++){
                for(int g=0;g<Sources.GENRES[Sources.category(t)].length;g++){
                    int enabled=0;
                    for(String api:Sources.DEFAULTS.values())if(Sources.type(api,t,g)>0)enabled++;
                    check(enabled>0,"missing category mapping");
                }
            }
            Film aliasA=new Film("样本新名"),aliasB=new Film("样本旧名");
            aliasA.year=aliasB.year="2026";aliasA.genre="国产剧";aliasB.genre="内地剧";
            aliasA.workId=aliasB.workId="12345678";aliasA.aliases="样本旧名 / 其他译名";
            aliasA.add("第1集","甲","https://a.example/ep1.m3u8");
            aliasB.add("第1集","乙","https://b.example/ep1.m3u8");
            check(aliasA.matches("样本旧名")&&aliasA.matches("其他译名"),"alternate names");
            List<Film> grouped=Sources.combine(Arrays.asList(aliasA,aliasB),true,"");
            check(grouped.size()==1&&grouped.get(0).episodes.get("第1集").size()==2,"same work under two titles");
            check(Film.read(new JSONObject(grouped.get(0).encode())).sameWork(aliasB),"save alternate ID");
            aliasB.title=aliasA.title;aliasB.workId="98765432";
            check(Sources.combine(Arrays.asList(aliasA,aliasB),true,"").size()==2,"reject conflicting work IDs");
            check(!aliasA.updateFrom(aliasB,"第1集"),"reject conflicting work on refresh");
            check(TitleSearch.query("《现在就出发 第4季》").equals("现在就出发"),"season lookup");
            check(TitleSearch.contains("现在就出发 第四季",TitleSearch.normalize("现在就出发第4季")),"season equivalents");
            check(TitleSearch.contains("喜人奇妙夜3",TitleSearch.normalize("喜人奇妙夜 第三季")),"short season alias");
            check(!TitleSearch.contains("喜人奇妙夜第十三季",TitleSearch.normalize("喜人奇妙夜 第三季")),"different season");
            check(!TitleSearch.contains("喜人奇妙夜第十四季",TitleSearch.normalize("喜人奇妙夜 第四季")),"different season 14");
            check(!TitleSearch.contains("开心剧场第二季",TitleSearch.normalize("开心剧场第3季")),"wrong season");
            for(String n:new String[]{"无尽","最大"})
                check(!RecentIndex.matches(getTargetContext(),Sources.DEFAULTS.get(n),"现在就出发 第4季").isEmpty(),"local search index "+n);
            Film shorter=new Film("主剧"),longer=new Film("主剧");
            shorter.year=longer.year="2026";shorter.genre=longer.genre="国产剧";
            for(int i=1;i<=4;i++){
                if(i<3)shorter.add("第"+i+"集","甲","https://a.example/"+i+".mp4");
                longer.add("第"+i+"集","乙","https://b.example/"+i+".mp4");
            }
            Film preferred=Sources.combine(Arrays.asList(shorter,longer),false,"主剧").get(0);
            check(preferred.episodes.size()==4&&preferred.episodes.get("第1集").size()==1,"prefer complete longer cut");
            if(getTargetContext().getPackageName().equals("cn.zx.movies.verification")){
                PlaybackCheck.run(this);
                result.putString("playback","HLS recovery, playlist status, priority, episode switch and loopback DLNA casting passed");
            }
            String audit=online?playlistAudit():"";
            if(coverage)audit+=titleAudit();
            Film episodes=new Film("综艺");episodes.genre="大陆综艺";
            for(String label:new String[]{"第1期","第2期下","第2期上","第2期加更","第2期彩蛋"})
                episodes.add(label,"甲","https://example.org/test.m3u8");
            check("第2期下".equals(episodes.latestEpisode()),"prefer latest regular part");
            episodes.episodes.clear();
            for(String label:new String[]{"20261222下","20261222中","20261222上","20261223加更"})
                episodes.add(label,"甲","https://example.org/test.m3u8");
            check("20261222下".equals(episodes.latestEpisode()),"ignore dated extras");
            episodes.add("20261223第3期下","甲","https://example.org/test.m3u8");
            episodes.add("第4期上","甲","https://example.org/test.m3u8");
            check("第4期上".equals(episodes.latestEpisode()),"mixed dated and numbered issues");
            episodes.add("秋招季第14期","甲","https://example.org/test.m3u8");
            check("秋招季第14期".equals(episodes.latestEpisode()),"named seasonal issue");
            String stats="";
            for(List<Film> rows:seed)stats+=" "+Sources.combine(rows,true,"").size();
            result.putString("counts",stats);
            result.putString("stream",audit+result.getString("playback","")+"\nAll catalog checks passed. Movies, series, shows:"+stats+"\n");
            finish(Activity.RESULT_OK,result);
        }catch(Throwable e){
            result.putString("stream",android.util.Log.getStackTraceString(e));finish(Activity.RESULT_CANCELED,result);
        }
    }
}
