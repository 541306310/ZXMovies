package cn.zx.movies;

import android.content.Context;
import java.io.IOException;
import java.util.*;
import java.util.regex.Pattern;
import java.util.regex.Matcher;
import org.json.*;

final class Cctv {
    static final List<String> GROUPS=Arrays.asList("电视剧","动画片","纪录片");
    static final int PAGE=24;
    static final String ROUTE="央视网 · 自动";
    private static final Pattern SEPARATORS=Pattern.compile("[\\p{P}\\p{Z}\\s]+");
    private static final Pattern PART=Pattern.compile("第\\s*([0-9]{1,5})\\s*[集话]");
    static String norm(String raw){
        return SEPARATORS.matcher(raw.toLowerCase(Locale.ROOT)).replaceAll("");
    }
    private static List<Film> cached;
    static synchronized List<Film> index(Context context)throws Exception{
        if(cached!=null)return cached;
        JSONArray data=new JSONArray(Catalog.text(context.getAssets().open("cctv.json")));
        List<Film> entries=new ArrayList<>();
        for(int i=0;i<data.length();i++){
            JSONArray row=data.getJSONArray(i);
            Film f=new Film(row.getString(0));
            f.id=row.getString(1);f.group="央视网";f.genre=row.getString(2);f.year=row.getString(3);
            f.poster=row.getString(4).replaceFirst("^http:","https:");f.people=norm(row.getString(5));
            f.searchKey=norm(f.title);
            entries.add(f);
        }
        cached=Collections.unmodifiableList(entries);
        return cached;
    }
    static List<Film> match(List<Film> index,String group,String query){
        String key=norm(query);
        List<Film> hits=new ArrayList<>();
        for(Film f:index){
            if(!group.equals("全部来源")&&!group.equals(f.genre))continue;
            if(f.searchKey.contains(key)||f.people.contains(key))hits.add(f);
        }
        if(!key.isEmpty())hits.sort(Comparator.comparingInt(f->f.searchKey.equals(key)?0:
                f.searchKey.equals(key+"电视版")?1:f.searchKey.startsWith(key)?2:f.searchKey.contains(key)?3:4));
        return hits;
    }
    static Film episodes(Film entry)throws Exception{
        if(!entry.id.matches("VIDA[A-Za-z0-9]+"))throw new IOException();
        Film f=Film.read(new JSONObject(entry.encode()));
        int total=0;
        for(int page=1;page<=50;page++){
            String url="https://api.cntv.cn/NewVideo/getVideoListByAlbumIdNew?serviceId=tvcctv&id="
                    +entry.id+"&p="+page+"&n=100&sort=asc&mode=0";
            JSONObject data=new JSONObject(Catalog.fetch(url)).getJSONObject("data");
            JSONArray list=data.getJSONArray("list");
            append(f,list);
            total=data.getInt("total");
            if(list.length()==0||page*100>=total)break;
        }
        if(f.episodes.size()!=total)f.episodes.clear();
        return f;
    }
    static void append(Film film,JSONArray list)throws Exception{
        for(int i=0;i<list.length();i++){
            JSONObject e=list.getJSONObject(i);
            String guid=e.optString("guid");
            if(!"0".equals(e.optString("vip_flag"))||!guid.matches("[a-fA-F0-9]{32}"))continue;
            int part=e.optInt("part");
            String title=e.optString("title","正片");
            Matcher number=PART.matcher(title);
            if(part<=0&&number.find())part=Integer.parseInt(number.group(1));
            String ep=part>0?"第"+part+"集":title;
            if(film.episodes.containsKey(ep))ep=e.optString("title",ep);
            film.add(ep,ROUTE,"cctv:"+guid);
        }
    }
    // Resolve each public programme when selected. Never store expiring playlist URLs.
    static String resolve(String key)throws Exception{
        if(!key.matches("cctv:[a-fA-F0-9]{32}"))throw new IOException();
        String url="https://vdn.apps.cntv.cn/api/getHttpVideoInfo.do?pid="+key.substring(5);
        return playlist(new JSONObject(Catalog.fetch(url)));
    }
    static String playlist(JSONObject o)throws IOException{
        String hls=o.optString("hls_url");
        if(!"1".equals(o.optString("public"))||!"1".equals(o.optString("play"))
                ||!"0".equals(o.optString("is_preview"))||!"0".equals(o.optString("is_protected"))
                ||!"0".equals(o.optString("is_invalid_copyright"))||!Catalog.web(hls))
            throw new IOException("暂无公开播放地址");
        return hls;
    }
}
