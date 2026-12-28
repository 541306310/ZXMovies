package cn.zx.movies;

import android.app.Instrumentation;
import android.os.SystemClock;
import java.io.*;
import java.net.*;
import java.util.*;
import java.util.concurrent.atomic.*;
import java.util.function.BooleanSupplier;
import java.util.regex.*;
import static java.nio.charset.StandardCharsets.UTF_8;

// Test-only SSDP responder and AVTransport renderer. No household TV is contacted.
final class CastCheck {
    private volatile String mode="STOPPED",time="00:00:03",uri="";
    private volatile int stops;
    private static void await(Instrumentation test,BooleanSupplier ok,String label){
        long end=SystemClock.elapsedRealtime()+8500;
        AtomicBoolean passed=new AtomicBoolean();
        do{
            test.runOnMainSync(()->passed.set(ok.getAsBoolean()));
            if(passed.get())return;
            SystemClock.sleep(60);
        }while(SystemClock.elapsedRealtime()<end);
        throw new AssertionError("Cast "+label);
    }

    private void respond(Socket s)throws Exception{
        s.setSoTimeout(3000);
        BufferedReader in=new BufferedReader(new InputStreamReader(s.getInputStream(),UTF_8));
        String line,action="";int length=0;
        while((line=in.readLine())!=null&&!line.isEmpty()){
            if(line.toLowerCase(Locale.ROOT).startsWith("soapaction:"))action=line.split("#")[1].replace("\"","");
            if(line.toLowerCase(Locale.ROOT).startsWith("content-length:"))length=Integer.parseInt(line.split(":")[1].trim());
        }
        String body="";
        if(action.isEmpty()){
            body="<root xmlns=\"urn:schemas-upnp-org:device-1-0\"><device><friendlyName>客厅电视</friendlyName>"+
                    "<serviceList><service><serviceType>"+Dlna.AV+"1</serviceType><controlURL>/remote</controlURL>"+
                    "</service></serviceList></device></root>";
        }else{
            // Fixture request metadata can include multi-byte titles. Read the complete XML envelope.
            StringBuilder xml=new StringBuilder();
            while(xml.length()<length){
                int b=in.read();if(b<0)break;xml.append((char)b);
                if(b=='>'&&xml.toString().endsWith("</s:Envelope>"))break;
            }
            switch(action){
                case "SetAVTransportURI":uri=value(xml,"CurrentURI");break;
                case "Play":mode="PLAYING";break;
                case "Pause":mode="PAUSED_PLAYBACK";break;
                case "Seek":time=value(xml,"Target");break;
                case "Stop":stops++;mode="STOPPED";break;
                case "GetTransportInfo":body="<CurrentTransportState>"+mode+"</CurrentTransportState>";break;
                case "GetPositionInfo":body="<RelTime>"+time+"</RelTime><TrackDuration>00:02:00</TrackDuration>";break;
                default:throw new IOException(action);
            }
            body="<s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\"><s:Body><u:"+action+
                    "Response xmlns:u=\""+Dlna.AV+"1\">"+body+"</u:"+action+"Response></s:Body></s:Envelope>";
        }
        byte[] bytes=body.getBytes(UTF_8);
        OutputStream out=s.getOutputStream();
        out.write(("HTTP/1.1 200 OK\r\nContent-Type: text/xml\r\nConnection: close\r\nContent-Length: "+bytes.length+"\r\n\r\n").getBytes(UTF_8));
        out.write(bytes);out.flush();
    }
    private static String value(StringBuilder xml,String tag)throws IOException{
        Matcher m=Pattern.compile("<"+tag+">(.*?)</"+tag+">").matcher(xml);
        if(!m.find())throw new IOException(tag);
        return m.group(1);
    }

    void run(Instrumentation test,PlayerActivity p)throws Exception{
        InetAddress loop=InetAddress.getByName("127.0.0.1");
        try(ServerSocket http=new ServerSocket(0,8,loop);DatagramSocket udp=new DatagramSocket(0,loop)){
            new Thread(()->{
                while(!http.isClosed())try(Socket s=http.accept()){respond(s);}catch(Exception ignored){}
            }).start();
            new Thread(()->{
                try{
                    DatagramPacket msg=new DatagramPacket(new byte[2048],2048);udp.receive(msg);
                    if(!new String(msg.getData(),0,msg.getLength(),UTF_8).contains("ST: "+Dlna.RENDERER))return;
                    byte[] ad=("HTTP/1.1 200 OK\r\nLocation: http://127.0.0.1:"+http.getLocalPort()+"/root.xml\r\n\r\n").getBytes(UTF_8);
                    udp.send(new DatagramPacket(ad,ad.length,msg.getSocketAddress()));
                }catch(Exception ignored){}
            }).start();
            AtomicReference<Dlna> found=new AtomicReference<>();
            Dlna.scan(null,loop,8,new InetSocketAddress(loop,udp.getLocalPort()),()->found.get()!=null,found::set);
            Dlna tv=found.get();
            if(tv==null||!"客厅电视".equals(tv.name))throw new AssertionError("SSDP");
            test.runOnMainSync(()->{
                p.castButton.performClick();
                if(!p.pickerDialog.isShowing())throw new AssertionError("picker");
                p.pickerDialog.dismiss();
                p.startCast(tv);
            });
            await(test,()->p.cast!=null&&p.player==null&&p.ready&&uri.endsWith("/two.m3u8")&&p.length==120000,"start");
            test.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK);
            await(test,()->!p.hasWindowFocus()&&!p.isFinishing()&&p.cast!=null,"confirm before exit");
            test.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK);
            await(test,()->p.hasWindowFocus()&&p.cast!=null,"cancel exit");
            test.runOnMainSync(()->p.playButton.performClick());
            await(test,()->p.paused&&mode.equals("PAUSED_PLAYBACK"),"pause");
            test.runOnMainSync(()->p.playButton.performClick());
            await(test,()->!p.paused&&mode.equals("PLAYING"),"resume");
            test.runOnMainSync(()->p.cast.control(true,44000,false));
            await(test,()->p.current==44000,"seek");
            test.runOnMainSync(()->{
                p.film.add(p.episode,"备用","https://example.org/movie.mp4?a=1&b=2");
                p.drawDetails();p.routeViews.get("备用").performClick();
            });
            await(test,()->p.ready&&uri.endsWith("movie.mp4?a=1&amp;b=2")&&p.current==44000,"switch stream");
            test.runOnMainSync(()->p.episode("第1集"));
            await(test,()->p.ready&&uri.endsWith("/one.m3u8"),"episode");
            test.runOnMainSync(()->{
                p.film.add(p.episode,"本机","asset:sd.mp4");p.manual("本机");
            });
            await(test,()->p.ready&&uri.startsWith("http://127.0.0.1:")&&uri.endsWith(".mp4"),"local file");
            HttpURLConnection file=(HttpURLConnection)new URL(uri).openConnection(Proxy.NO_PROXY);
            file.setRequestProperty("Range","bytes=16-47");file.setReadTimeout(2500);
            if(file.getResponseCode()!=206||file.getContentLength()!=32)throw new AssertionError("range");
            try(InputStream actual=file.getInputStream();InputStream ref=p.getAssets().open("sd.mp4")){
                ref.skip(16);
                for(int i=0;i<32;i++)if(actual.read()!=ref.read())throw new AssertionError("range bytes");
            }finally{file.disconnect();}
            test.runOnMainSync(p::returnToPhone);
            await(test,()->p.cast==null&&p.player!=null&&p.ready&&stops==4&&mode.equals("STOPPED"),"return");
            http.close();
            test.runOnMainSync(()->p.startCast(tv));
            await(test,()->p.cast==null&&p.player!=null&&p.ready,"unreachable TV recovery");
        }
    }
}
