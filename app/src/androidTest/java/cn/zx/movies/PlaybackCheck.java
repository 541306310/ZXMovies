package cn.zx.movies;

import android.app.Instrumentation;
import android.content.*;
import android.os.SystemClock;
import java.util.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.*;
import org.json.*;

// Only run in a separate package. The normal app's library and playback state are never changed.
final class PlaybackCheck {
    static void run(Instrumentation test)throws Exception{
        Context target=test.getTargetContext();
        if(!target.getPackageName().equals("cn.zx.movies.verification"))throw new AssertionError("test package required");
        try(ServerSocket server=new ServerSocket(0,12,InetAddress.getByName("127.0.0.1"))){
            String base="http://127.0.0.1:"+server.getLocalPort();
            ByteArrayOutputStream bytes=new ByteArrayOutputStream();
            try(InputStream asset=test.getContext().getAssets().open("test-pattern.ts")){
                byte[] buf=new byte[4096];int n;
                while((n=asset.read(buf))!=-1)bytes.write(buf,0,n);
            }
            AtomicInteger gone=new AtomicInteger(),catalog=new AtomicInteger();
            String json=new JSONObject().put("list",new JSONArray().put(new JSONObject()
                    .put("vod_name","测试剧").put("vod_year","2026").put("type_name","国产剧")
                    .put("vod_remarks","全2集").put("vod_play_url","第1集$"+base+"/one.m3u8#第2集$"+base+"/two.m3u8"))).toString();
            String manifest="#EXTM3U\n#EXT-X-VERSION:3\n#EXT-X-TARGETDURATION:3\n#EXT-X-MEDIA-SEQUENCE:0\n";
            for(int i=0;i<6;i++)manifest+=(i==0?"":"#EXT-X-DISCONTINUITY\n")+"#EXTINF:3.000,\n"+i+".ts\n";
            byte[] playlist=(manifest+"#EXT-X-ENDLIST\n").getBytes(StandardCharsets.UTF_8);
            Thread thread=new Thread(()->{
                while(!server.isClosed()){
                    try(Socket client=server.accept()){
                        client.setSoTimeout(3000);
                        BufferedReader request=new BufferedReader(new InputStreamReader(client.getInputStream(),StandardCharsets.US_ASCII));
                        String first=request.readLine();if(first==null)continue;
                        String path=first.split(" ")[1];
                        String header;
                        while((header=request.readLine())!=null&&!header.isEmpty()){}
                        String status="200 OK",type="application/json";byte[] body;
                        if(path.startsWith("/api?")){
                            catalog.incrementAndGet();body=json.getBytes(StandardCharsets.UTF_8);
                        }else if(path.equals("/web.m3u8")){
                            type="text/html";body="<html>Not a playlist</html>".getBytes(StandardCharsets.UTF_8);
                        }else if(path.equals("/master.m3u8")){
                            type="application/vnd.apple.mpegurl";
                            body="#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=320000\none.m3u8\n".getBytes(StandardCharsets.UTF_8);
                        }else if(path.startsWith("/gone")){
                            gone.incrementAndGet();status="410 Gone";body=new byte[0];
                        }else if(path.endsWith(".m3u8")){
                            type="application/vnd.apple.mpegurl";body=playlist;
                        }else{
                            type="video/mp2t";body=bytes.toByteArray();
                        }
                        OutputStream out=client.getOutputStream();
                        out.write(("HTTP/1.1 "+status+"\r\nContent-Type: "+type+"\r\nContent-Length: "+body.length+
                                "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
                        if(!first.startsWith("HEAD"))out.write(body);
                        out.flush();
                    }catch(IOException ignored){}
                }
            },"Local test server");
            thread.setDaemon(true);thread.start();
            Playlist.Result master=Playlist.inspect(base+"/master.m3u8");
            Playlist.Result web=Playlist.inspect(base+"/web.m3u8");
            if(master.state!=Playlist.State.READY||web.state!=Playlist.State.INVALID)throw new AssertionError("playlist probe");
            LinkedHashMap<String,String> sample=new LinkedHashMap<>();
            sample.put("当前","used");sample.put("网页","bad");sample.put("未知","unknown");sample.put("清单","good");
            Map<String,Playlist.Result> probes=new HashMap<>();
            probes.put("bad",web);probes.put("good",master);
            Set<String> tried=new HashSet<>(Collections.singleton("used"));
            if(!"清单".equals(Playlist.best(sample,"当前",tried,probes,true)))throw new AssertionError("playlist ranking");
            tried.add("good");
            if(Playlist.best(sample,"当前",tried,probes,true)!=null
                    ||!"未知".equals(Playlist.best(sample,"当前",tried,probes,false)))throw new AssertionError("no forced invalid switch");
            Map<String,String> choices=new LinkedHashMap<>();
            choices.put("坏",base+"/web.m3u8");choices.put("好",base+"/master.m3u8");
            if(!"好".equals(Playlist.initial(choices,"坏")))throw new AssertionError("skip failed route");
            Playlist.succeeded(base+"/web.m3u8");
            if(!"坏".equals(Playlist.initial(choices,"坏")))throw new AssertionError("recover route");
            Film f=new Film("测试剧");f.year="2026";f.genre="国产剧";
            f.add("第1集","本地测试",base+"/gone.m3u8");f.add("第2集","本地测试",base+"/gone2.m3u8");
            Film.prefs(target).edit().putString("sources",new JSONObject().put("本地测试",base+"/api").toString())
                    .putBoolean("sources13",true).putBoolean("auto",true).putString("playing",f.encode())
                    .putString("ep"+f.key(),"第1集").putLong("pos"+f.key()+"第1集",0).putLong("pos"+f.key()+"第2集",0).commit();
            PlayerActivity player=(PlayerActivity)test.startActivitySync(new Intent(target,PlayerActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            try{
                awaitVideo(test,player,"/one.m3u8");
                if(gone.get()==0||catalog.get()!=1)throw new AssertionError("did not recover from 410");
                test.runOnMainSync(()->{
                    player.film.add("第1集","网页",base+"/web.m3u8");
                    player.film.add("第1集","备选",base+"/master.m3u8");
                    player.drawDetails();player.checkButton.performClick();
                });
                AtomicBoolean found=new AtomicBoolean();
                long until=SystemClock.elapsedRealtime()+5500;
                while(!found.get()&&SystemClock.elapsedRealtime()<until){
                    test.runOnMainSync(()->found.set(player.pendingChecks.isEmpty()&&player.checks.size()==3
                            &&player.routeViews.get("网页").getText().toString().contains("异常")
                            &&player.routeViews.get("备选").getText().toString().contains("ms")));
                    SystemClock.sleep(60);
                }
                if(!found.get())throw new AssertionError("playlist UI status");
                test.runOnMainSync(()->player.episode("第2集"));
                awaitVideo(test,player,"/two.m3u8");
                if(!player.checks.isEmpty())throw new AssertionError("stale episode checks");
                new CastCheck().run(test,player);
            }finally{test.runOnMainSync(player::finish);test.waitForIdleSync();}
        }
    }
    static void awaitVideo(Instrumentation test,PlayerActivity player,String path){
        long deadline=SystemClock.elapsedRealtime()+27000;
        AtomicBoolean ok=new AtomicBoolean();
        AtomicReference<String> state=new AtomicReference<>();
        while(SystemClock.elapsedRealtime()<deadline){
            test.runOnMainSync(()->{
                ok.set(player.activeUrl.endsWith(path)&&player.ready&&player.current>500&&player.player!=null
                        &&player.player.getVideoTracksCount()>0);
                state.set(player.episode+" "+player.status.getText()+" "+player.current+"ms "+player.activeUrl);
            });
            if(ok.get())return;
            SystemClock.sleep(150);
        }
        throw new AssertionError("timeout "+path+" "+state.get());
    }
}
