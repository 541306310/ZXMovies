package cn.zx.movies;

import android.content.Context;
import android.net.*;
import android.net.wifi.WifiManager;
import android.os.SystemClock;
import android.util.Xml;
import org.xmlpull.v1.XmlPullParser;
import java.io.*;
import java.net.*;
import java.net.Proxy;
import java.nio.ByteBuffer;
import java.util.*;
import java.util.function.*;
import java.util.regex.*;
import static java.nio.charset.StandardCharsets.UTF_8;

// SSDP discovery runs only while the picker is open. Control requests stay on the same LAN.
final class Dlna {
    static final String AV="urn:schemas-upnp-org:service:AVTransport:";
    static final String RENDERER="urn:schemas-upnp-org:device:MediaRenderer:1";
    static final Pattern LOCATION=Pattern.compile("(?im)^location:[ \\t]*(\\S+)[ \\t]*$");
    final Network network;
    final InetAddress local,peer;
    final String name,service;
    final URL control;

    private Dlna(Network network,InetAddress local,InetAddress peer,String name,String service,URL control){
        this.network=network;this.local=local;this.peer=peer;
        this.name=name;this.service=service;this.control=control;
    }

    static void discover(Context context,BooleanSupplier cancelled,Consumer<Dlna> found)throws Exception{
        ConnectivityManager cm=context.getSystemService(ConnectivityManager.class);
        WifiManager wifi=context.getApplicationContext().getSystemService(WifiManager.class);
        WifiManager.MulticastLock lock=wifi==null?null:wifi.createMulticastLock("zx:cast");
        try{
            if(lock!=null)lock.acquire();
            for(Network n:cm.getAllNetworks()){
                NetworkCapabilities caps=cm.getNetworkCapabilities(n);
                if(caps==null||(!caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                        &&!caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)))continue;
                LinkProperties link=cm.getLinkProperties(n);
                if(link==null)continue;
                for(LinkAddress a:link.getLinkAddresses()){
                    if(cancelled.getAsBoolean())return;
                    if(!(a.getAddress() instanceof Inet4Address))continue;
                    scan(n,a.getAddress(),a.getPrefixLength(),new InetSocketAddress("239.255.255.250",1900),cancelled,found);
                }
            }
        }finally{if(lock!=null&&lock.isHeld())lock.release();}
    }

    static void scan(Network n,InetAddress local,int prefix,InetSocketAddress group,
                     BooleanSupplier cancelled,Consumer<Dlna> found)throws Exception{
        Set<String> seen=new HashSet<>();
        try(MulticastSocket socket=new MulticastSocket(null)){
            if(n!=null)n.bindSocket(socket);
            socket.bind(new InetSocketAddress(local,0));
            socket.setNetworkInterface(NetworkInterface.getByInetAddress(local));
            socket.setTimeToLive(2);socket.setSoTimeout(300);
            long until=SystemClock.elapsedRealtime()+4200;
            byte[] data=new byte[8192];
            int sent=0;
            while(!cancelled.getAsBoolean()&&SystemClock.elapsedRealtime()<until&&seen.size()<32){
                if(sent==0||sent==1&&until-SystemClock.elapsedRealtime()<2500){
                    String target=sent++==0?RENDERER:AV+"1";
                    byte[] msg=("M-SEARCH * HTTP/1.1\r\nHOST: 239.255.255.250:1900\r\n"+
                            "MAN: \"ssdp:discover\"\r\nMX: 1\r\nST: "+target+"\r\n\r\n").getBytes(UTF_8);
                    socket.send(new DatagramPacket(msg,msg.length,group));
                }
                DatagramPacket packet=new DatagramPacket(data,data.length);
                try{socket.receive(packet);}catch(SocketTimeoutException timeout){continue;}
                InetAddress sender=packet.getAddress();
                int mask=prefix==0?0:-1<<(32-prefix);
                if(!(sender instanceof Inet4Address)||((ByteBuffer.wrap(sender.getAddress()).getInt()
                        ^ByteBuffer.wrap(local.getAddress()).getInt())&mask)!=0)continue;
                Matcher match=LOCATION.matcher(new String(data,0,packet.getLength(),UTF_8));
                if(!match.find()||!seen.add(match.group(1)))continue;
                try{
                    Dlna tv=describe(n,local,sender,new URL(match.group(1)));
                    if(tv!=null&&!cancelled.getAsBoolean())found.accept(tv);
                }catch(Exception ignored){} // An unrelated or offline responder must not hide other devices.
            }
        }
    }

    static HttpURLConnection open(Network n,InetAddress peer,URL url)throws IOException{
        if(!"http".equals(url.getProtocol())||url.getUserInfo()!=null
                ||!peer.getHostAddress().equals(url.getHost()))throw new IOException("Invalid device address");
        HttpURLConnection conn=(HttpURLConnection)(n==null?url.openConnection(Proxy.NO_PROXY):n.openConnection(url,Proxy.NO_PROXY));
        conn.setInstanceFollowRedirects(false);conn.setConnectTimeout(2000);conn.setReadTimeout(3000);
        return conn;
    }

    static XmlPullParser response(HttpURLConnection conn)throws Exception{
        if(conn.getResponseCode()/100!=2)throw new IOException("DLNA "+conn.getResponseCode());
        ByteArrayOutputStream bytes=new ByteArrayOutputStream();
        try(InputStream in=conn.getInputStream()){
            byte[] buf=new byte[4096];int count;
            while((count=in.read(buf))!=-1){
                if(bytes.size()+count>262144)throw new IOException("Oversize XML");
                bytes.write(buf,0,count);
            }
        }
        XmlPullParser xml=Xml.newPullParser();
        xml.setFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL,false);
        xml.setInput(new ByteArrayInputStream(bytes.toByteArray()),null);
        return xml;
    }

    static Dlna describe(Network n,InetAddress local,InetAddress sender,URL url)throws Exception{
        HttpURLConnection conn=open(n,sender,url);
        try{
            XmlPullParser x=response(conn);
            String name="",service="",path="",type="",endpoint="";
            URL base=url;
            for(int event=x.next();event!=XmlPullParser.END_DOCUMENT;event=x.next()){
                if(event==XmlPullParser.START_TAG){
                    switch(x.getName()){
                        case "URLBase":base=new URL(url,x.nextText().trim());break;
                        case "friendlyName":if(name.isEmpty())name=x.nextText().trim();break;
                        case "service":type=endpoint="";break;
                        case "serviceType":type=x.nextText().trim();break;
                        case "controlURL":endpoint=x.nextText().trim();break;
                    }
                }else if(event==XmlPullParser.END_TAG&&"service".equals(x.getName())
                        &&type.matches(AV+"[0-9]+")&&!endpoint.isEmpty()){
                    service=type;path=endpoint;
                }
            }
            if(path.isEmpty())return null;
            URL control=new URL(base,path);
            if(!sender.getHostAddress().equals(control.getHost())||!"http".equals(control.getProtocol()))return null;
            return new Dlna(n,local,sender,name.isEmpty()?"DLNA 电视":name,service,control);
        }finally{conn.disconnect();}
    }

    static String escape(String s){
        return s.replace("&","&amp;").replace("<","&lt;").replace(">","&gt;")
                .replace("\"","&quot;").replace("'","&apos;");
    }
    Map<String,String> call(String action,String args)throws Exception{
        String xml="<?xml version=\"1.0\" encoding=\"utf-8\"?>"+
                "<s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\" "+
                "s:encodingStyle=\"http://schemas.xmlsoap.org/soap/encoding/\"><s:Body>"+
                "<u:"+action+" xmlns:u=\""+service+"\"><InstanceID>0</InstanceID>"+args+
                "</u:"+action+"></s:Body></s:Envelope>";
        HttpURLConnection conn=open(network,peer,control);
        try{
            conn.setRequestMethod("POST");conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type","text/xml; charset=\"utf-8\"");
            conn.setRequestProperty("SOAPAction","\""+service+"#"+action+"\"");
            byte[] body=xml.getBytes(UTF_8);
            conn.setFixedLengthStreamingMode(body.length);
            try(OutputStream out=conn.getOutputStream()){out.write(body);}
            XmlPullParser x=response(conn);
            Map<String,String> values=new HashMap<>();
            boolean ok=false;
            for(int event=x.next();event!=XmlPullParser.END_DOCUMENT;event=x.next()){
                if(event!=XmlPullParser.START_TAG)continue;
                String key=x.getName();
                if(key.equals(action+"Response"))ok=true;
                if(key.equals("CurrentTransportState")||key.equals("RelTime")||key.equals("TrackDuration")
                        ||key.equals("CurrentTransportStatus"))values.put(key,x.nextText().trim());
            }
            if(!ok)throw new IOException("Unexpected SOAP response");
            return values;
        }finally{conn.disconnect();}
    }

    void setMedia(String url,String title,String mime)throws Exception{
        String meta="<DIDL-Lite xmlns=\"urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/\" "+
                "xmlns:dc=\"http://purl.org/dc/elements/1.1/\" xmlns:upnp=\"urn:schemas-upnp-org:metadata-1-0/upnp/\">"+
                "<item id=\"0\" parentID=\"-1\" restricted=\"1\"><dc:title>"+escape(title)+"</dc:title>"+
                "<upnp:class>object.item.videoItem</upnp:class><res protocolInfo=\"http-get:*:"+escape(mime)+":*\">"+
                escape(url)+"</res></item></DIDL-Lite>";
        String uri="<CurrentURI>"+escape(url)+"</CurrentURI>";
        try{call("SetAVTransportURI",uri+"<CurrentURIMetaData>"+escape(meta)+"</CurrentURIMetaData>");}
        catch(IOException e){call("SetAVTransportURI",uri+"<CurrentURIMetaData/>");}
    }
    void play()throws Exception{call("Play","<Speed>1</Speed>");}
    void stop(){try{call("Stop","");}catch(Exception ignored){}}
    void seek(long ms)throws Exception{
        long s=ms/1000;
        String time=String.format(Locale.ROOT,"%02d:%02d:%02d",s/3600,s/60%60,s%60);
        call("Seek","<Unit>REL_TIME</Unit><Target>"+time+"</Target>");
    }
    static long millis(String time){
        if(time==null||!time.matches("\\d{1,4}:\\d\\d:\\d\\d(\\.\\d+)?"))return -1;
        String[] parts=time.split("[:.]");
        return (Long.parseLong(parts[0])*3600+Long.parseLong(parts[1])*60+Long.parseLong(parts[2]))*1000;
    }
}
