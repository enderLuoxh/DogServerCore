import cn.dogserver.stock.Chart;
import java.util.*;
import java.nio.file.*;
import java.awt.image.BufferedImage;
import javax.imageio.ImageIO;

public final class ChartTest {
    static int checks;static void ok(boolean value){checks++;if(!value)throw new AssertionError("chart check "+checks);}
    public static void main(String[] args)throws Exception{
        ok(Chart.color(1).equals("§c"));ok(Chart.color(-1).equals("§a"));ok(Chart.color(0).equals("§7"));
        ok(Chart.percent(1100,1000).equals("+10.00%"));ok(Chart.percent(900,1000).equals("-10.00%"));
        for(List<Long> h:List.<List<Long>>of(List.of(),List.of(1000L),Collections.nCopies(96,1000L),List.of(1000L,1200L,900L,1100L))){
            List<Long> before=List.copyOf(h);Chart.Image image=Chart.draw("TEST",h,1000,1000,600000,96);ok(image.pixels().length==16384);ok(h.equals(before));
            for(Chart.Point p:Chart.points(h,0,0,8,3,9))ok(p.x()>=0&&p.x()<=8&&p.y()>=0&&p.y()<=3);
        }
        Random random=new Random(7);for(int j=0;j<1000;j++){List<Long> values=new ArrayList<>();for(int i=0;i<96;i++)values.add(100L+random.nextInt(10000));for(Chart.Point point:Chart.points(values,5,39,116,51,120))ok(point.x()>=5&&point.x()<=121&&point.y()>=39&&point.y()<=90);}
        List<Long> prices=List.of(1000L,1010L,1030L,1020L,1025L,1040L,1060L,1050L,1030L,1020L,1040L,1050L,1070L,1065L,1055L,1080L,1100L,1070L,1080L,1120L,1100L,1090L,1130L,1140L);
        Chart.Image sample=Chart.draw("DEMO",prices,1140,1000,600000,96);ok(Arrays.stream(sample.pixels()).anyMatch(v->v==Chart.UP));ok(Arrays.stream(sample.pixels()).anyMatch(v->v==Chart.DOWN));
        Path output=Path.of(args.length==0?"build/chart-preview.png":args[0]);Files.createDirectories(output.getParent());BufferedImage image=new BufferedImage(512,512,BufferedImage.TYPE_INT_RGB);
        for(int y=0;y<512;y++)for(int x=0;x<512;x++)image.setRGB(x,y,sample.pixels()[(y/4)*128+x/4]);ImageIO.write(image,"PNG",output.toFile());
        System.out.println("CHART_TEST_PASS checks="+checks+" preview="+output);
    }
}
