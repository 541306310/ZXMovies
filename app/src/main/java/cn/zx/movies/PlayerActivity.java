package cn.zx.movies;

import android.app.*;
import android.content.*;
import android.content.pm.ActivityInfo;
import android.content.res.*;
import android.graphics.*;
import android.os.*;
import android.net.Uri;
import android.view.*;
import android.widget.*;
import java.util.*;
import java.io.*;
import org.json.*;
import org.videolan.libvlc.*;
import org.videolan.libvlc.util.VLCVideoLayout;

public class PlayerActivity extends Screen {
    Film film;
    String episode,line;
    SharedPreferences prefs;
    LibVLC vlc;
    MediaPlayer player;
    VLCVideoLayout video;
    ParcelFileDescriptor file;
    AssetFileDescriptor asset;
    LinearLayout base,controls,details,top;
    FrameLayout stage,playButton;
    TextView position,duration,status,speedButton;
    ScrollView below;
    SeekBar seek;
    final Handler handler=new Handler(Looper.getMainLooper());
    final Set<String> tried=new HashSet<>();
    long resumeAt,current,length,lastMove,lastSaved;
    boolean paused,ended,dragging,stopped,failed,wasPlaying,ready;
    float speed=1;
    int generation,episodePage=-1;
    int refreshId;
    boolean refreshing,requested,waiting;
    TextView refreshButton;
    String activeUrl="";
    final Map<String,Playlist.Result> checks=new HashMap<>();
    final Set<String> pendingChecks=new HashSet<>();
    final Map<String,TextView> routeViews=new HashMap<>();
    TextView checkButton;
    HorizontalScrollView routeStrip;
    volatile int checkBatch;
    boolean attemptedChecks,startedMoving;
    long lastCheckAt;
    CastSession cast;
    LinearLayout castButton,switchButton;
    AlertDialog pickerDialog;
    volatile int discovery;
    static final String CAST="M3 8V5H21V19H16M3 12A8 8 0 0 1 11 20M3 16A4 4 0 0 1 7 20M3 20H3.1";
    @Override public void onCreate(Bundle state){
        super.onCreate(state);
        prefs=Film.prefs(this);
        try{film=Film.read(new JSONObject(prefs.getString("playing","")));}
        catch(Exception e){finish();return;}
        if(film.episodes.isEmpty()){finish();return;}
        episode=prefs.getString("ep"+film.key(),"");
        if(!film.episodes.containsKey(episode))episode=film.episodes.keySet().iterator().next();
        line=prefs.getString("line"+film.key(),"");
        if(!streams().containsKey(line))line=streams().keySet().iterator().next();
        if(Build.VERSION.SDK_INT>=33)getOnBackInvokedDispatcher().registerOnBackInvokedCallback(0,this::onBackPressed);
        vlc=new LibVLC(this,new ArrayList<>(Arrays.asList("--network-caching=1200","--no-video-title-show")));
        buildViews();
        film.save(this,"history",false);
        start(automatic()?Playlist.initial(streams(),line):line,savedPosition(),true);
        if(film.ongoing||film.genre.contains("综艺")||streams().size()==1&&film.refreshable())refresh(false);
        handler.post(tick);
    }
    LinkedHashMap<String,String> streams(){return film.episodes.get(episode);}
    long savedPosition(){return prefs.getLong("pos"+film.key()+episode,0);}
    void save(){
        if(film==null||episode==null)return;
        prefs.edit().putString("ep"+film.key(),episode).putString("line"+film.key(),line)
                .putLong("pos"+film.key()+episode,ended?0:current).apply();
    }
    void buildViews(){
        base=col();mount(base);stage=new FrameLayout(this);stage.setBackgroundColor(Color.BLACK);
        video=new VLCVideoLayout(this);stage.addView(video,FULL,FULL);
        View touch=new View(this);touch.setOnClickListener(v->{if(landscape()&&controls.isShown())hide.run();else show();});
        stage.addView(touch,FULL,FULL);
        status=label("",14,WHITE,true);status.setGravity(C);pad(status,14,10);round(status,20,0xbb111820);
        stage.addView(status,new FrameLayout.LayoutParams(AUTO,AUTO,C));
        top=row();top.setBackgroundColor(0x66000000);
        top.addView(action(BACK,"返回",23,WHITE,v->onBackPressed()),dp(48),dp(46));
        TextView title=label(film.title,15,WHITE,true);title.setSingleLine();
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);flex(top,title,dp(46));
        castButton=chip(CAST,"投屏",WHITE,0x66000000,v->chooseCast());
        top.addView(castButton,AUTO,dp(38));gap(top,4);
        switchButton=chip(SWITCH,"换流",WHITE,0x44000000,v->choose());
        top.addView(switchButton,AUTO,dp(38));gap(top,8);
        stage.addView(top,new FrameLayout.LayoutParams(FULL,AUTO,Gravity.TOP));
        controls=row();pad(controls,6,0);controls.setBackgroundColor(0xcc080b10);
        playButton=new FrameLayout(this);playButton.setOnClickListener(v->toggle());controls.addView(playButton,dp(42),dp(50));
        position=label("00:00",11,WHITE,false);duration=label("00:00",11,WHITE,false);controls.addView(position);
        seek=new SeekBar(this);seek.setMax(10000);flex(controls,seek,dp(46));controls.addView(duration);
        speedButton=label("1×",13,WHITE,true);speedButton.setGravity(C);speedButton.setOnClickListener(v->chooseSpeed());
        controls.addView(speedButton,dp(52),dp(46));controls.addView(action(MAX,"切换全屏",20,WHITE,v->fullscreen()),dp(40),dp(46));
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
            public void onStartTrackingTouch(SeekBar s){dragging=true;handler.removeCallbacks(hide);}
            public void onProgressChanged(SeekBar s,int p,boolean user){if(user)position.setText(clock(length*p/10000));}
            public void onStopTrackingTouch(SeekBar s){
                dragging=false;
                if(cast!=null&&ready&&length>0){
                    cast.control(true,length*s.getProgress()/10000,paused);
                }else if(player!=null&&player.isSeekable()&&length>0){
                    current=length*s.getProgress()/10000;player.setTime(current);lastMove=SystemClock.elapsedRealtime();save();
                }
                show();
            }
        });
        stage.addView(controls,new FrameLayout.LayoutParams(FULL,dp(50),Gravity.BOTTOM));
        base.addView(stage,FULL,dp(255));details=col();below=scroll(details);fill(base,below);resize();
    }
    void drawDetails(){
        details.removeAllViews();pad(details,17,19);
        boolean multiple=streams().size()>1;
        switchButton.setVisibility(multiple?View.VISIBLE:View.GONE);
        LinearLayout h=row();flex(h,label(film.title,21,WHITE,true),AUTO);
        boolean liked=film.favorite(this);
        h.addView(chip(liked?CHECK:STAR,liked?"已收藏":"收藏",liked?MINT:WHITE,PANEL,v->{
            film.save(this,"favorites",liked);drawDetails();
        }),AUTO,dp(39));details.addView(h);gap(details,7);
        LinearLayout metadata=row();
        flex(metadata,label(Film.join(film.info(),episode),13,MUTED,false),AUTO);
        if(film.refreshable()){
            refreshButton=label(refreshing?"正在更新…":"更新选集和线路",13,MINT,true);
            refreshButton.setOnClickListener(v->refresh(true));metadata.addView(refreshButton,AUTO,dp(40));
        }
        details.addView(metadata);gap(details,12);
        LinearLayout heading=row();flex(heading,label("播放线路",17,WHITE,true),dp(38));
        TextView auto=label(!multiple?"仅 1 条线路":automatic()?"自动换流  开":"自动换流  关",13,multiple&&automatic()?MINT:MUTED,true);
        if(multiple&&cast!=null){auto.setText("投屏中可手动换流");auto.setTextColor(MINT);}
        else if(multiple)auto.setOnClickListener(v->{prefs.edit().putBoolean("auto",!automatic()).apply();drawDetails();});
        heading.addView(auto,AUTO,dp(39));details.addView(heading);gap(details,8);
        routeViews.clear();checkButton=null;
        LinearLayout routes=row();int selected=0;
        for(String n:streams().keySet()){
            if(n.equals(line))selected=routes.getChildCount();
            TextView route=button(n,n.equals(line),v->manual(n));
            routeViews.put(n,route);
            routes.addView(route,AUTO,dp(43));gap(routes,9);
        }
        HorizontalScrollView s=strip(routes);routeStrip=s;details.addView(s);int i=selected;
        s.post(()->s.scrollTo(Math.max(0,routes.getChildAt(i).getRight()-s.getWidth()+dp(12)),0));
        if(streams().values().stream().anyMatch(Playlist::supports)){
            checkButton=label("",13,MINT,true);
            checkButton.setOnClickListener(v->checkRoutes(true));
            details.addView(checkButton,AUTO,dp(38));
        }
        updateChecks();
        if(film.episodes.size()>1){
            gap(details,23);LinearLayout picker=row();
            flex(picker,label(film.ongoing?"更新至第 "+film.episodes.size()+" 集":"选集  ·  "+film.episodes.size(),17,WHITE,true),AUTO);
            if(film.ongoing||film.genre.contains("综艺")){
                TextView latest=label("跳到最新",14,MINT,true);
                latest.setOnClickListener(v->{
                    String latestEpisode=film.latestEpisode();
                    if(episode.equals(latestEpisode))toast("当前已是最新一期或一集");else episode(latestEpisode);
                });picker.addView(latest,AUTO,dp(40));
            }
            details.addView(picker);gap(details,12);
            List<String> names=new ArrayList<>(film.episodes.keySet());
            int size=60;
            if(episodePage<0)episodePage=names.indexOf(episode)/size;
            if(names.size()>size){
                LinearLayout pages=row();
                for(int p=0;p*size<names.size();p++){
                    int page=p;
                    pages.addView(button((p*size+1)+"–"+Math.min((p+1)*size,names.size()),p==episodePage,
                            v->{episodePage=page;drawDetails();}));gap(pages,8);
                }
                HorizontalScrollView strip=strip(pages);details.addView(strip);gap(details,12);
                int selectedPage=episodePage;
                strip.post(()->strip.scrollTo(pages.getChildAt(selectedPage*2).getLeft(),0));
            }
            int cols=film.genre.contains("综艺")?2:3;
            LinearLayout r=null;int count=0;
            for(String ep:names.subList(episodePage*size,Math.min(names.size(),(episodePage+1)*size))){
                if(count++%cols==0){r=row();details.addView(r);gap(details,8);}
                TextView t=button(ep,ep.equals(episode),v->episode(ep));t.setMaxLines(2);pad(t,5,2);
                t.setEllipsize(android.text.TextUtils.TruncateAt.END);flex(r,t,dp(cols==2?54:42));gap(r,6);
            }
            while(count++%cols!=0){flex(r,new Space(this),1);gap(r,6);}
        }
        if(!film.id.isEmpty()){
            gap(details,28);details.addView(label("影片来源",16,WHITE,true));gap(details,10);
            details.addView(label("央视网".equals(film.group)?"央视网":"Internet Archive",14,MUTED,false));
        }
    }
    void updateChecks(){
        if(checkButton==null)return;
        checkButton.setText(!pendingChecks.isEmpty()?"正在检查本集清单…":checks.isEmpty()?"检查本集线路":"重新检查本集线路");
        routeViews.forEach((name,view)->{
            String url=streams().get(name);Playlist.Result result=checks.get(url);
            String tail=pendingChecks.contains(url)?" · 检查中":
                    result!=null?" · "+result.label():Playlist.recentFailure(url)?" · 刚才失败":"";
            view.setText(name+tail);
        });
        TextView selected=routeViews.get(line);
        HorizontalScrollView strip=routeStrip;
        if(selected!=null&&pendingChecks.isEmpty())strip.post(()->{
            if(strip==routeStrip)strip.scrollTo(Math.max(0,selected.getLeft()-dp(10)),0);
        });
    }
    void clearChecks(){
        checkBatch++;pendingChecks.clear();checks.clear();attemptedChecks=false;
    }
    void checkRoutes(boolean manual){
        if(!pendingChecks.isEmpty()||(!manual&&attemptedChecks))return;
        if(streams().values().stream().noneMatch(Playlist::supports))return;
        clearChecks();attemptedChecks=true;
        lastCheckAt=SystemClock.elapsedRealtime();
        int token=checkBatch;
        for(String url:streams().values()){
            if(!Playlist.supports(url)||!manual&&url.equals(activeUrl))continue;
            if(!pendingChecks.add(url))continue;
            Playlist.workers.execute(()->{
                if(token!=checkBatch)return;
                Playlist.Result result=Playlist.inspect(url);
                ui(()->{
                    if(token!=checkBatch)return;
                    pendingChecks.remove(url);checks.put(url,result);updateChecks();
                });
            });
        }
        updateChecks();
    }
    boolean automatic(){return prefs.getBoolean("auto",true);}
    void manual(String n){
        if(!n.equals(line)||failed||ended||!activeUrl.equals(streams().get(n)))start(n,ended?0:current,true);
    }
    void episode(String ep){
        if(ep.equals(episode))return;
        save();clearChecks();episode=ep;episodePage=-1;
        refreshId++;refreshing=requested=waiting=false;
        String preferred=streams().containsKey(line)?line:streams().keySet().iterator().next();
        start(automatic()?Playlist.initial(streams(),preferred):preferred,savedPosition(),true);
    }
    void choose(){
        if(streams().size()==1){toast("本集仅有一条线路");return;}
        String[] names=streams().keySet().toArray(new String[0]);
        new AlertDialog.Builder(this).setTitle("切换播放线路").setSingleChoiceItems(names,Arrays.asList(names).indexOf(line),
                (d,w)->{d.dismiss();manual(names[w]);}).show();
    }
    void chooseCast(){
        if(cast!=null){
            new AlertDialog.Builder(this).setTitle("已选择 · "+cast.tv.name)
                    .setMessage("结束投屏后，在手机上继续播放当前影片。")
                    .setPositiveButton("结束投屏", (d,w)->returnToPhone())
                    .setNegativeButton("取消",null).show();
            return;
        }
        LinearLayout box=col();pad(box,22,12);
        box.addView(label("请让手机和电视连接同一 Wi-Fi，并在电视上开启 DLNA 投屏。只选择信任的设备。",14,MUTED,false));
        gap(box,14);
        TextView hint=label("正在搜索附近的电视…",14,MINT,true);
        box.addView(hint);
        LinearLayout devices=col();box.addView(devices);
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle("投屏到电视").setView(scroll(box))
                .setNegativeButton("取消",null).setPositiveButton("重新搜索",null).show();
        pickerDialog=dialog;
        dialog.setOnDismissListener(d->{discovery++;pickerDialog=null;show();});
        Button retry=dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        retry.setOnClickListener(v->{
            int id=++discovery;
            retry.setEnabled(false);devices.removeAllViews();hint.setText("正在搜索附近的电视…");
            Set<String> found=new HashSet<>();
            pool.execute(()->{
                try{
                    Dlna.discover(getApplicationContext(),()->id!=discovery,tv->ui(()->{
                        if(id!=discovery||!dialog.isShowing()||!found.add(tv.control.toString()))return;
                        hint.setText("选择播放设备");
                        gap(devices,10);
                        TextView item=button(tv.name+"\n"+tv.peer.getHostAddress(),false,
                                btn->{dialog.dismiss();startCast(tv);});
                        item.setGravity(Gravity.START|V);devices.addView(item,FULL,AUTO);
                    }));
                }catch(Exception ignored){}
                ui(()->{
                    if(id!=discovery)return;
                    if(found.isEmpty())hint.setText("未发现设备，请检查 Wi-Fi 和电视投屏设置");
                    retry.setEnabled(true);
                });
            });
        });
        retry.performClick();
    }
    void startCast(Dlna tv){
        if(cast!=null)return;
        cast=new CastSession(this,tv);
        round(castButton,25,0xff176654);
        speedButton.setVisibility(View.GONE);
        start(line,ended?0:current,true);
    }
    void clearCast(){
        if(cast==null)return;
        cast.close();cast=null;
        round(castButton,25,0x66000000);
        speedButton.setVisibility(View.VISIBLE);
        drawDetails();
    }
    void returnToPhone(){
        clearCast();
        start(line,ended?0:current,true);
    }
    void castFailed(String message){
        toast(message);returnToPhone();
    }
    void castProgress(boolean isPaused,long at,long total){
        if(cast==null)return;
        if(at>=0)current=at;
        if(total>0)length=total;
        if(!ready||paused!=isPaused){
            ready=true;paused=isPaused;updatePlay();show();
            status.setText((paused?"已暂停 · ":"投屏中 · ")+cast.tv.name+"\n点击结束投屏");
        }
        if(!dragging){
            seek.setEnabled(length>0);
            seek.setProgress(length>0?(int)(10000*current/length):0);
            position.setText(clock(current));duration.setText(clock(length));
        }
        if(SystemClock.elapsedRealtime()-lastSaved>=4000){save();lastSaved=SystemClock.elapsedRealtime();}
    }
    void castStopped(){
        if(length>0&&current>0&&current>=length-3500){
            finishedEpisode();
        }else{
            clearCast();paused=true;ready=false;save();updatePlay();show();
            status.setText("电视已停止，点击在手机继续");status.setOnClickListener(v->start(line,current,true));
        }
    }
    void chooseSpeed(){
        float[] speeds={.5f,.75f,1f,1.25f,1.5f,2f};String[] names={"0.5×","0.75×","1×","1.25×","1.5×","2×"};
        new AlertDialog.Builder(this).setTitle("播放速度").setItems(names,(d,w)->{
            speed=speeds[w];if(player!=null)player.setRate(speed);speedButton.setText(names[w]);show();
        }).show();
    }
    void start(String next,long from,boolean reset){
        disposePlayer();int token=generation;
        if(reset){tried.clear();if(!refreshing)requested=false;}
        waiting=false;activeUrl=streams().get(next);tried.add(activeUrl);line=next;resumeAt=current=Math.max(0,from);length=0;
        paused=failed=ended=ready=startedMoving=false;
        lastMove=SystemClock.elapsedRealtime();save();drawDetails();updatePlay();show();
        seek.setEnabled(false);seek.setProgress(0);position.setText(clock(current));duration.setText("00:00");
        if(cast!=null){
            status.setVisibility(View.VISIBLE);
            status.setText("正在投屏 · "+cast.tv.name+"\n点击取消");
            status.setOnClickListener(v->chooseCast());
            cast.load(activeUrl,film.title+" "+episode,current);
            return;
        }
        status.setVisibility(View.VISIBLE);status.setText("正在连接 · "+line);status.setOnClickListener(null);
        String url=streams().get(line);
        if(url.startsWith("cctv:")){
            MainActivity.queries.execute(()->{
                try{
                    String hls=Cctv.resolve(url);
                    ui(()->{if(token==generation)connect(hls,from,token);});
                }catch(Exception e){ui(()->{if(token==generation)fail();});}
            });
            return;
        }
        connect(url,from,token);
    }
    void connect(String url,long from,int token){
        lastMove=SystemClock.elapsedRealtime();
        try{
            player=new MediaPlayer(vlc);
            player.attachViews(video,null,true,true);
            player.setEventListener(event->{if(token==generation&&!isFinishing())handle(event);});
            Media media;
            if(url.startsWith("asset:")){
                asset=getAssets().openFd(url.substring(6));
                media=new Media(vlc,asset);
            }else if(url.startsWith("content:")){
                file=getContentResolver().openFileDescriptor(Uri.parse(url),"r");
                if(file==null)throw new IOException();
                media=new Media(vlc,file.getFileDescriptor());
            }else media=new Media(vlc,Uri.parse(url));
            media.setHWDecoderEnabled(true,false);
            if(from>0)media.addOption(":start-time="+from/1000.0);
            player.setMedia(media);media.release();player.play();player.setRate(speed);
        }catch(Exception e){handler.post(()->{if(generation==token)fail();});}
    }
    void handle(MediaPlayer.Event e){
        switch(e.type){
            case MediaPlayer.Event.Playing:
                if(stopped||paused){player.pause();return;}
                if(!ready){ready=true;player.setRate(speed);}
                break;
            case MediaPlayer.Event.TimeChanged:
                long at=e.getTimeChanged();
                if(at<0||paused)return;
                if(resumeAt>1500&&at<resumeAt-1500&&player.isSeekable()){
                    player.setTime(resumeAt);resumeAt=0;return;
                }
                resumeAt=0;
                if(at!=current){
                    long now=SystemClock.elapsedRealtime();
                    if(at>current&&!startedMoving){
                        Playlist.succeeded(activeUrl);startedMoving=true;
                    }
                    if(attemptedChecks&&pendingChecks.isEmpty()&&now-lastCheckAt>90000){
                        clearChecks();updateChecks();
                    }
                    lastMove=now;current=at;
                }
                if(at>0)status.setVisibility(View.GONE);
                break;
            case MediaPlayer.Event.EncounteredError:fail();break;
            case MediaPlayer.Event.EndReached:
                if(!ready||(current<500&&length>1500)||(length>0&&length-current>5000)||length<=0){fail();return;}
                finishedEpisode();break;
        }
    }
    void finishedEpisode(){
        List<String> eps=new ArrayList<>(film.episodes.keySet());int i=eps.indexOf(episode);
        ended=true;save();
        if(i+1<eps.size()){episode(eps.get(i+1));return;}
        clearCast();updatePlay();show();status.setVisibility(View.VISIBLE);status.setText("重新播放");status.setOnClickListener(v->start(line,0,true));
    }
    void fail(){
        if(failed||ended||isFinishing()||waiting)return;
        Playlist.failed(activeUrl);
        if(automatic()){
            if(!requested)refresh(false);
            if(streams().size()>1)checkRoutes(false);
            if(tryNext())return;
            if(refreshing){
                disposePlayer();waiting=true;
                status.setVisibility(View.VISIBLE);status.setText("正在查找本集新线路…");
                status.setOnClickListener(null);return;
            }
        }
        playbackFailed();
    }
    boolean tryNext(){return tryNext(false);}
    boolean tryNext(boolean readyOnly){
        String next=Playlist.best(streams(),line,tried,checks,readyOnly);
        if(next==null)return false;
        toast("正在切换至 "+next);start(next,current,false);return true;
    }
    void playbackFailed(){
        waiting=false;failed=true;disposePlayer();updatePlay();show();
        status.setVisibility(View.VISIBLE);status.setText(streams().size()>1?"播放失败，点击重试或换流":"本集暂时无法播放，点击重试");status.setOnClickListener(v->start(line,current,true));
    }
    void refresh(boolean manual){
        if(refreshing||!film.refreshable())return;
        Map<String,String> sites=Catalog.sources(this);
        Map<String,String> refs=new LinkedHashMap<>(film.refs);
        if(sites.isEmpty()){if(manual)toast("未启用可搜索的来源");return;}
        requested=refreshing=true;
        if(refreshButton!=null)refreshButton.setText("正在更新…");
        int request=++refreshId;
        String title=film.title,ep=episode;
        boolean ongoing=film.ongoing;
        int[] pending={sites.size()};
        boolean[] changed={false};
        Runnable finishRefresh=()->{
            if(!refreshing||request!=refreshId)return;
            refreshing=false;refreshId++;
            if(changed[0]){
                prefs.edit().putString("playing",film.encode()).apply();
                film.save(this,"history",false);
                if(film.favorite(this))film.save(this,"favorites",false);
                drawDetails();
            }else if(refreshButton!=null)refreshButton.setText("更新选集和线路");
            if(waiting){if(!automatic()||!tryNext())playbackFailed();}
            else if(manual)toast(changed[0]?"选集和线路已更新":"暂无新的选集或线路");
        };
        handler.postDelayed(finishRefresh,12000);
        sites.forEach((name,api)->MainActivity.queries.execute(()->{
            List<Film> rows=new ArrayList<>();
            String id=refs.getOrDefault(name,"");
            try{
                if(!id.isEmpty()){
                    try{rows.addAll(Catalog.query(name,api,"",1,id,0,new boolean[1],ongoing));}
                    catch(Exception ignored){}
                }
                if(rows.stream().noneMatch(f->film.sameWork(f)&&f.episodes.containsKey(ep))){
                    if(Sources.browseOnly(api))rows.addAll(RecentIndex.search(this,name,api,title,1,new boolean[1],ongoing));
                    else rows.addAll(Catalog.query(name,api,title,1,"",0,new boolean[1],ongoing));
                }
            }
            catch(Exception ignored){}
            ui(()->{
                if(request!=refreshId||!refreshing)return;
                for(Film row:rows){
                    if(!film.updateFrom(row,ep))continue;
                    changed[0]=true;
                    if((waiting&&automatic())||(manual&&failed))tryNext();
                }
                if(--pending[0]==0){handler.removeCallbacks(finishRefresh);finishRefresh.run();}
            });
        }));
    }
    void disposePlayer(){
        generation++;
        if(player!=null){
            player.setEventListener(null);player.detachViews();player.stop();player.release();player=null;
        }
        if(file!=null){try{file.close();}catch(IOException ignored){}file=null;}
        if(asset!=null){try{asset.close();}catch(IOException ignored){}asset=null;}
    }
    void toggle(){
        if(ended||failed){start(line,ended?0:current,true);return;}
        if(cast!=null){
            if(ready)cast.control(false,0,!paused);
            return;
        }
        if(player==null){if(paused)start(line,current,true);return;}
        if(paused){player.play();lastMove=SystemClock.elapsedRealtime();}
        else{player.pause();save();}
        paused=!paused;updatePlay();show();
    }
    void updatePlay(){
        boolean play=paused||ended||failed;
        playButton.removeAllViews();playButton.addView(icon(play?PLAY:PAUSE,20,WHITE,true),FULL,FULL);
        playButton.setContentDescription(play?"播放":"暂停");stage.setKeepScreenOn(!play&&cast==null);
    }
    final Runnable tick=new Runnable(){
        public void run(){
            long now=SystemClock.elapsedRealtime();
            if(player!=null&&!stopped&&!ended&&!failed){
                length=Math.max(0,player.getLength());
                if(!dragging){
                    seek.setEnabled(length>0&&player.isSeekable());
                    seek.setProgress(length>0?(int)(10000*current/length):0);
                    position.setText(clock(current));duration.setText(clock(length));
                }
                if(!paused&&!dragging&&now-lastMove>3200){
                    if(automatic()&&streams().size()>1)checkRoutes(false);
                    if(now-lastMove>18000)fail();
                    else{
                        boolean switched=now-lastMove>(startedMoving?12000:8000)&&automatic()&&tryNext(true);
                        if(!switched&&ready){status.setText("正在缓冲…");status.setVisibility(View.VISIBLE);}
                    }
                }
                if(now-lastSaved>=4000){save();lastSaved=now;}
            }
            handler.postDelayed(this,400);
        }
    };
    boolean landscape(){return getResources().getConfiguration().orientation==Configuration.ORIENTATION_LANDSCAPE;}
    final Runnable hide=()->{if(landscape()&&!failed&&!ended&&cast==null){controls.setVisibility(View.GONE);top.setVisibility(View.GONE);}};
    void show(){
        handler.removeCallbacks(hide);controls.setVisibility(View.VISIBLE);top.setVisibility(View.VISIBLE);
        if(!paused&&landscape())handler.postDelayed(hide,4000);
    }
    void fullscreen(){setRequestedOrientation(landscape()?ActivityInfo.SCREEN_ORIENTATION_PORTRAIT:ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);}
    void resize(){
        boolean full=landscape();
        below.setVisibility(full?View.GONE:View.VISIBLE);
        stage.setLayoutParams(new LinearLayout.LayoutParams(FULL,full?FULL:width()*9/16+dp(49)));
        FrameLayout.LayoutParams lp=new FrameLayout.LayoutParams(FULL,FULL);lp.bottomMargin=full?0:dp(49);video.setLayoutParams(lp);
        if(Build.VERSION.SDK_INT>=30){
            WindowInsetsController c=getWindow().getInsetsController();
            if(c!=null){
                c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
                if(full)c.hide(WindowInsets.Type.systemBars());else c.show(WindowInsets.Type.systemBars());
            }
        }else getWindow().getDecorView().setSystemUiVisibility(full?5894:0);
        if(player!=null)video.post(()->{if(player!=null)player.updateVideoSurfaces();});show();
    }
    // API 33+ calls this through the registered OnBackInvokedDispatcher.
    @android.annotation.SuppressLint("GestureBackNavigation")
    @Override public void onBackPressed(){
        if(landscape())fullscreen();
        else if(cast!=null)new AlertDialog.Builder(this).setTitle("结束投屏并退出播放？")
                .setNegativeButton("继续投屏",null).setPositiveButton("结束并退出",(d,w)->finish()).show();
        else finish();
    }
    @Override public void onConfigurationChanged(Configuration config){super.onConfigurationChanged(config);resize();}
    @Override protected void onStop(){
        super.onStop();stopped=true;save();
        wasPlaying=player!=null&&!paused&&!ended&&!failed;
        if(wasPlaying)player.pause();
    }
    @Override protected void onStart(){
        super.onStart();stopped=false;
        if(wasPlaying&&player!=null){player.play();lastMove=SystemClock.elapsedRealtime();wasPlaying=false;}
    }
    @Override protected void onDestroy(){
        if(pickerDialog!=null)pickerDialog.dismiss();
        discovery++;
        if(cast!=null)cast.close();
        clearChecks();handler.removeCallbacksAndMessages(null);disposePlayer();if(vlc!=null)vlc.release();super.onDestroy();
    }
}
