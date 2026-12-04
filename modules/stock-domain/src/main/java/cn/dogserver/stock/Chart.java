package cn.dogserver.stock;

import java.util.*;

/** Fixed-cost, resource-pack-free 128px chart. No AWT fonts or network requests. */
public final class Chart {
    public static final int WIDTH=128,HEIGHT=128,BG=0x101820,GRID=0x263845,TEXT=0xc7d4dc,
        UP=0xf45b69,DOWN=0x39c98a,FLAT=0x9aaab5,LABEL=0xe5b75b;
    public record Image(int[] pixels,long low,long high,int points){}
    public record Point(int x,int y,int direction,long price){}
    private Chart(){}
    public static String color(long change){return change>0?"§c":change<0?"§a":"§7";}
    public static String percent(long value,long base){return base<=0?"--":String.format(Locale.ROOT,"%+.2f%%",100.0*(value-base)/base);}
    public static List<Long> tail(List<Long> history,int limit){if(history==null||history.isEmpty())return List.of();return List.copyOf(history.subList(Math.max(0,history.size()-Math.max(1,limit)),history.size()));}
    public static List<Point> points(List<Long> prices,int left,int top,int width,int height,int max){
        if(prices.isEmpty()||max<1)return List.of();int count=Math.min(max,prices.size());long low=prices.stream().mapToLong(Long::longValue).min().orElse(0),high=prices.stream().mapToLong(Long::longValue).max().orElse(0);
        long pad=Math.max(1,(high-low)/10);low=Math.max(0,low-pad);high+=pad;List<Point> out=new ArrayList<>();long previous=prices.getFirst();
        for(int i=0;i<count;i++){int index=count==1?prices.size()-1:(int)Math.round(i*(prices.size()-1.0)/(count-1));long price=prices.get(index);int x=count==1?left+width/2:left+(int)Math.round(i*(double)width/(count-1));int y=top+height-(int)Math.round((price-low)*(double)height/Math.max(1,high-low));out.add(new Point(x,y,Long.compare(price,previous),price));previous=price;}
        return List.copyOf(out);
    }
    public static Image draw(String ticker,List<Long> history,long current,long dayOpen,long periodMillis,int limit){
        List<Long> h=tail(history,limit);int[] pixels=new int[WIDTH*HEIGHT];Arrays.fill(pixels,BG);Canvas c=new Canvas(pixels);
        c.text(4,3,ticker.toUpperCase(Locale.ROOT),TEXT);c.text(4,13,money(current),current>dayOpen?UP:current<dayOpen?DOWN:FLAT);
        c.text(67,13,percent(current,dayOpen),current>dayOpen?UP:current<dayOpen?DOWN:FLAT);
        if(h.isEmpty()){c.text(18,60,"NO DATA",FLAT);return new Image(pixels,0,0,0);}
        long low=h.stream().mapToLong(Long::longValue).min().orElse(0),high=h.stream().mapToLong(Long::longValue).max().orElse(0);
        c.text(4,26,"H "+money(high),TEXT);c.text(4,99,"L "+money(low),TEXT);
        for(int y=38;y<=92;y+=18)c.line(4,y,123,y,GRID);for(int x=4;x<=123;x+=17)c.line(x,37,x,92,GRID);
        List<Point> ps=points(h,5,39,116,51,120);Point before=null;
        for(Point point:ps){int ink=point.direction>0?UP:point.direction<0?DOWN:FLAT;
            if(before!=null){c.line(before.x,before.y,point.x,point.y,ink);c.line(before.x,before.y+1,point.x,point.y+1,ink);}before=point;
        }
        if(before!=null)c.box(before.x-1,before.y-1,3,3,LABEL);
        c.text(4,112,"OLD",FLAT);c.text(83,112,"NOW",FLAT);
        String span=ps.size()<2?"NEW":String.format(Locale.ROOT,"%.1fH",(h.size()-1)*periodMillis/3600000.0);
        c.text(46,112,span,TEXT);
        return new Image(pixels,low,high,h.size());
    }
    public static String money(long cents){return String.format(Locale.ROOT,"%.2f",cents/100.0);}
    /** Built-in bitmap font, so Linux without installed CJK fonts is supported too. */
    private static final Map<Character,String[]> FONT=font();
    private static Map<Character,String[]> font(){
        Map<Character,String[]> m=new HashMap<>();String chars="0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ.+-%/: ";
        String[] bits={"111,101,101,101,111","010,110,010,010,111","111,001,111,100,111","111,001,111,001,111","101,101,111,001,001","111,100,111,001,111","111,100,111,101,111","111,001,010,010,010","111,101,111,101,111","111,101,111,001,111",
            "010,101,111,101,101","110,101,110,101,110","111,100,100,100,111","110,101,101,101,110","111,100,110,100,111","111,100,110,100,100","111,100,101,101,111","101,101,111,101,101","111,010,010,010,111","001,001,001,101,111","101,101,110,101,101","100,100,100,100,111","101,111,111,101,101","101,111,111,111,101","111,101,101,101,111","111,101,111,100,100","111,101,101,111,001","110,101,110,101,101","111,100,111,001,111","111,010,010,010,010","101,101,101,101,111","101,101,101,101,010","101,101,111,111,101","101,101,010,101,101","101,101,010,010,010","111,001,010,100,111",
            "000,000,000,000,010","000,010,111,010,000","000,000,111,000,000","101,001,010,100,101","001,001,010,100,100","000,010,000,010,000","000,000,000,000,000"};
        for(int i=0;i<chars.length();i++)m.put(chars.charAt(i),bits[i].split(","));return Map.copyOf(m);
    }
    private static final class Canvas {
        final int[] data;Canvas(int[] d){data=d;}
        void dot(int x,int y,int rgb){if(x>=0&&x<128&&y>=0&&y<128)data[y*128+x]=rgb;}
        void box(int x,int y,int w,int h,int rgb){for(int a=x;a<x+w;a++)for(int b=y;b<y+h;b++)dot(a,b,rgb);}
        void line(int x,int y,int endX,int endY,int rgb){int dx=Math.abs(endX-x),dy=-Math.abs(endY-y),sx=x<endX?1:-1,sy=y<endY?1:-1,error=dx+dy;while(true){dot(x,y,rgb);if(x==endX&&y==endY)break;int e=2*error;if(e>=dy){error+=dy;x+=sx;}if(e<=dx){error+=dx;y+=sy;}}}
        void text(int x,int y,String text,int rgb){for(char letter:text.toCharArray()){String[] rows=FONT.getOrDefault(letter,FONT.get(' '));for(int r=0;r<5;r++)for(int col=0;col<3;col++)if(rows[r].charAt(col)=='1')dot(x+col,y+r,rgb);x+=4;}}
    }
}
