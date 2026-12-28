package cn.zx.movies;

import android.content.Context;
import java.util.*;
import org.json.*;

final class Sources {
    static final Map<String,String> CONFIGS=new LinkedHashMap<>();
    static {
        CONFIGS.put("肥猫","https://xn--z7x900a.net/tv");
        CONFIGS.put("饭太硬","http://www.xn--sss604efuw.cc/tv");
        CONFIGS.put("sun.json","https://9877.kstore.space/sun.json");
        CONFIGS.put("m.json","https://cyao2q.github.io/files/m.json");
    }
    static final String[] TABS={"电影","完结剧","综艺","追更"};
    static final String[][] GENRES={
        {"剧情","动作","喜剧","爱情","科幻","动画","战争","恐怖","纪录"},
        {"国产","港剧","韩剧","日剧","欧美","台剧","泰剧"},
        {"大陆","日韩","港台","欧美","演唱会"}
    };
    static final Map<String,String> DEFAULTS=new LinkedHashMap<>();
    private static final Map<String,int[]> TYPES=new LinkedHashMap<>();
    private static void add(String name,String host,int... ids){
        String api="https://"+host+"/api.php/provide/vod/";
        DEFAULTS.put(name,api);TYPES.put(api,ids);
    }
    static {
        add("红牛","www.hongniuzy2.com",
                10,5,6,7,8,20,11,9,19, 12,13,18,14,15,16,17, 39,40,41,42,0);
        add("虎牙","www.huyaapi.com",
                14,9,11,10,12,23,15,13,16, 20,4,5,6,3,28,7, 38,39,40,41,0);
        add("极速","www.jisuzy.com",
                14,9,11,10,12,23,15,13,16, 20,4,5,6,3,28,7, 30,31,32,33,0);
        add("量子","cj.lzcaiji.com",
                11,6,7,8,9,49,12,10,20, 13,14,15,22,16,21,24, 25,27,26,28,0);
        add("魔都","www.mdzyapi.com",
                15,10,11,12,13,5,16,14,24, 26,27,28,31,29,30,33, 34,36,35,37,0);
        add("百度资源","api.apibdzy.com",
                11,6,7,8,9,0,12,10,20, 13,17,15,16,14,18,19, 25,26,27,28,47);
        add("无尽","api.wujinapi.me",
                11,6,7,8,9,33,12,10,21, 13,14,22,23,16,15,37, 25,26,27,28,44);
        add("最大","api.zuidapi.com",
                11,6,7,8,9,39,12,10,20, 13,17,15,16,14,18,19, 25,26,27,28,47);
    }
    static int homeGenre(String api,int tab){
        if(tab!=0)return 0;
        if(api.equals(DEFAULTS.get("虎牙"))||api.equals(DEFAULTS.get("最大")))return 1;
        if(api.equals(DEFAULTS.get("极速"))||api.equals(DEFAULTS.get("无尽")))return 2;
        if(api.equals(DEFAULTS.get("魔都")))return 3;
        if(api.equals(DEFAULTS.get("量子")))return 4;
        return 0;
    }
    static int category(int tab){return tab==3?1:tab;}
    static int type(String api,int tab,int genre){
        int[] types=TYPES.get(api);
        if(tab<0||types==null)return 0;
        int offset=0;
        for(int i=0;i<category(tab);i++)offset+=GENRES[i].length;
        return types[offset+genre];
    }
    static boolean browseOnly(String api){
        return api.equals(DEFAULTS.get("无尽"))||api.equals(DEFAULTS.get("最大"));
    }
    static boolean reserved(String name){
        return Cctv.GROUPS.contains(name)||Arrays.asList(TABS).contains(name)
                ||Arrays.asList("全部来源","精选片库",Catalog.ARCHIVE).contains(name);
    }
    static String resolveApi(String url){
        if(url.equals("https://cj.lziapi.com/api.php/provide/vod/at/xml/"))return DEFAULTS.get("量子");
        return url;
    }
    static void append(Map<String,String> dest,Map<String,String> entries){
        entries.forEach((key,url)->{
            if(dest.containsValue(url))return;
            String name=key;
            for(int i=2;dest.containsKey(name)||reserved(name);i++)name=key+" "+i;
            dest.put(name,url);
        });
    }
    static List<List<Film>> seed(Context context,Map<String,String> enabled)throws Exception{
        JSONObject data=new JSONObject(Catalog.text(context.getAssets().open("recent.json")));
        List<List<Film>> sections=Arrays.asList(new ArrayList<>(),new ArrayList<>(),new ArrayList<>());
        for(Map.Entry<String,String> site:enabled.entrySet()){
            if(!TYPES.containsKey(site.getValue()))continue;
            String key=DEFAULTS.entrySet().stream().filter(e->e.getValue().equals(site.getValue())).findFirst().get().getKey();
            JSONArray groups=data.getJSONArray(key);
            for(int t=0;t<3;t++){
                List<Film> films=Catalog.parseJson(site.getKey(),groups.getJSONObject(t));
                for(Film f:films)if(Catalog.usable(f))sections.get(t).add(f);
            }
        }
        return sections;
    }
    static String workKey(Film f){
        return f.year+"|"+f.kind()+"|"+f.id+"|"+f.workId;
    }
    // Rebuild from fresh responses before falling back to bundled routes.
    static List<Film> combine(Collection<Film> rows,boolean recent,String search){
        Map<String,Film> merged=new LinkedHashMap<>();
        List<Film> ordered=new ArrayList<>(rows);
        ordered.sort(Comparator.comparing((Film f)->f.genre.contains("综艺")?f.updated:"").reversed());
        Map<String,Set<String>> identities=new HashMap<>();
        Map<String,String> primary=new HashMap<>();
        Map<String,Integer> frequencies=new HashMap<>();
        for(Film f:ordered){
            String name=f.key()+"|"+f.kind();
            frequencies.merge(name,1,Integer::sum);
            if(!f.workId.isEmpty())identities.computeIfAbsent(name,k->new HashSet<>()).add(workKey(f));
        }
        for(Film f:ordered){
            if(f.workId.isEmpty())continue;
            String title=f.title;
            primary.merge(workKey(f),title,(a,b)->{
                int ac=frequencies.getOrDefault(a+"|"+f.year+"|"+f.id+"|"+f.kind(),0);
                int bc=frequencies.getOrDefault(b+"|"+f.year+"|"+f.id+"|"+f.kind(),0);
                return ac==bc?(a.compareTo(b)<0?a:b):ac>bc?a:b;
            });
        }
        // A shorter "complete" listing must not replace a full-length edition when it arrives first.
        ordered.sort(Comparator.comparingInt((Film f)->f.episodes.containsKey("第1集")&&!f.ongoing?f.episodes.size():0).reversed());
        for(Film f:ordered){
            String name=f.key()+"|"+f.kind();
            Set<String> candidates=identities.get(name);
            String identity=!f.workId.isEmpty()?workKey(f):candidates!=null&&candidates.size()==1?candidates.iterator().next():null;
            String key=identity==null?"name:"+name:"work:"+identity;
            Film copy=merged.get(key);
            if(copy==null){
                copy=new Film(identity==null?f.title:primary.get(identity));copy.year=f.year;copy.genre=f.genre;copy.poster=f.poster;
                copy.id=f.id;copy.provider=f.provider;copy.ref=f.ref;copy.group=f.group;
                copy.minutes=f.minutes;copy.updated=f.updated;copy.ongoing=f.ongoing;
                merged.put(key,copy);
            }
            if(copy.workId.isEmpty())copy.workId=f.workId;
            if(!f.title.equals(copy.title)&&!copy.aliases.contains(f.title))copy.aliases+=","+f.title;
            if(!f.aliases.isEmpty()&&!copy.aliases.contains(f.aliases))copy.aliases+=","+f.aliases;
            if(f.updated.compareTo(copy.updated)>0)copy.updated=f.updated;
            if(copy.ongoing&&!f.ongoing&&f.episodes.size()>=copy.episodes.size()){
                copy.merge(f);copy.ongoing=false;continue;
            }
            if(f.ongoing&&!copy.ongoing&&!copy.episodes.isEmpty()&&f.episodes.size()>copy.episodes.size())continue;
            if(copy.genre.contains("综艺")&&!copy.episodes.isEmpty()){
                // Dates and ordinal numbers are not interchangeable. Keep one ordered list.
                f.refs.forEach(copy.refs::putIfAbsent);
                Film target=copy;
                f.episodes.forEach((ep,streams)->{
                    if(target.episodes.containsKey(ep))streams.forEach((line,url)->target.add(ep,line,url));
                });
            }else if(copy.ongoing||f.ongoing||copy.episodes.isEmpty()||copy.episodes.size()==f.episodes.size()
                    ||!copy.episodes.containsKey("第1集"))copy.merge(f);
        }
        List<Film> result=new ArrayList<>(merged.values());
        if(recent){
            String lastYear=String.valueOf(Calendar.getInstance().get(Calendar.YEAR)-1);
            result.sort(Comparator.comparingInt((Film f)->f.genre.contains("综艺")||f.year.compareTo(lastYear)>=0?0:1)
                    .thenComparing((Film f)->f.updated,Comparator.reverseOrder()));
        }
        else if(!search.isEmpty()){
            String q=TitleSearch.normalize(search);
            result.sort(Comparator.comparingInt(f->TitleSearch.normalize(f.title).equals(q)?(f.episodes.isEmpty()?1:0):2));
        }
        return result;
    }
}
