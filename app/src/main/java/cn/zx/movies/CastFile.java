package cn.zx.movies;

import android.content.Context;
import android.content.res.AssetFileDescriptor;
import android.net.Uri;
import android.webkit.MimeTypeMap;
import java.io.*;
import java.net.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.regex.*;
import static java.nio.charset.StandardCharsets.US_ASCII;

// Serve exactly one selected file, only to the selected renderer, for this session.
final class CastFile implements Closeable {
    private final Context context;
    private final String source,path;
    private final ServerSocket server;
    private final Set<Socket> clients=ConcurrentHashMap.newKeySet();
    private final long length;
    final String url,mime;

    static String mime(String url){
        String ext=MimeTypeMap.getFileExtensionFromUrl(url).toLowerCase(Locale.ROOT);
        if(ext.equals("m3u8"))return "application/vnd.apple.mpegurl";
        if(ext.equals("mpd"))return "application/dash+xml";
        String type=MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext);
        return type!=null&&type.startsWith("video/")?type:"video/mp4";
    }

    CastFile(Context context,Dlna tv,String source)throws IOException{
        this.context=context.getApplicationContext();this.source=source;
        String type=source.startsWith("asset:")?"video/mp4":context.getContentResolver().getType(Uri.parse(source));
        mime=type!=null&&type.matches("video/[a-zA-Z0-9.+-]+")?type:"video/mp4";
        String ext=MimeTypeMap.getSingleton().getExtensionFromMimeType(mime);
        path="/"+UUID.randomUUID()+"."+(ext==null?"mp4":ext);
        try(AssetFileDescriptor file=open()){
            length=file.getLength();
            if(length<=0)throw new IOException("Unknown file size");
        }
        server=new ServerSocket(0,4,tv.local);
        url="http://"+tv.local.getHostAddress()+":"+server.getLocalPort()+path;
        new Thread(()->{
            while(!server.isClosed()){
                try{
                    Socket client=server.accept();
                    if(!client.getInetAddress().equals(tv.peer)||clients.size()>=4){client.close();continue;}
                    clients.add(client);
                    if(server.isClosed()){client.close();break;}
                    new Thread(()->send(client),"DLNA file").start();
                }catch(IOException e){close();break;}
            }
        },"DLNA listener").start();
    }

    private AssetFileDescriptor open()throws IOException{
        AssetFileDescriptor file=source.startsWith("asset:")?context.getAssets().openFd(source.substring(6)):
                context.getContentResolver().openAssetFileDescriptor(Uri.parse(source),"r");
        if(file==null)throw new IOException("Cannot open video");
        return file;
    }

    private void send(Socket socket){
        try(Socket client=socket){
            client.setSoTimeout(5000);
            BufferedInputStream input=new BufferedInputStream(client.getInputStream());
            StringBuilder request=new StringBuilder();
            while(request.length()<8192){
                int b=input.read();if(b<0)return;
                request.append((char)b);
                if(b==10&&request.length()>=4&&request.substring(request.length()-4).equals("\r\n\r\n"))break;
            }
            String[] lines=request.toString().split("\r\n");
            String[] first=lines[0].split(" ");
            if(first.length!=3||!first[1].equals(path)||!first[0].matches("HEAD|GET"))return;
            long start=0,end=length-1;
            boolean range=false;
            for(String line:lines){
                Matcher m=Pattern.compile("(?i)^Range:\\s*bytes=(\\d*)-(\\d*)\\s*$").matcher(line);
                if(!m.matches())continue;
                range=true;
                if(m.group(1).isEmpty())start=Math.max(0,length-Long.parseLong(m.group(2)));
                else{
                    start=Long.parseLong(m.group(1));
                    if(!m.group(2).isEmpty())end=Math.min(end,Long.parseLong(m.group(2)));
                }
            }
            OutputStream out=client.getOutputStream();
            if(start>end){
                out.write(("HTTP/1.1 416 Range Not Satisfiable\r\nContent-Range: bytes */"+length+"\r\n\r\n").getBytes(US_ASCII));return;
            }
            long left=end-start+1;
            String status=range?"206 Partial Content\r\nContent-Range: bytes "+start+"-"+end+"/"+length:"200 OK";
            out.write(("HTTP/1.1 "+status+"\r\nAccept-Ranges: bytes\r\nContent-Type: "+mime+
                    "\r\nContent-Length: "+left+"\r\ntransferMode.dlna.org: Streaming\r\nConnection: close\r\n\r\n").getBytes(US_ASCII));
            if(first[0].equals("HEAD"))return;
            try(AssetFileDescriptor file=open();InputStream video=file.createInputStream()){
                while(start>0){
                    long skipped=video.skip(start);if(skipped<=0)return;start-=skipped;
                }
                byte[] buffer=new byte[65536];
                while(left>0){
                    int count=video.read(buffer,0,(int)Math.min(left,buffer.length));
                    if(count<=0)break;
                    out.write(buffer,0,count);left-=count;
                }
            }
        }catch(IOException|RuntimeException ignored){}
        finally{clients.remove(socket);}
    }

    public void close(){
        try{server.close();}catch(IOException ignored){}
        for(Socket s:clients)try{s.close();}catch(IOException ignored){}
    }
}
