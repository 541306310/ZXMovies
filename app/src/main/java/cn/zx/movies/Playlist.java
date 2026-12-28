package cn.zx.movies;

import android.net.Uri;
import android.os.SystemClock;
import java.io.*;
import java.net.*;
import java.util.*;
import java.util.concurrent.*;
import java.nio.charset.StandardCharsets;

/** Reads only the HLS index. VLC remains responsible for rendering the media. */
final class Playlist {
    enum State { READY, INVALID, UNKNOWN }
    static final ExecutorService workers=Executors.newFixedThreadPool(4);
    private static final android.util.LruCache<String,Long> unavailable=new android.util.LruCache<>(128);
    private static final long RETRY_AFTER=120000;
    static void failed(String url){
        if(supports(url))unavailable.put(url,SystemClock.elapsedRealtime()+RETRY_AFTER);
    }
    static void succeeded(String url){unavailable.remove(url);}
    static boolean recentFailure(String url){
        Long until=unavailable.get(url);
        return until!=null&&until>SystemClock.elapsedRealtime();
    }
    static String initial(Map<String,String> routes,String preferred){
        if(!routes.containsKey(preferred))preferred=routes.keySet().iterator().next();
        if(!recentFailure(routes.get(preferred)))return preferred;
        for(Map.Entry<String,String> row:routes.entrySet())if(!recentFailure(row.getValue()))return row.getKey();
        return preferred;
    }
    static final class Result {
        final State state;
        final long elapsed;
        Result(State state,long elapsed){this.state=state;this.elapsed=elapsed;}
        String label(){
            switch(state){
                case READY:return "清单 "+elapsed+" ms";
                case INVALID:return "清单异常";
                default:return "未确认";
            }
        }
    }
    static boolean supports(String url){
        String path=Uri.parse(url).getPath();
        return Catalog.web(url)&&path!=null&&path.toLowerCase(Locale.ROOT).endsWith(".m3u8");
    }
    static Result inspect(String url){
        long start=SystemClock.elapsedRealtime();
        State state=State.UNKNOWN;
        try{state=read(url,start,0);}catch(Exception ignored){}
        if(state==State.INVALID)failed(url);
        return new Result(state,SystemClock.elapsedRealtime()-start);
    }
    private static State read(String url,long start,int depth)throws Exception{
        int left=(int)(4500-(SystemClock.elapsedRealtime()-start));
        if(left<100||depth>2)return State.UNKNOWN;
        HttpURLConnection conn=Catalog.connect(url);
        conn.setConnectTimeout(Math.min(2200,left));conn.setReadTimeout(Math.min(2600,left));
        String child=null;
        try{
            int status=conn.getResponseCode();
            if(status==404||status==410)return State.INVALID;
            if(status<200||status>=300)return State.UNKNOWN;
            try(InputStream input=conn.getInputStream();ByteArrayOutputStream bytes=new ByteArrayOutputStream()){
                byte[] buf=new byte[2048];int n;
                while((n=input.read(buf))!=-1){
                    bytes.write(buf,0,n);
                    if(SystemClock.elapsedRealtime()-start>4500)return State.UNKNOWN;
                    if(bytes.size()>=4096)break;
                }
                String raw=new String(bytes.toByteArray(),StandardCharsets.UTF_8).replace("\ufeff","").trim();
                if(!raw.startsWith("#EXTM3U"))return State.INVALID;
                boolean segment=false,variant=false;
                for(String line:raw.split("\\r?\\n")){
                    line=line.trim();
                    if(line.isEmpty())continue;
                    if(line.startsWith("#EXT-X-STREAM-INF:"))variant=true;
                    if(line.startsWith("#EXTINF:"))segment=true;
                    if(line.startsWith("#"))continue;
                    if(segment)return State.READY;
                    if(variant){
                        URL next=new URL(conn.getURL(),line);
                        if(!Catalog.web(next.toString())||next.getUserInfo()!=null)return State.UNKNOWN;
                        if(!conn.getURL().getHost().equalsIgnoreCase(next.getHost()))return State.UNKNOWN;
                        child=next.toString();break;
                    }
                }
                if(child==null)return bytes.size()<4096?State.INVALID:State.UNKNOWN;
            }
        }finally{conn.disconnect();}
        State nested=read(child,start,depth+1);
        return nested==State.READY?State.READY:State.UNKNOWN;
    }
    static String best(Map<String,String> routes,String active,Set<String> tried,Map<String,Result> results,boolean readyOnly){
        List<String> names=new ArrayList<>(routes.keySet());
        int pos=names.indexOf(active);
        String best=null;long fastest=Long.MAX_VALUE;
        for(int i=1;i<=names.size();i++){
            String name=names.get((pos+i)%names.size()),url=routes.get(name);
            if(tried.contains(url))continue;
            Result r=results.get(url);
            boolean bad=recentFailure(url)||r!=null&&r.state==State.INVALID;
            if(readyOnly&&(r==null||r.state!=State.READY||bad))continue;
            long rank=bad?200000:r==null||r.state==State.UNKNOWN?100000:r.elapsed;
            if(rank<fastest){best=name;fastest=rank;}
        }
        return best;
    }
}
