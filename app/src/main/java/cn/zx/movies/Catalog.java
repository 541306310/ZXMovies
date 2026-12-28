package cn.zx.movies;

import android.content.*;
import android.net.Uri;
import android.util.Xml;
import java.io.*;
import java.net.*;
import java.util.*;
import java.util.regex.*;
import org.json.*;
import org.xmlpull.v1.XmlPullParser;

final class Catalog {
    static final String ARCHIVE="经典影库";
    static final String ARCHIVE_URL="https://archive.org/advancedsearch.php";
    static LinkedHashMap<String,String> sources(Context c){
        SharedPreferences prefs=Film.prefs(c);
        if(!prefs.contains("sources"))return new LinkedHashMap<>(Sources.DEFAULTS);
        LinkedHashMap<String,String> result=new LinkedHashMap<>();
        try{
            JSONObject o=new JSONObject(prefs.getString("sources","{}"));
            for(Iterator<String> it=o.keys();it.hasNext();){
                String key=it.next();result.put(key,o.getString(key));
            }
        }catch(JSONException ignored){}
        if(!prefs.getBoolean("sources13",false)){
            result.remove("量子资源","https://cj.lziapi.com/api.php/provide/vod/at/xml/");
            result.remove("非凡影视","http://cj.ffzyapi.com/api.php/provide/vod/at/xml/");
            Sources.append(result,Sources.DEFAULTS);
            prefs.edit().putString("sources",new JSONObject(result).toString()).putBoolean("sources13",true).apply();
        }
        return result;
    }
    static boolean web(String url){
        Uri u=Uri.parse(url);
        return ("https".equals(u.getScheme())||"http".equals(u.getScheme()))&&u.getHost()!=null;
    }
    static String text(InputStream in)throws IOException{
        try(BufferedReader r=new BufferedReader(new InputStreamReader(in,"UTF-8"))){
            StringBuilder out=new StringBuilder();char[] buf=new char[8192];int n;
            while((n=r.read(buf))!=-1){
                if(out.length()+n>6_000_000)throw new IOException("响应过大");
                out.append(buf,0,n);
            }
            return out.toString().replace("\ufeff","").trim();
        }
    }
    static HttpURLConnection connect(String url)throws Exception{
        if(!web(url))throw new IOException();
        HttpURLConnection h=(HttpURLConnection)new URL(url).openConnection();
        h.setConnectTimeout(6500);h.setReadTimeout(8500);
        return h;
    }
    static String fetch(String url)throws Exception{
        HttpURLConnection h=connect(url);
        try{
            int status=h.getResponseCode();
            if((status==301||status==302||status==307||status==308)&&url.startsWith("http://")){
                String next=h.getHeaderField("Location");
                if(next!=null&&next.startsWith("https://")&&Objects.equals(Uri.parse(url).getHost(),Uri.parse(next).getHost()))return fetch(next);
            }
            if(status<200||status>=300)throw new IOException("HTTP "+status);
            return text(h.getInputStream());
        }finally{h.disconnect();}
    }
    static Map<String,String> importConfig(String raw)throws Exception{
        JSONArray sites=new JSONObject(raw).getJSONArray("sites");
        Map<String,String> result=new LinkedHashMap<>();
        for(int i=0;i<sites.length();i++){
            JSONObject site=sites.optJSONObject(i);
            if(site==null)continue;
            int type=site.optInt("type",-1);String url=site.optString("api").trim();
            String name=site.optString("name",site.optString("key")).trim();
            if((type==0||type==1)&&web(url)&&!name.isEmpty())result.put(name,Sources.resolveApi(url));
        }
        return result;
    }
    static boolean hasDirectItems(String name,String url){
        try{return !query(name,url,"",1,"").isEmpty();}
        catch(Exception ignored){return false;}
    }
    static List<Film> query(String name,String api,String keyword,int page,String id)throws Exception{
        return query(name,api,keyword,page,id,0);
    }
    static List<Film> query(String name,String api,String keyword,int page,String id,int type)throws Exception{
        return query(name,api,keyword,page,id,type,new boolean[1]);
    }
    static List<Film> query(String name,String api,String keyword,int page,String id,int type,boolean[] more)throws Exception{
        return query(name,api,keyword,page,id,type,more,false);
    }
    static List<Film> query(String name,String api,String keyword,int page,String id,int type,boolean[] more,boolean allowOngoing)throws Exception{
        if(ARCHIVE_URL.equals(api)){
            List<Film> items=archive(keyword,page,id);
            more[0]=items.size()>=24;
            return items;
        }
        String key=TitleSearch.normalize(keyword);
        if(!keyword.isEmpty())keyword=TitleSearch.query(keyword);
        Uri.Builder u=Uri.parse(api).buildUpon().appendQueryParameter("ac","detail");
        if(!id.isEmpty())u.appendQueryParameter("ids",id);
        else{
            if(type>0)u.appendQueryParameter("t",String.valueOf(type));
            if(!keyword.isEmpty())u.appendQueryParameter("wd",keyword);
            u.appendQueryParameter("pg",String.valueOf(page));
        }
        String raw=fetch(u.build().toString());
        List<Film> entries;
        if(raw.startsWith("<")){
            entries=xml(name,raw);
            Matcher count=Pattern.compile("pagecount=[\"'](\\d+)").matcher(raw);
            more[0]=count.find()?Integer.parseInt(count.group(1))>page:entries.size()>=20;
        }else{
            JSONObject data=new JSONObject(raw);
            entries=parseJson(name,data);
            more[0]=data.has("pagecount")?data.optInt("pagecount")>page:entries.size()>=20;
        }
        int originalCount=entries.size();
        entries.removeIf(f->!key.isEmpty()&&!f.matches(key));
        // Some providers return a generic feed even when a search term was supplied.
        if(!key.isEmpty()&&entries.size()*2<originalCount&&more[0]&&Sources.DEFAULTS.get("量子").equals(api)){
            more[0]=false;
        }
        if(id.isEmpty()){
            StringJoiner ids=new StringJoiner(",");
            for(Film f:entries)if(f.episodes.isEmpty()&&!f.hasLinks&&f.ref.matches("[0-9]+"))ids.add(f.ref);
            if(ids.length()>0){
                try{
                    List<Film> details=query(name,api,"",1,ids.toString(),0,new boolean[1],allowOngoing);
                    for(Film f:details)if(key.isEmpty()||f.matches(key))entries.add(f);
                }catch(Exception ignored){}
            }
        }
        entries.removeIf(f->!usable(f,allowOngoing));
        return entries;
    }
    private static List<Film> archive(String keyword,int page,String id)throws Exception{
        if(!id.isEmpty()){
            JSONObject item=new JSONObject(fetch("https://archive.org/metadata/"+Uri.encode(id)));
            Film f=archiveItem(item.getJSONObject("metadata"));
            JSONArray files=item.getJSONArray("files");
            for(String ext:new String[]{"mp4","m4v","webm","ogv"}){
                for(int i=0;i<files.length();i++){
                    JSONObject file=files.getJSONObject(i);
                    String path=file.optString("name");
                    if(!path.toLowerCase(Locale.ROOT).endsWith("."+ext)||file.optBoolean("private"))continue;
                    String line=path.contains("512kb")?"轻量 MP4":ext.toUpperCase(Locale.ROOT);
                    String stem=path.substring(0,path.lastIndexOf('.')).replaceFirst("(?i)(_512kb|_ia|_h264)$","");
                    f.add(stem,line,"https://archive.org/download/"+Uri.encode(id)+"/"+Uri.encode(path,"/"));
                }
            }
            if(f.episodes.size()==1){
                LinkedHashMap<String,String> only=f.episodes.values().iterator().next();
                f.episodes.clear();f.episodes.put("正片",only);
            }
            return Collections.singletonList(f);
        }
        String q="mediatype:movies AND (collection:feature_films OR collection:classic_tv OR collection:animationandcartoons)"
                +" AND licenseurl:*creativecommons* AND format:\"MPEG4\"";
        if(!keyword.isEmpty())q+=" AND title:\""+keyword.replaceAll("[\"\\\\]"," ")+"\"";
        String url=Uri.parse(ARCHIVE_URL).buildUpon().appendQueryParameter("q",q)
                .appendQueryParameter("fl[]","identifier").appendQueryParameter("fl[]","title")
                .appendQueryParameter("fl[]","year").appendQueryParameter("sort[]","downloads desc")
                .appendQueryParameter("rows","24").appendQueryParameter("page",String.valueOf(page))
                .appendQueryParameter("output","json").build().toString();
        JSONArray list=new JSONObject(fetch(url)).getJSONObject("response").getJSONArray("docs");
        List<Film> films=new ArrayList<>();
        for(int i=0;i<list.length();i++)films.add(archiveItem(list.getJSONObject(i)));
        return films;
    }
    private static Film archiveItem(JSONObject o)throws Exception{
        Film f=new Film(o.getString("title"));
        f.provider=ARCHIVE;f.genre="经典";f.id=f.ref=o.getString("identifier");
        f.year=o.optString("year",o.optString("date","")).replaceFirst("^(\\d{4}).*","$1");
        f.poster="https://archive.org/services/img/"+Uri.encode(f.id);
        return f;
    }
    static List<Film> xml(String name,String raw)throws Exception{
        XmlPullParser p=Xml.newPullParser();
        p.setInput(new StringReader(raw));
        ArrayList<Film> out=new ArrayList<>();
        Film f=null;
        for(int event=p.next();event!=XmlPullParser.END_DOCUMENT;event=p.next()){
            String tag=p.getName();
            if(event==XmlPullParser.START_TAG){
                if("video".equals(tag)){f=new Film(""); f.provider=name;continue;}
                if(f==null)continue;
                switch(tag){
                    case "name":f.title=p.nextText().trim();break;
                    case "pic":f.poster=p.nextText().trim();break;
                    case "type":f.genre=p.nextText().trim();break;
                    case "year":f.year=p.nextText().trim();break;
                    case "note":f.remarks=p.nextText().trim();break;
                    case "id":f.ref=p.nextText().trim();break;
                    case "dd":
                        String line=p.getAttributeValue(null,"flag");
                        parseLinks(f,Film.join(name,line==null?"":line),p.nextText());break;
                }
            }else if(event==XmlPullParser.END_TAG&&"video".equals(tag)&&f!=null){
                if(!f.title.isEmpty())out.add(f);f=null;
            }
        }
        if(out.isEmpty()&&!raw.contains("<list"))throw new IOException();
        return out;
    }
    static List<Film> json(String name,String raw)throws Exception{
        return parseJson(name,new JSONObject(raw));
    }
    static List<Film> parseJson(String name,JSONObject data)throws Exception{
        ArrayList<Film> out=new ArrayList<>();
        JSONArray list=data.getJSONArray("list");
        for(int i=0;i<list.length();i++){
            JSONObject o=list.getJSONObject(i);
            Film f=new Film(o.optString("vod_name").replaceAll("\\p{Cf}","")); f.provider=name;
            f.poster=o.optString("vod_pic");f.genre=o.optString("type_name");f.year=o.optString("vod_year");
            f.year=f.year.replaceFirst("^(\\d{4}).*","$1");
            String work=o.optString("vod_douban_id");
            if(work.matches("[1-9][0-9]{4,11}"))f.workId=work;
            f.aliases=o.optString("vod_sub","");
            f.ref=o.optString("vod_id");
            if(f.ref.matches("[0-9]+"))f.refs.put(name,f.ref);
            f.total=o.optInt("vod_total");
            f.remarks=o.optString("vod_remarks").trim();f.updated=o.optString("vod_time");
            String[] lines=o.optString("vod_play_from").split("\\$\\$\\$");
            String[] urls=o.optString("vod_play_url").split("\\$\\$\\$");
            for(int j=0;j<urls.length;j++)parseLinks(f,Sources.DEFAULTS.containsKey(name)?name:Film.join(name,j<lines.length?lines[j]:""),urls[j]);
            if(!f.title.isEmpty())out.add(f);
        }
        return out;
    }
    private static final Pattern NUMBER=Pattern.compile("^(?:第|(?i:ep))?0*(\\d{1,5})(?:集|话|期)?(?:已?完结|大结局|全)?$");
    private static final Pattern FINAL=Pattern.compile("(?:全|第)\\s*(\\d{1,5})\\s*集");
    private static final Pattern PREVIEW=Pattern.compile("预告|抢先|试看|片花|花絮|先导片|加载中|解说|预览|枪版|(?i:trailer|^TC(?:版|$))");
    private static final Pattern VIDEO=Pattern.compile("(?i).+\\.(m3u8|mpd|mp4|m4v|mkv|mov|webm|ogv|ts|flv|avi|mpeg|mpg|wmv|rmvb|m2ts)$");
    static boolean media(String url){
        Uri uri=Uri.parse(url);
        return web(url)&&uri.getUserInfo()==null&&uri.getPath()!=null&&VIDEO.matcher(uri.getPath()).matches();
    }
    private static final Pattern RELEASED=Pattern.compile("^(?:更新(?:至)?\\s*)?第?\\s*(\\d{1,5})\\s*[集话](?:$|\\s|[（(])");
    static boolean usable(Film f){return usable(f,false);}
    static boolean usable(Film f,boolean allowOngoing){
        f.ongoing=false;
        if(f.title.isEmpty()||f.episodes.isEmpty()||PREVIEW.matcher(f.title+f.genre).find()
                ||f.genre.matches(".*(伦理|三级|写真|两性|成人|体育|篮球|足球|台球|网球|赛事|斯诺克|排球|羽毛球|乒乓球).*"))return false;
        if(f.genre.contains("综艺"))return !f.remarks.contains("加载中");
        if("多喜一家人".equals(f.title)&&f.episodes.size()!=34)return false;
        boolean series=f.genre.endsWith("剧")||f.genre.endsWith("动漫")||f.episodes.containsKey("第1集");
        if(!series)return !PREVIEW.matcher(f.remarks).find();
        boolean ended=f.remarks.contains("完结")||f.remarks.contains("大结局")||f.remarks.startsWith("全")||f.remarks.matches("[0-9]+集全");
        Matcher m=FINAL.matcher(f.remarks);
        int total=ended&&m.find()?Integer.parseInt(m.group(1)):f.total;
        if("多喜一家人".equals(f.title))total=34;
        else if(!ended){
            Matcher released=RELEASED.matcher(f.remarks);
            if(released.find()){
                int advertised=Integer.parseInt(released.group(1));
                if(advertised<=0||total>1&&advertised>total)return false;
                if(total<=1||advertised!=total||f.remarks.contains("更新")){
                    if(!allowOngoing)return false;
                    f.ongoing=true;total=advertised;
                }
            }else if(f.remarks.contains("更新"))return false;
        }
        if(total<=1&&!f.ongoing){
            if(!ended)return false;
            total=f.episodes.size();
            if(total==1&&f.episodes.keySet().iterator().next().matches("全集.*|正片"))return true;
        }
        if(total>f.episodes.size()||total<1)return false;
        LinkedHashMap<String,LinkedHashMap<String,String>> ordered=new LinkedHashMap<>();
        Set<String> unique=new HashSet<>();
        for(int i=1;i<=total;i++){
            String ep="第"+i+"集";
            LinkedHashMap<String,String> lines=f.episodes.get(ep);
            if(lines==null||!unique.add(lines.values().iterator().next()))return false;
            ordered.put(ep,lines);
        }
        for(String ep:f.episodes.keySet()){
            Matcher num=NUMBER.matcher(ep);
            if(num.matches()&&Integer.parseInt(num.group(1))>total)return false;
        }
        f.episodes.clear();f.episodes.putAll(ordered);
        return true;
    }
    static void parseLinks(Film f,String line,String raw){
        if(!raw.trim().isEmpty())f.hasLinks=true;
        String[] items=raw.trim().split("#");
        for(String item:items){
            int cut=item.indexOf('$');
            String episode=cut<0?"正片":item.substring(0,cut).trim();
            String url=item.substring(cut+1).trim();
            if(!media(url)||PREVIEW.matcher(episode).find())continue;
            if(f.genre.contains("综艺")&&episode.matches(".*(发布会|未播集锦|预热|宣传片).*"))continue;
            Matcher m=NUMBER.matcher(episode);
            if(f.genre.contains("综艺")){
                episode=episode.replaceFirst("^第?(\\d{8})期?","$1")
                        .replaceAll("[\\s（）()]","").replaceFirst("第0+(\\d+)期","第$1期");
            }else if(m.matches())episode="第"+Integer.parseInt(m.group(1))+"集";
            else if(episode.isEmpty()||episode.matches("(?i)(HD|BD|高清|正片|超清|蓝光|1080P|720P|4K|国语|中字|DVD|原声|粤语|中字版)+")){
                if(items.length>1)f.add("正片",Film.join(line,episode),url);
                episode="正片";
            }
            f.add(episode,line,url);
        }
    }
}
