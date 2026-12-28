package cn.zx.movies;

import android.app.*;
import android.content.*;
import android.graphics.*;
import android.graphics.drawable.*;
import android.net.Uri;
import android.os.*;
import android.provider.OpenableColumns;
import android.text.*;
import android.view.*;
import android.view.inputmethod.*;
import android.widget.*;
import java.util.*;
import java.util.List;
import java.io.*;
import org.json.*;

public class MainActivity extends Screen {
    List<Film> builtins,local,results=new ArrayList<>();
    List<Film> albums=Collections.emptyList();
    List<List<Film>> seed=Collections.emptyList();
    int genre=0,seedRequest;
    final Map<Integer,List<Film>> homeResults=new HashMap<>();
    final Set<Integer> loading=new HashSet<>();
    LinearLayout root,body,nav;
    ScrollView page;
    volatile int revision;
    int tab,openRequest,pageNum=1;
    long lastFeed;
    String filter="精选",source="全部来源",search="",shelf="";
    boolean searching,includeOngoing;
    EditText queryField;
    final android.util.LruCache<String,Bitmap> art=new android.util.LruCache<String,Bitmap>(24*1024*1024){
        @Override protected int sizeOf(String key,Bitmap b){return b.getByteCount();}
    };
    final Map<String,List<ImageView>> pendingArt=new HashMap<>();
    @Override public void onCreate(Bundle state){
        super.onCreate(state);
        try{builtins=Film.list(Catalog.text(getAssets().open("movies.json")));}
        catch(IOException e){throw new IllegalStateException(e);}
        loadSeed();
        queries.execute(()->{
            try{
                List<Film> index=Cctv.index(getApplicationContext());
                ui(()->{albums=index;if((!searching&&(tab==0||source.equals("全部来源")||Cctv.GROUPS.contains(source)))||!search.isEmpty())render(page==null?0:page.getScrollY());});
            }catch(Exception ex){ui(()->toast("央视节目索引读取失败"));}
        });
        if(state!=null){includeOngoing=state.getBoolean("ongoing");source=state.getString("source","全部来源");genre=state.getInt("genre");pageNum=state.getInt("pg",1);tab=state.getInt("tab");search=state.getString("query","");searching=state.getBoolean("searching");}
        if(Build.VERSION.SDK_INT>=33)getOnBackInvokedDispatcher().registerOnBackInvokedCallback(0,this::onBackPressed);
    }
    void loadSeed(){
        int token=++seedRequest;
        Map<String,String> enabled=Catalog.sources(this);
        RecentIndex.update(this,enabled);
        seed=Collections.emptyList();homeResults.clear();loading.clear();
        queries.execute(()->{
            try{
                List<List<Film>> data=Sources.seed(getApplicationContext(),enabled);
                ui(()->{if(token==seedRequest){
                    seed=data;
                    if((tab<=1&&!searching&&shelf.isEmpty())||(searching&&!search.isEmpty()))render(page==null?0:page.getScrollY());
                }});
            }catch(Exception e){ui(()->toast("无法读取本地片单"));}
        });
    }
    @Override public void onSaveInstanceState(Bundle b){
        super.onSaveInstanceState(b);b.putBoolean("ongoing",includeOngoing);b.putString("source",source);b.putInt("pg",pageNum);b.putInt("genre",genre);b.putInt("tab",tab);b.putBoolean("searching",searching);b.putString("query",search);
    }
    @Override protected void onResume(){
        super.onResume();
        RecentIndex.update(this,Catalog.sources(this));
        render(page==null?0:page.getScrollY());
    }
    // API 33+ calls this through the registered OnBackInvokedDispatcher.
    @android.annotation.SuppressLint("GestureBackNavigation")
    @Override public void onBackPressed(){
        if(!shelf.isEmpty()){shelf="";render(0);}
        else if(searching){searching=false;search="";source="全部来源";pageNum=1;render(0);}
        else if(tab!=0||!filter.equals("精选"))go(0);
        else finish();
    }
    private void go(int n){
        tab=n;filter="精选";searching=false;search="";shelf="";genre=0;source=n==1?"电影":"全部来源";pageNum=1;render(0);
    }
    private void render(int y){
        homeSlots.clear();pendingArt.clear();revision++;root=col();body=col();pad(body,18,0);
        page=scroll(body);local=Film.shelf(this,"local");local.addAll(builtins);
        mount(root);
        if(searching)searchBar();
        else if(!shelf.isEmpty()){
            LinearLayout h=row();h.addView(action(BACK,"返回",23,WHITE,v->onBackPressed()),dp(48),dp(56));
            h.addView(label(shelf.equals("history")?"观看历史":"我的收藏",20,WHITE,true));root.addView(h);
        }else header();
        fill(root,page);gap(body,6);
        if(!shelf.isEmpty())grid(Film.shelf(this,shelf),true);
        else if(searching||tab==1)library();
        else if(tab==0)home();
        else personal();
        gap(body,22);
        if(!searching&&shelf.isEmpty())navigation();
        if(y>0)page.post(()->page.scrollTo(0,y));
    }
    void header(){
        LinearLayout h=row();h.setPadding(dp(14),dp(6),dp(9),dp(5));
        if(tab==0){
            ImageView logo=new ImageView(this);logo.setImageResource(R.drawable.icon);round(logo,10,PANEL);
            h.addView(logo,dp(37),dp(37));gap(h,6);
        }else gap(h,4);
        flex(h,label(new String[]{"知映","片库","我的"}[tab],23,WHITE,true),dp(49));
        h.addView(action(SEARCH,"搜索",23,WHITE,v->{includeOngoing=source.equals("追更");searching=true;source="全部来源";pageNum=1;render(0);}),dp(44),dp(46));
        h.addView(action(PLUS,"添加片源",26,WHITE,v->addMenu()),dp(42),dp(46));
        root.addView(h,FULL,AUTO);
    }
    void navigation(){
        nav=row();nav.setBackgroundColor(0xff10151e);
        String[] titles={"首页","片库","我的"},shapes={HOME,LIB,ME};
        for(int i=0;i<3;i++){
            int n=i,tint=tab==i?MINT:MUTED;
            LinearLayout item=col();item.setGravity(C);
            item.addView(icon(shapes[i],22,tint,false),dp(28),dp(26));
            gap(item,3);TextView caption=label(titles[i],11,tint,i==tab);caption.setGravity(C);item.addView(caption);
            item.setOnClickListener(v->go(n));flex(nav,item,dp(62));
        }
        root.addView(nav,FULL,AUTO);
    }
    void searchBar(){
        LinearLayout h=row();pad(h,6,8);
        h.addView(action(BACK,"返回",22,WHITE,v->onBackPressed()),dp(40),dp(44));
        EditText box=input("搜索电影、电视剧、综艺",true);queryField=box;box.setText(search);box.setSelection(search.length());
        box.setImeOptions(EditorInfo.IME_ACTION_SEARCH);flex(h,box,dp(42));gap(h,6);
        TextView run=label("搜索",15,MINT,true);run.setGravity(C);h.addView(run,dp(54),dp(44));
        run.setOnClickListener(v->{
            search=box.getText().toString().trim();pageNum=1;
            getSystemService(InputMethodManager.class).hideSoftInputFromWindow(box.getWindowToken(),0);render(0);
        });
        box.setOnEditorActionListener((v,action,event)->{run.performClick();return true;});
        root.addView(h);
        if(search.isEmpty())box.post(()->{box.requestFocus();getSystemService(InputMethodManager.class).showSoftInput(box,InputMethodManager.SHOW_IMPLICIT);});
    }
    void filters(List<String> names,String active,java.util.function.Consumer<String> select){
        LinearLayout h=row();
        for(String name:names){
            boolean on=active.equals(name);TextView v=label(name.equals("电视剧")?"央视剧":name,15,on?MINT:MUTED,on);
            pad(v,15,6);round(v,20,on?0xff19322e:0);v.setGravity(C);
            v.setOnClickListener(click->select.accept(name));h.addView(v,AUTO,dp(35));gap(h,3);
        }
        HorizontalScrollView s=strip(h);body.addView(s);gap(body,16);
        s.post(()->{int i=names.indexOf(active);if(i>0)s.scrollTo(Math.max(0,h.getChildAt(i*2).getRight()-s.getWidth()+dp(12)),0);});
    }
    void home(){
        if(SystemClock.elapsedRealtime()-lastFeed>900000L&&loading.isEmpty()){
            homeResults.clear();lastFeed=SystemClock.elapsedRealtime();
        }
        filters(Arrays.asList("精选","电影","完结剧","综艺","追更","电视剧","动画片","纪录片","已添加","华语","动画短片"),filter,x->{
            if(Arrays.asList(Sources.TABS).contains(x)||Cctv.GROUPS.contains(x)){browse(x);return;}
            filter=x;render(0);
        });
        if(!filter.equals("精选")){
            List<Film> selected=new ArrayList<>();
            for(Film f:local)if(f.group.equals(filter)||(filter.equals("动画短片")&&f.group.equals("动画"))||(filter.equals("电影")&&f.group.equals("华语")))selected.add(f);
            grid(selected,true);return;
        }
        List<Film> dramas=seed.isEmpty()?Collections.emptyList():Sources.combine(seed.get(1),true,"");
        Film pick=dramas.stream().filter(f->f.title.equals("多喜一家人")).findFirst().orElse(null);
        if(pick!=null){
            LinearLayout feature=row();round(feature,16,PANEL);pad(feature,12,12);
            ImageView poster=image(pick.poster);round(poster,9,BG);feature.addView(poster,dp(76),dp(102));gap(feature,13);
            LinearLayout info=col();info.addView(label("本周推荐",12,MINT,true));gap(info,8);
            info.addView(label(pick.title,19,WHITE,true));gap(info,8);
            info.addView(label("全 "+pick.episodes.size()+" 集  ·  "+pick.episodes.get("第1集").size()+" 条线路",13,MUTED,false));
            flex(feature,info,AUTO);feature.addView(action(PLAY,"播放多喜一家人",25,MINT,v->open(pick)),dp(44),dp(48));
            feature.setOnClickListener(v->open(pick));body.addView(feature,FULL,AUTO);
        }
        List<Film> history=Film.shelf(this,"history");
        if(!history.isEmpty()){section("继续观看","全部  ›",v->{shelf="history";render(0);});historyRow(history.get(0));}
        for(int i=0;i<3;i++)homeSection(i);
        if(!albums.isEmpty()){
            section("央视剧场","更多  ›",v->browse("电视剧"));
            grid(albums.subList(0,Math.min(3,albums.size())),false);
        }
        gap(body,18);hero(builtins.get(0));
        section("动画短片","更多  ›",v->{filter="动画短片";render(0);});grid(builtins.subList(1,4),false);
        section("华语经典","更多  ›",v->{filter="华语";render(0);});grid(builtins.subList(4,7),false);
        section("更多佳片","全部片库  ›",v->go(1));grid(builtins.subList(7,builtins.size()),false);
    }
    void homeSection(int tabIndex){
        String name=Sources.TABS[tabIndex];
        section(new String[]{"近期电影","新完结剧集","综艺更新"}[tabIndex],"更多  ›",v->browse(name));
        LinearLayout slot=col();body.addView(slot);
        drawSection(slot,tabIndex);
        if(seed.isEmpty()||homeResults.containsKey(tabIndex)||!loading.add(tabIndex))return;
        int request=seedRequest;
        Map<String,String> sites=Catalog.sources(this);
        sites.entrySet().removeIf(e->Sources.type(e.getValue(),tabIndex,0)==0);
        if(sites.isEmpty()){loading.remove(tabIndex);return;}
        int[] left={sites.size()};List<Film> fresh=new ArrayList<>();
        sites.forEach((key,url)->feeds.execute(()->{
            List<Film> rows=new ArrayList<>();
            try{rows.addAll(Catalog.query(key,url,"",1,"",Sources.type(url,tabIndex,Sources.homeGenre(url,tabIndex))));}catch(Exception ignored){}
            ui(()->{
                if(request!=seedRequest)return;
                fresh.addAll(rows);
                if(--left[0]==0||(!rows.isEmpty()&&!homeResults.containsKey(tabIndex))){
                    homeResults.put(tabIndex,fresh);
                    if(left[0]==0)loading.remove(tabIndex);
                    if(homeSlots.get(tabIndex)!=null&&homeSlots.get(tabIndex).isAttachedToWindow())
                        drawSection(homeSlots.get(tabIndex),tabIndex);
                }
            });
        }));
    }
    final Map<Integer,LinearLayout> homeSlots=new HashMap<>();
    void drawSection(LinearLayout slot,int index){
        homeSlots.put(index,slot);slot.removeAllViews();
        List<Film> rows=new ArrayList<>(homeResults.getOrDefault(index,Collections.emptyList()));
        if(!seed.isEmpty())rows.addAll(seed.get(index));
        List<Film> choices=Sources.combine(rows,true,"");
        choices.removeIf(f->f.title.equals("多喜一家人"));
        LinearLayout outer=body;body=slot;
        if(choices.isEmpty())notice(seed.isEmpty()?"正在读取片单…":"暂时没有符合条件的影片");
        else grid(choices.subList(0,Math.min(6,choices.size())),false);
        body=outer;
    }
    void browse(String name){genre=0;source=name;tab=1;pageNum=1;search="";searching=false;render(0);}
    void hero(Film f){
        FrameLayout box=new FrameLayout(this);round(box,20,PANEL);
        ImageView im=image("hero");box.addView(im,FULL,FULL);
        View mask=new View(this);mask.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0x00050910,0x07050910,0xe510151e,0xff10151e}));box.addView(mask,FULL,FULL);
        TextView badge=label("今日精选",11,WHITE,true);round(badge,8,0x88101a23);pad(badge,10,6);
        FrameLayout.LayoutParams tag=new FrameLayout.LayoutParams(AUTO,AUTO);tag.leftMargin=tag.topMargin=dp(14);
        box.addView(badge,tag);
        LinearLayout info=col();pad(info,17,17);
        info.addView(label("羊驼历险记",26,WHITE,true));gap(info,6);
        info.addView(label("最后的浆果   /   2016   ·   动画喜剧   ·   3 分钟",12,0xffd6dce0,false));gap(info,16);
        LinearLayout h=row();
        h.addView(chip(PLAY,progress(f)>0?"继续观看":"立即播放",INK,MINT,v->play(f)),AUTO,dp(40));
        gap(h,10);boolean liked=f.favorite(this);
        h.addView(chip(liked?CHECK:PLUS,liked?"已收藏":"收藏",WHITE,0x33ffffff,v->{f.save(this,"favorites",liked);render(page.getScrollY());}),AUTO,dp(40));
        info.addView(h);box.addView(info,new FrameLayout.LayoutParams(FULL,AUTO,Gravity.BOTTOM));
        box.setOnClickListener(v->play(f));body.addView(box,FULL,Math.min(dp(370),(int)((width()-dp(36))*.78)));
    }
    long progress(Film f){return Film.prefs(this).getLong("pos"+f.key()+Film.prefs(this).getString("ep"+f.key(),"正片"),0);}
    void section(String title,String more,View.OnClickListener click){
        gap(body,22);LinearLayout h=row();flex(h,label(title,19,WHITE,true),dp(32));
        TextView t=label(more,13,MUTED,false);t.setOnClickListener(click);h.addView(t,AUTO,dp(32));
        body.addView(h);gap(body,10);
    }
    ImageView image(String key){
        ImageView im=new ImageView(this);im.setScaleType(ImageView.ScaleType.CENTER_CROP);
        if(key.isEmpty())return im;
        Bitmap bm=art.get(key);
        if(bm!=null){im.setImageBitmap(bm);return im;}
        if(Catalog.web(key)){
            int token=revision;
            List<ImageView> queue=pendingArt.computeIfAbsent(key,k->new ArrayList<>());
            queue.add(im);
            if(queue.size()>1)return im;
            pool.execute(()->{
                if(token!=revision)return;
                Bitmap decoded=null;
                try{
                    java.net.HttpURLConnection h=Catalog.connect(key);
                    try(InputStream in=h.getInputStream();ByteArrayOutputStream bytes=new ByteArrayOutputStream()){
                        byte[] part=new byte[8192];int n;
                        while((n=in.read(part))>0){
                            if(token!=revision||bytes.size()+n>4*1024*1024)throw new IOException();
                            bytes.write(part,0,n);
                        }
                        byte[] data=bytes.toByteArray();
                        BitmapFactory.Options o=new BitmapFactory.Options();o.inJustDecodeBounds=true;
                        BitmapFactory.decodeByteArray(data,0,data.length,o);
                        o.inJustDecodeBounds=false;o.inSampleSize=1;
                        while(o.outWidth/o.inSampleSize>600||o.outHeight/o.inSampleSize>840)o.inSampleSize*=2;
                        decoded=BitmapFactory.decodeByteArray(data,0,data.length,o);
                    }finally{h.disconnect();}
                }catch(Exception ignored){}
                Bitmap poster=decoded;
                ui(()->{
                    if(token!=revision)return;
                    pendingArt.remove(key);
                    if(poster==null)return;
                    art.put(key,poster);
                    for(ImageView target:queue)target.setImageBitmap(poster);
                });
            });
        }else if(key.matches("[A-Za-z0-9_-]+")){
            try(InputStream in=getAssets().open("art/"+key+".webp")){
                Bitmap b=BitmapFactory.decodeStream(in);if(b!=null){art.put(key,b);im.setImageBitmap(b);}
            }catch(Exception ignored){}
        }
        return im;
    }
    void grid(List<Film> films,boolean empty){
        if(films.size()>36){
            grid(films.subList(0,36),false);
            LinearLayout host=body;
            LinearLayout expand=col();gap(expand,16);
            expand.addView(button("显示更多  ·  还剩 "+(films.size()-36)+" 部",false,v->{
                int at=host.indexOfChild(expand);
                if(at<0)return;
                host.removeViewAt(at);
                LinearLayout more=col();host.addView(more,at);
                LinearLayout previous=body;body=more;gap(more,18);grid(films.subList(36,films.size()),false);body=previous;
            }));
            host.addView(expand);
            return;
        }
        if(films.isEmpty()&&empty){notice("暂时没有影片");return;}
        int count=Math.min(6,Math.max(3,width()/dp(155)));
        if(films.size()==3)count=3;
        int height=Math.min(dp(222),(int)((width()-dp(36+10*(count-1)))/count*1.32));
        for(int i=0;i<films.size();i+=count){
            if(i>0)gap(body,18);LinearLayout h=row();h.setGravity(Gravity.TOP);
            for(int j=0;j<count;j++){
                if(j>0)gap(h,10);
                if(i+j>=films.size()){flex(h,new Space(this),1);continue;}
                Film f=films.get(i+j);LinearLayout card=col();
                FrameLayout cover=new FrameLayout(this);round(cover,12,PANEL);
                TextView p=label(f.title,14,MUTED,true);p.setGravity(C);pad(p,8,0);cover.addView(p,FULL,FULL);
                cover.addView(image(f.poster.isEmpty()?f.id:f.poster),FULL,FULL);
                int lines=f.episodes.isEmpty()?0:f.episodes.values().iterator().next().size();
                String tag=f.episodes.size()>1?f.episodes.size()+" 集":lines>1?lines+" 线":f.minutes>0?f.minutes+" 分钟":"";
                if(f.ongoing)tag="更新至 "+f.episodes.size()+" 集";
                else if(f.genre.contains("综艺"))tag=f.episodes.size()+" 条";
                else if(lines>1&&f.episodes.size()>1)tag+=" · "+lines+" 线";
                if(!tag.isEmpty()){
                    TextView b=label(tag,10,WHITE,true);pad(b,6,3);round(b,6,0xb010141a);
                    FrameLayout.LayoutParams lp=new FrameLayout.LayoutParams(AUTO,AUTO,Gravity.RIGHT|Gravity.BOTTOM);
                    lp.bottomMargin=lp.rightMargin=dp(6);cover.addView(b,lp);
                }
                card.addView(cover,FULL,height);gap(card,8);
                TextView t=label(f.title,14,WHITE,true);t.setSingleLine();t.setEllipsize(TextUtils.TruncateAt.END);card.addView(t);
                card.setContentDescription(f.title+" "+f.info());
                gap(card,4);TextView sub=label(Film.join(f.year,f.genre),11,MUTED,false);sub.setSingleLine();card.addView(sub);
                card.setOnClickListener(v->open(f));
                if("已添加".equals(f.group))card.setOnLongClickListener(v->{confirm("从片库移除这部影片？",()->{f.save(this,"local",true);render(0);});return true;});
                flex(h,card,AUTO);
            }
            body.addView(h,FULL,AUTO);
        }
    }
    void open(Film f){
        if(!f.episodes.isEmpty()){play(f);return;}
        if("央视网".equals(f.group)){
            int token=revision,request=++openRequest;
            toast("正在获取央视网选集");
            queries.execute(()->{
                try{
                    Film full=Cctv.episodes(f);
                    ui(()->{
                        if(token!=revision||request!=openRequest)return;
                        if(full.episodes.isEmpty())toast("央视网当前未提供完整选集");else play(full);
                    });
                }catch(Exception e){ui(()->{if(token==revision&&request==openRequest)toast("连接央视网失败，请检查网络");});}
            });
            return;
        }
        String api=Catalog.ARCHIVE.equals(f.provider)?Catalog.ARCHIVE_URL:Catalog.sources(this).get(f.provider);
        if(api==null||f.ref.isEmpty()){toast("暂无播放地址");return;}
        int token=revision,request=++openRequest;toast("正在获取播放地址");
        queries.execute(()->{
            try{
                Film full=Catalog.query(f.provider,api,"",1,f.ref).get(0);
                ui(()->{if(token==revision&&request==openRequest)play(full);});
            }catch(Exception e){ui(()->{if(token==revision&&request==openRequest)toast("获取失败，请尝试其他来源");});}
        });
    }
    void submitTitle(String title){
        getSystemService(InputMethodManager.class).hideSoftInputFromWindow(queryField.getWindowToken(),0);
        search=title;pageNum=1;render(0);
    }
    void suggest(){
        if(source.equals("全部来源")){
            gap(body,10);body.addView(label("近期更新",15,WHITE,true));gap(body,10);
            for(int i=0;i<3;i++){
                List<Film> items=new ArrayList<>(homeResults.getOrDefault(i,Collections.emptyList()));
                if(!seed.isEmpty())items.addAll(seed.get(i));
                List<Film> candidates=Sources.combine(items,true,"");
                if(candidates.isEmpty())continue;
                LinearLayout row=row();
                for(Film f:candidates.subList(0,Math.min(5,candidates.size()))){
                    row.addView(button(f.title,false,v->submitTitle(f.title)));gap(row,8);
                }
                body.addView(strip(row));gap(body,8);
            }
        }
        gap(body,10);body.addView(label("常搜片名",15,WHITE,true));gap(body,10);
        for(String[] words:new String[][]{{"多喜一家人","西游记","三国演义"},{"红楼梦","熊出没","舌尖上的中国"},{"武林外传"}}){
            LinearLayout r=row();
            for(String title:words){
                r.addView(button(title,false,v->submitTitle(title)));gap(r,8);
            }
            body.addView(strip(r));gap(body,8);
        }
    }
    void play(Film f){
        openRequest++;
        if(f.episodes.isEmpty()){toast("没有可直放的线路");return;}
        Film.prefs(this).edit().putString("playing",f.encode()).apply();
        startActivity(new Intent(this,PlayerActivity.class));
    }
    void notice(String msg){
        TextView t=label(msg,14,MUTED,false);t.setGravity(C);pad(t,10,24);body.addView(t,FULL,AUTO);
    }
    static final java.util.concurrent.ExecutorService queries=java.util.concurrent.Executors.newFixedThreadPool(8);
    static final java.util.concurrent.ExecutorService feeds=java.util.concurrent.Executors.newFixedThreadPool(3);
    int libraryType(String api,int channel,int group){
        if(channel==0)group=group==0?Sources.homeGenre(api,channel):group-1;
        return Sources.type(api,channel,group);
    }
    void library(){
        Map<String,String> apis=Catalog.sources(this);
        List<String> names=new ArrayList<>();names.add("全部来源");
        if(!searching)names.addAll(Arrays.asList(Sources.TABS));
        names.addAll(Cctv.GROUPS);names.add("精选片库");
        apis.put(Catalog.ARCHIVE,Catalog.ARCHIVE_URL);names.addAll(apis.keySet());
        filters(names,source,x->{
            if(searching)search=queryField.getText().toString().trim();
            source=x;pageNum=1;genre=0;render(0);
        });
        if(searching&&(source.equals("全部来源")||apis.containsKey(source)&&!source.equals(Catalog.ARCHIVE))){
            filters(Arrays.asList("仅完结剧","包含连载剧"),includeOngoing?"包含连载剧":"仅完结剧",x->{
                search=queryField.getText().toString().trim();includeOngoing=x.equals("包含连载剧");pageNum=1;render(0);
            });
        }
        if(searching&&search.isEmpty()){suggest();return;}
        int channel=Arrays.asList(Sources.TABS).indexOf(source);
        boolean ongoing=channel==3||(searching&&includeOngoing);
        if(channel>=0){
            List<String> groups=new ArrayList<>(Arrays.asList(Sources.GENRES[Sources.category(channel)]));
            if(channel==0)groups.add(0,"近期");
            filters(groups,groups.get(genre),x->{genre=groups.indexOf(x);pageNum=1;render(0);});
            apis.entrySet().removeIf(x->libraryType(x.getValue(),channel,genre)==0);
        }else if(!source.equals("全部来源"))apis.entrySet().removeIf(x->!x.getKey().equals(source));
        String q=search,key=TitleSearch.normalize(q);
        int token=revision,pg=pageNum,group=genre;
        List<Film> fallback=new ArrayList<>();
        if(pg==1){
            if(channel==0&&genre==0)fallback.addAll(homeResults.getOrDefault(0,Collections.emptyList()));
            for(int i=0;i<seed.size();i++){
                if(channel>=0&&(i!=channel||genre!=0&&!(channel==0&&genre==1)))continue;
                if(channel<0&&q.isEmpty())continue;
                for(Film f:seed.get(i))if((channel>=0||source.equals("全部来源")||source.equals(f.provider))
                        &&f.matches(key))fallback.add(f);
            }
            if(searching&&source.equals("全部来源")){
                for(List<Film> rows:homeResults.values())for(Film f:rows)
                    if(f.matches(key))fallback.add(f);
            }
            if(source.equals("全部来源")||source.equals("精选片库"))
                for(Film f:local)if(f.matches(key)||Cctv.norm(f.id).contains(key))fallback.add(f);
        }
        List<Film> matches=Cctv.match(albums,source,q);
        int offset=(pg-1)*Cctv.PAGE;
        boolean more=matches.size()>offset+Cctv.PAGE;
        boolean[] hasNext={more};
        if(offset<matches.size())fallback.addAll(matches.subList(offset,Math.min(offset+Cctv.PAGE,matches.size())));
        TextView status=label(apis.isEmpty()?"本地片单  ·  第 "+pg+" 页":"正在更新 "+apis.size()+" 个来源…",13,MUTED,false);
        pad(status,0,8);body.addView(status);gap(body,6);
        LinearLayout list=col();body.addView(list);LinearLayout outer=body;
        results=Sources.combine(fallback,channel>=0,q);body=list;grid(results,apis.isEmpty());body=outer;
        if(apis.isEmpty()){pagination(outer,pg,more);return;}
        int[] remaining={apis.size()};List<String> failed=new ArrayList<>();
        List<Film> fresh=new ArrayList<>();
        Runnable redraw=()->{
            if(token!=revision)return;
            List<Film> all=new ArrayList<>(fresh);all.addAll(fallback);
            results=Sources.combine(all,channel>=0,q);
            if(channel==3)results.removeIf(f->!f.ongoing);
            list.removeAllViews();body=list;grid(results,false);body=outer;
        };
        apis.forEach((name,url)->queries.execute(()->{
            if(token!=revision)return;
            boolean[] next={false};
            List<Film> response;
            try{
                if(!q.isEmpty()&&Sources.browseOnly(url))response=RecentIndex.search(this,name,url,q,pg,next,ongoing);
                else response=Catalog.query(name,url,q,pg,"",libraryType(url,channel,group),next,ongoing);
            }catch(Exception ex){response=null;}
            List<Film> found=response;
            ui(()->{
                if(token!=revision)return;
                hasNext[0]|=next[0];
                if(found==null)failed.add(name);
                else if(!found.isEmpty()){
                    fresh.addAll(found);list.removeCallbacks(redraw);list.postDelayed(redraw,180);
                }
                if(--remaining[0]>0)return;
                list.removeCallbacks(redraw);redraw.run();
                status.setText((results.isEmpty()?(failed.size()==apis.size()?"在线片源均未连接":"本页没有匹配的完整正片"):
                        "第 "+pg+" 页  ·  "+results.size()+" 部")+
                        (failed.isEmpty()?"  ·  刷新":"\n"+String.join("、",failed)+"连接失败，点此重试"));
                status.setOnClickListener(v->render(0));
                pagination(outer,pg,hasNext[0]);
            });
        }));
    }
    void pagination(LinearLayout outer,int pg,boolean more){
        LinearLayout h=row();gap(outer,12);
        if(pg>1)h.addView(button("上一页",false,v->{pageNum--;render(0);}));
        gap(h,10);if(more)h.addView(button("下一页",false,v->{pageNum++;render(0);}));
        outer.addView(h);
    }
    void historyRow(Film f){
        LinearLayout h=row();round(h,14,PANEL);pad(h,10,10);
        ImageView im=image(f.poster.isEmpty()?f.id:f.poster);round(im,9,BG);h.addView(im,dp(96),dp(58));gap(h,12);
        LinearLayout t=col();TextView title=label(f.title,14,WHITE,true);title.setSingleLine();t.addView(title);
        gap(t,6);t.addView(label(progress(f)>0?"上次看到 "+clock(progress(f)):"重新播放",12,MUTED,false));
        flex(h,t,AUTO);h.addView(icon(PLAY,20,MINT,true),dp(36),dp(36));h.setOnClickListener(v->play(f));body.addView(h);
    }
    void personal(){
        section("观看历史","全部  ›",v->{shelf="history";render(0);});
        List<Film> recent=Film.shelf(this,"history");if(!recent.isEmpty())historyRow(recent.get(0));else notice("还没有观看记录");
        section("我的收藏","全部  ›",v->{shelf="favorites";render(0);});
        List<Film> liked=Film.shelf(this,"favorites");grid(liked.subList(0,Math.min(3,liked.size())),true);
        section("片源管理","添加  ＋",v->addMenu());
        body.addView(button("检查 4 个 TVBox 配置",false,v->checkConfigs((TextView)v)));gap(body,12);
        Catalog.sources(this).forEach((key,url)->{
            TextView t=label(key+(Sources.browseOnly(url)?"（近期索引）":"")+"    ·    "+Uri.parse(url).getHost(),14,WHITE,false);pad(t,14,16);round(t,12,PANEL);
            t.setOnClickListener(v->confirm("移除「"+key+"」？",()->{
                Map<String,String> m=Catalog.sources(this);m.remove(key);saveSources(m);
            }));body.addView(t);gap(body,8);
        });
        body.addView(button("恢复默认接口",false,v->confirm("恢复默认接口并清除自定义接口？",()->{
            Film.prefs(this).edit().remove("sources").apply();loadSeed();render(0);
        })));
        gap(body,18);body.addView(button("影片来源与开源许可",false,v->{
            try{new AlertDialog.Builder(this).setTitle("知映  1.7").setMessage(Catalog.text(getAssets().open("credits.txt"))).setPositiveButton("关闭",null).show();}
            catch(Exception ignored){}
        }));
    }
    void checkConfigs(TextView button){
        button.setEnabled(false);button.setText("正在读取配置…");
        Map<String,String> additions=new LinkedHashMap<>();
        Map<String,String> reports=new LinkedHashMap<>();
        Sources.CONFIGS.forEach((name,url)->queries.execute(()->{
            String message;
            Map<String,String> usable=new LinkedHashMap<>();
            try{
                String raw=Catalog.fetch(url);
                if(raw.startsWith("<"))message="返回网页";
                else{
                    Map<String,String> config=Catalog.importConfig(raw);
                    for(Map.Entry<String,String> site:config.entrySet()){
                        if(usable.containsValue(site.getValue()))continue;
                        if(Catalog.hasDirectItems(site.getKey(),site.getValue()))usable.put(site.getKey(),site.getValue());
                    }
                    message=config.isEmpty()?"没有直连接口":usable.size()+" / "+config.size()+" 个目录返回直链";
                    if(usable.containsValue(Sources.DEFAULTS.get("量子")))message+="（量子备用）";
                }
            }catch(Exception ex){
                String error=ex.getMessage();
                message=error!=null&&error.matches("HTTP [0-9]{3}")?error:"无法读取配置";
            }
            String status=message;
            ui(()->{
                Sources.append(additions,usable);reports.put(name,status);
                button.setText("已检查 "+reports.size()+" / 4");
                if(reports.size()!=Sources.CONFIGS.size())return;
                button.setEnabled(true);button.setText("检查 4 个 TVBox 配置");
                if(!button.isAttachedToWindow())return;
                Map<String,String> sites=Catalog.sources(this);
                additions.entrySet().removeIf(e->sites.containsValue(e.getValue()));
                StringBuilder text=new StringBuilder();
                Sources.CONFIGS.keySet().forEach(k->text.append(k).append("  ·  ").append(reports.get(k)).append("\n"));
                text.append("\n").append(additions.isEmpty()?"暂无新接口":"可添加 "+String.join("、",additions.keySet()));
                AlertDialog.Builder dialog=new AlertDialog.Builder(this).setTitle("配置检查结果").setMessage(text)
                        .setNegativeButton("关闭",null);
                if(!additions.isEmpty())dialog.setPositiveButton("添加",(d,w)->{
                    Map<String,String> current=Catalog.sources(this);Sources.append(current,additions);saveSources(current);
                });
                dialog.show();
            });
        }));
    }
    void confirm(String text,Runnable run){new AlertDialog.Builder(this).setMessage(text).setNegativeButton("取消",null).setPositiveButton("确定",(d,w)->run.run()).show();}
    void addMenu(){
        new AlertDialog.Builder(this).setTitle("添加到知映").setItems(new String[]{"播放链接 · 支持多条线路","打开本地视频","添加点播接口","导入 TVBox 配置文件","导入 TVBox 配置网址"},(d,w)->{
            if(w==1||w==3)startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                    .setType(w==1?"video/*":"*/*").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION),w);
            else form(w);
        }).show();
    }
    EditText input(String hint,boolean single){
        EditText e=new EditText(this);e.setTextSize(15);e.setHint(hint);e.setSingleLine(single);
        e.setTextColor(WHITE);e.setHintTextColor(MUTED);pad(e,14,10);round(e,14,PANEL);return e;
    }
    void form(int type){
        LinearLayout l=col();pad(l,20,12);
        EditText name=input(type==0?"影片名称":"接口名称",true),url=input(type==0?"每行一条视频直链，可填多行":"http:// 或 https://",type!=0);
        if(type!=4){l.addView(name);gap(l,10);}l.addView(url);
        if(type==0)url.setMinLines(3);
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle(type==0?"添加视频":type==2?"添加 XML / JSON 接口":"导入 TVBox 网址")
                .setView(l).setNegativeButton("取消",null).setPositiveButton("添加",null).show();
        dialog.getButton(-1).setOnClickListener(v->{
            String n=name.getText().toString().trim(),s=url.getText().toString().trim();
            if(n.isEmpty()&&type!=4){name.setError("请填写名称");return;}
            if(type==2&&Sources.reserved(n)){name.setError("请换一个接口名称");return;}
            for(String line:s.split("\n"))if(!Catalog.web(line.trim())){url.setError("请填写有效的网址");return;}
            dialog.dismiss();
            if(type==4){importSites(s,null);return;}
            if(type==2){Map<String,String> m=Catalog.sources(this);m.put(n,Sources.resolveApi(s));saveSources(m);return;}
            Film f=new Film(n);int i=1;for(String line:s.split("\n"))f.add("正片","线路 "+i++,line.trim());addFilm(f);
        });
    }
    void addFilm(Film f){f.group="已添加";f.genre="我的视频";f.save(this,"local",false);play(f);}
    void saveSources(Map<String,String> sources){
        Film.prefs(this).edit().putString("sources",new JSONObject(sources).toString()).putBoolean("sources13",true).apply();loadSeed();
        source="全部来源";render(0);toast("已保存 "+sources.size()+" 个点播接口");
    }
    void importSites(String url,Uri uri){
        pool.execute(()->{
            try{
                Map<String,String> config=Catalog.importConfig(uri==null?Catalog.fetch(url):Catalog.text(getContentResolver().openInputStream(uri)));
                config.entrySet().removeIf(e->{
                    if(!e.getValue().equals("http://cj.ffzyapi.com/api.php/provide/vod/at/xml/"))return false;
                    return !Catalog.hasDirectItems(e.getKey(),e.getValue());
                });
                ui(()->{
                    Map<String,String> m=Catalog.sources(this);int before=m.size();
                    Sources.append(m,config);
                    if(m.size()>before)saveSources(m);
                    else toast(config.isEmpty()?"配置中没有可用的 XML / JSON 接口":"接口已存在");
                });
            }catch(Exception ex){ui(()->toast("无法读取 TVBox 配置"));}
        });
    }
    @Override protected void onActivityResult(int req,int result,Intent data){
        super.onActivityResult(req,result,data);
        if(result!=RESULT_OK||data==null||data.getData()==null)return;
        Uri uri=data.getData();
        if(req==3){importSites(null,uri);return;}
        try{
            getContentResolver().takePersistableUriPermission(uri,Intent.FLAG_GRANT_READ_URI_PERMISSION);
            String name=uri.getLastPathSegment();
            try(android.database.Cursor c=getContentResolver().query(uri,new String[]{OpenableColumns.DISPLAY_NAME},null,null,null)){
                if(c!=null&&c.moveToFirst())name=c.getString(0);
            }
            Film f=new Film(name==null?"本地视频":name);f.add("正片","本地",uri.toString());addFilm(f);
        }catch(Exception ex){toast("无法打开该文件");}
    }
}
