package cn.zx.movies;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import java.util.*;
import java.util.concurrent.*;
import org.json.*;

/** Some feeds return the same page for every keyword. Search their title indexes locally. */
final class RecentIndex {
    private static final int MAX_ROWS=3500, PAGE=8;
    private static final ExecutorService sync=Executors.newFixedThreadPool(2);
    private static final Set<String> running=ConcurrentHashMap.newKeySet();
    private static final Map<String,Map<String,String>> cache=new ConcurrentHashMap<>();
    static String provider(String api){
        for(String name:new String[]{"最大","无尽"})if(api.equals(Sources.DEFAULTS.get(name)))return name;
        return null;
    }
    private static SharedPreferences prefs(Context c){return c.getSharedPreferences("recent-index",0);}
    private static Map<String,String> read(Context c,String name)throws Exception{
        Map<String,String> existing=cache.get(name);
        if(existing!=null)return existing;
        String raw=prefs(c).getString(name,null);
        JSONObject data=raw==null?new JSONObject(Catalog.text(c.getAssets().open("search-index.json"))).getJSONObject(name):new JSONObject(raw);
        LinkedHashMap<String,String> result=new LinkedHashMap<>();
        for(Iterator<String> it=data.keys();it.hasNext();){
            String id=it.next();
            if(id.matches("[0-9]+"))result.put(id,data.getString(id));
        }
        cache.putIfAbsent(name,result);
        return cache.get(name);
    }
    static void update(Context context,Map<String,String> sources){
        Context app=context.getApplicationContext();
        for(String api:sources.values()){
            String name=provider(api);
            if(name==null||!running.add(name))continue;
            sync.execute(()->{
                try{
                    long now=System.currentTimeMillis();
                    long last=prefs(app).getLong("last"+name,0);
                    if(now>=last&&now-last<2*3600000L)return;
                    Map<String,String> old=read(app,name),fresh=new LinkedHashMap<>();
                    int limit=last>0&&now-last>24*3600000L?24:6;
                    for(int page=1;page<=limit;page++){
                        String url=Uri.parse(api).buildUpon().appendQueryParameter("ac","list")
                                .appendQueryParameter("h","168").appendQueryParameter("pg",String.valueOf(page)).build().toString();
                        JSONObject data;
                        try{data=new JSONObject(Catalog.fetch(url));}
                        catch(Exception ex){break;}
                        JSONArray list=data.getJSONArray("list");
                        for(int i=0;i<list.length();i++){
                            JSONObject row=list.getJSONObject(i);
                            String id=row.optString("vod_id"),genre=row.optString("type_name"),title=row.optString("vod_name");
                            if(!id.matches("[0-9]+")||title.isEmpty()||title.length()>180)continue;
                            if(!genre.matches(".*(剧|综艺|动漫|片|电影)|演唱会")||genre.matches(".*(伦理|三级|解说|预告|成人|写真|两性|擦边).*"))continue;
                            fresh.put(id,title);
                        }
                        if(page>=data.optInt("pagecount",1)||list.length()==0)break;
                    }
                    if(fresh.isEmpty())return;
                    for(Map.Entry<String,String> item:old.entrySet()){
                        if(fresh.size()>=MAX_ROWS)break;
                        fresh.putIfAbsent(item.getKey(),item.getValue());
                    }
                    prefs(app).edit().putString(name,new JSONObject(fresh).toString()).putLong("last"+name,now).apply();
                    cache.put(name,fresh);
                }catch(Exception ignored){
                    // Keep the last successful index when a directory is offline.
                }finally{running.remove(name);}
            });
        }
    }
    static List<String> matches(Context c,String api,String keyword)throws Exception{
        String name=provider(api),key=TitleSearch.normalize(keyword);
        List<String> result=new ArrayList<>();
        if(name==null||key.isEmpty())return result;
        Map<String,String> titles=read(c,name);
        titles.forEach((id,title)->{if(TitleSearch.contains(title,key))result.add(id);});
        result.sort(Comparator.comparingInt(id->TitleSearch.normalize(titles.get(id)).equals(key)?0:1));
        return result;
    }
    static List<Film> search(Context c,String name,String api,String keyword,int page,boolean[] more,boolean ongoing)throws Exception{
        List<String> ids=matches(c,api,keyword);
        int from=(page-1)*PAGE,to=Math.min(from+PAGE,ids.size());
        more[0]=to<ids.size();
        if(from>=to)return Collections.emptyList();
        List<String> selection=ids.subList(from,to);
        List<Film> films=Catalog.query(name,api,"",1,String.join(",",selection),0,new boolean[1],ongoing);
        String key=TitleSearch.normalize(keyword);
        films.removeIf(f->!selection.contains(f.ref)||!f.matches(key));
        return films;
    }
}
