package cn.zx.movies;

import java.util.*;
import java.util.regex.*;
import org.json.*;
import android.content.*;

final class Film {
    String title, year="", genre="", group="", id="", poster="", ref="", provider="";
    int minutes;
    String people="",searchKey="",updated="",remarks="";
    String workId="",aliases="";
    int total;
    boolean hasLinks,ongoing;
    final LinkedHashMap<String,String> refs=new LinkedHashMap<>();
    final LinkedHashMap<String,LinkedHashMap<String,String>> episodes=new LinkedHashMap<>();
    Film(String title){this.title=title.trim();}
    String key(){return title+"|"+year+"|"+id;}
    String kind(){
        if(genre.contains("综艺"))return "show";
        if(genre.endsWith("剧")||episodes.containsKey("第1集"))return "series";
        return "movie";
    }
    boolean matches(String normalized){
        if(TitleSearch.contains(title,normalized))return true;
        if(!aliases.isEmpty())for(String alias:aliases.split("[,，/、;；|]"))
            if(TitleSearch.contains(alias,normalized))return true;
        return false;
    }
    boolean sameWork(Film other){
        if(!year.equals(other.year)||!id.equals(other.id)||!kind().equals(other.kind()))return false;
        if(!workId.isEmpty()&&!other.workId.isEmpty())return workId.equals(other.workId);
        return title.equals(other.title);
    }
    private static final Pattern EXTRA=Pattern.compile("花絮|彩蛋|加更|纯享|特辑|番外|幕后|抢鲜|超前|直播回放|红毯|衍生|集锦|预热|预告|先导|采访|精编|回顾|合集|加码|案件引入|特别版|沉浸版|音乐人|周末|离场之后|陪看|专访|抢先");
    private static final Pattern ISSUE=Pattern.compile("^(?:(\\d{8})(?:-\\d{1,2})?)?(?:[春夏秋冬](?:招季|季赛))?(?:第([0-9]{1,5})期)?(?:正片)?([上中下一二三四五六七八九]?)$");
    static boolean bonus(String label){return EXTRA.matcher(label).find();}
    String latestEpisode(){
        String best=null,other=null,last=null;
        long highest=-1;
        boolean dated=false;
        for(String ep:episodes.keySet()){
            last=ep;
            if(!genre.contains("综艺")||bonus(ep))continue;
            other=ep;
            Matcher m=ISSUE.matcher(ep);
            if(!m.matches()||m.group(1)==null&&m.group(2)==null)continue;
            boolean byDate=m.group(2)==null;
            long number=Long.parseLong(byDate?m.group(1):m.group(2));
            if(byDate&&(number/10000<1900||number/10000>2100))continue;
            // Dates and issue numbers have different scales. Compare only within a run of the same kind.
            if(byDate!=dated){highest=-1;dated=byDate;}
            int part=m.group(3).isEmpty()?0:1+("上中下".contains(m.group(3))?"上中下":"一二三四五六七八九").indexOf(m.group(3));
            long score=number*100+part;
            if(score>=highest){best=ep;highest=score;}
        }
        return best!=null?best:other!=null?other:last;
    }
    String info(){return join(year,genre,minutes>0?minutes+" 分钟":"");}
    static String join(String... parts){
        StringJoiner j=new StringJoiner("  ·  ");
        for(String part:parts) if(!part.isEmpty())j.add(part);
        return j.toString();
    }
    void add(String ep,String line,String url){
        if(!(url.startsWith("https://")||url.startsWith("http://")||url.startsWith("content://")||url.startsWith("cctv:")
                ||url.equals("asset:hd.mp4")||url.equals("asset:sd.mp4")))return;
        LinkedHashMap<String,String> streams=episodes.computeIfAbsent(ep,e->new LinkedHashMap<>());
        if(streams.containsValue(url))return;
        String name=line;
        for(int i=2;streams.containsKey(name);i++)name=line+" "+i;
        streams.put(name,url);
    }
    boolean refreshable(){
        return group.isEmpty()&&id.isEmpty()&&!year.isEmpty()&&!episodes.isEmpty();
    }
    boolean updateFrom(Film incoming,String currentEpisode){
        if(!refreshable()||!sameWork(incoming)||!incoming.episodes.containsKey(currentEpisode))return false;
        boolean variety=genre.contains("综艺");
        if(variety!=incoming.genre.contains("综艺"))return false;
        boolean serial=episodes.containsKey("第1集");
        if(serial!=incoming.episodes.containsKey("第1集"))return false;
        if(serial&&!ongoing&&(incoming.ongoing||episodes.size()!=incoming.episodes.size()))return false;
        boolean extend=ongoing||variety&&incoming.episodes.keySet().containsAll(episodes.keySet());
        int before=episodes.size();
        int oldRefs=refs.size();incoming.refs.forEach(refs::putIfAbsent);
        if(workId.isEmpty())workId=incoming.workId;
        boolean changed=refs.size()!=oldRefs;
        for(Map.Entry<String,LinkedHashMap<String,String>> item:incoming.episodes.entrySet()){
            String ep=item.getKey();
            if(!extend&&!episodes.containsKey(ep))continue;
            for(Map.Entry<String,String> route:item.getValue().entrySet()){
                String url=route.getValue();
                if(!Catalog.media(url))continue;
                LinkedHashMap<String,String> lines=episodes.computeIfAbsent(ep,k->new LinkedHashMap<>());
                if(lines.containsValue(url))continue;
                lines.put(route.getKey(),url);changed=true;
            }
        }
        if(ongoing&&!incoming.ongoing&&incoming.episodes.size()>=before){ongoing=false;changed=true;}
        if(changed&&incoming.updated.compareTo(updated)>0)updated=incoming.updated;
        return changed;
    }
    void merge(Film other){
        other.refs.forEach(refs::putIfAbsent);
        other.episodes.forEach((ep,streams)->streams.forEach((line,url)->add(ep,line,url)));
    }
    String encode(){
        try{
            JSONObject data=new JSONObject().put("title",title).put("id",id).put("year",year).put("genre",genre)
                .put("work",workId).put("aliases",aliases)
                .put("refs",new JSONObject(refs)).put("ongoing",ongoing).put("provider",provider).put("updated",updated)
                .put("poster",poster).put("minutes",minutes).put("group",group).put("episodes",new JSONObject(episodes));
            return data.toString();
        }catch(JSONException ex){throw new IllegalStateException(ex);}
    }
    static Film read(JSONObject data)throws JSONException{
        Film f=new Film(data.getString("title"));
        f.year=data.optString("year");f.genre=data.optString("genre");f.group=data.optString("group");
        f.workId=data.optString("work");f.aliases=data.optString("aliases");
        f.ongoing=data.optBoolean("ongoing");f.provider=data.optString("provider");f.updated=data.optString("updated");
        f.id=data.optString("id");f.poster=data.optString("poster");f.minutes=data.optInt("minutes");
        JSONObject ids=data.optJSONObject("refs");
        if(ids!=null)for(Iterator<String> it=ids.keys();it.hasNext();){
            String name=it.next();f.refs.put(name,ids.getString(name));
        }
        JSONArray streams=data.optJSONArray("streams");
        if(streams!=null)for(int i=0;i<streams.length();i++){
            JSONObject o=streams.getJSONObject(i);
            f.add("正片",o.getString("name"),o.getString("url"));
        }
        JSONObject eps=data.optJSONObject("episodes");
        if(eps!=null)for(Iterator<String> it=eps.keys();it.hasNext();){
            String ep=it.next();JSONObject lines=eps.getJSONObject(ep);
            for(Iterator<String> ls=lines.keys();ls.hasNext();){
                String name=ls.next(); f.add(ep,name,lines.getString(name));
            }
        }
        return f;
    }
    static List<Film> list(String raw){
        List<Film> films=new ArrayList<>();
        try{
            JSONArray arr=new JSONArray(raw);
            for(int i=0;i<arr.length();i++)films.add(read(arr.getJSONObject(i)));
        }catch(JSONException ignored){}
        return films;
    }
    static SharedPreferences prefs(Context c){return c.getSharedPreferences("library",0);}
    static List<Film> shelf(Context c,String name){return list(prefs(c).getString(name,"[]"));}
    void save(Context c,String name,boolean remove){
        List<Film> films=shelf(c,name);
        films.removeIf(f->f.key().equals(key()));
        if(!remove)films.add(0,this);
        StringJoiner out=new StringJoiner(",","[","]");
        for(Film f:films.subList(0,Math.min(name.equals("history")?60:500,films.size())))out.add(f.encode());
        prefs(c).edit().putString(name,out.toString()).apply();
    }
    boolean favorite(Context c){return shelf(c,"favorites").stream().anyMatch(f->f.key().equals(key()));}
}
