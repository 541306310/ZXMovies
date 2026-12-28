package cn.zx.movies;

import java.util.*;
import java.util.regex.*;

final class TitleSearch {
    private static final String NUM="零一二三四五六七八九";
    private static final Pattern SEASON=Pattern.compile("第([零〇一二三四五六七八九十两0-9]{1,3})季");
    private static final Pattern PUNCT=Pattern.compile("[\\p{P}\\p{Z}\\s\\p{Cf}]+");
    private static final Pattern SPACE=Pattern.compile("[\\s\\p{Z}\\p{Cf}]+");
    private static int seasonNumber(String num){
        if(num.matches("[0-9]+"))return Integer.parseInt(num);
        num=num.replace('两','二').replace('〇','零');
        if(num.length()==1&&num.charAt(0)!='十')return NUM.indexOf(num);
        if(!num.matches("[一二三四五六七八九]?十[一二三四五六七八九]?"))return -1;
        int tens=num.startsWith("十")?1:NUM.indexOf(num.charAt(0));
        return tens*10+(num.endsWith("十")?0:NUM.indexOf(num.charAt(num.length()-1)));
    }
    static String normalize(String raw){
        String key=PUNCT.matcher(raw.toLowerCase(Locale.ROOT)).replaceAll("");
        Matcher m=SEASON.matcher(key);
        if(!m.find())return key;
        int number=seasonNumber(m.group(1));
        if(number<=0)return key;
        return key.substring(0,m.start())+"第"+number+"季"+key.substring(m.end());
    }
    static boolean contains(String title,String key){
        String name=normalize(title);
        if(name.contains(key))return true;
        Matcher m=SEASON.matcher(key);
        if(!m.find()||m.start()<2)return false;
        String shortName=key.substring(0,m.start())+m.group(1)+key.substring(m.end());
        return name.equals(shortName);
    }
    static String query(String title){
        String full=title.replace("《","").replace("》","").trim();
        String compact=SPACE.matcher(full).replaceAll("");
        Matcher m=SEASON.matcher(compact);
        if(m.find()&&m.start()>=2)return compact.substring(0,m.start());
        if(compact.matches(".*[\\u3400-\\u9fff].*")){
            String[] parts=compact.split("[·・：:！!，,（）()]+");
            if(parts.length>0&&parts[0].length()>=2)return parts[0];
            return compact;
        }
        return full;
    }
}
