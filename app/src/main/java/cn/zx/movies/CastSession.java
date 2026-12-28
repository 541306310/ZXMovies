package cn.zx.movies;

import android.os.SystemClock;
import java.util.Map;
import java.util.concurrent.*;

// One serial command queue per selection. A new episode invalidates older replies.
final class CastSession {
    final PlayerActivity screen;
    final Dlna tv;
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private volatile int version;
    private volatile boolean closed;
    private volatile CastFile file;
    private boolean assigned,playingSeen;
    private int failures;
    private long lastActive,resume;
    private final Runnable poll=()->submit(this::readState);
    private interface Command {void run(int id)throws Exception;}

    CastSession(PlayerActivity screen,Dlna tv){this.screen=screen;this.tv=tv;}

    private boolean valid(int id){return !closed&&version==id;}
    private void reply(int id,Runnable r){screen.ui(()->{if(valid(id))r.run();});}

    private void submit(Command job){
        if(closed)return;
        int id=version;
        worker.execute(()->{
            if(!valid(id))return;
            try{job.run(id);}
            catch(Exception e){reply(id,()->screen.castFailed("电视无法播放，请检查连接或更换线路"));}
        });
    }

    void load(String source,String title,long from){
        version++;
        screen.handler.removeCallbacks(poll);
        submit(id->{
            if(assigned){tv.stop();assigned=false;}
            if(file!=null){file.close();file=null;}
            if(!valid(id))return;
            String url=source.startsWith("cctv:")?Cctv.resolve(source):source;
            String mime=CastFile.mime(url);
            if(url.startsWith("asset:")||url.startsWith("content:")){
                file=new CastFile(screen,tv,url);url=file.url;mime=file.mime;
            }
            if(!valid(id))return;
            tv.setMedia(url,title,mime);assigned=true;
            if(!valid(id))return;
            tv.play();
            lastActive=SystemClock.elapsedRealtime();playingSeen=false;failures=0;resume=from;
            readState(id);
        });
    }

    private void readState(int id)throws Exception{
        if(!valid(id))return;
        Map<String,String> state;
        try{state=tv.call("GetTransportInfo","");failures=0;}
        catch(Exception e){
            if(++failures>=3)throw e;
            schedule(id);return;
        }
        String mode=state.get("CurrentTransportState");
        boolean paused="PAUSED_PLAYBACK".equals(mode);
        if("ERROR_OCCURRED".equals(state.get("CurrentTransportStatus")))throw new java.io.IOException();
        if("PLAYING".equals(mode)||paused){
            playingSeen=true;lastActive=SystemClock.elapsedRealtime();
            if(resume>=1000){
                try{tv.seek(resume);}
                catch(Exception e){reply(id,()->screen.toast("电视暂不支持续播，将从头播放"));}
                resume=0;
            }
            long at=-1,total=-1;
            try{
                Map<String,String> times=tv.call("GetPositionInfo","");
                at=Dlna.millis(times.get("RelTime"));total=Dlna.millis(times.get("TrackDuration"));
            }catch(Exception ignored){} // Some renderers play live streams without reporting a clock.
            long position=at,duration=total;
            reply(id,()->screen.castProgress(paused,position,duration));
        }else if(playingSeen&&("STOPPED".equals(mode)||"NO_MEDIA_PRESENT".equals(mode))){
            reply(id,screen::castStopped);return;
        }else if(SystemClock.elapsedRealtime()-lastActive>18000)throw new java.io.IOException();
        schedule(id);
    }

    private void schedule(int id){
        reply(id,()->screen.handler.postDelayed(poll,1500));
    }

    void control(boolean seek,long position,boolean pause){
        screen.handler.removeCallbacks(poll);
        version++;
        submit(id->{
            try{
                if(seek)tv.seek(position);
                else if(pause)tv.call("Pause","");
                else tv.play();
            }catch(Exception e){reply(id,()->screen.toast(seek?"电视不支持拖动进度":"电视未响应播放控制"));}
            readState(id);
        });
    }

    void close(){
        if(closed)return;
        closed=true;screen.handler.removeCallbacks(poll);
        if(file!=null)file.close();
        worker.execute(()->{
            if(file!=null)file.close();
            if(assigned)tv.stop();
        });
        worker.shutdown();
    }
}
