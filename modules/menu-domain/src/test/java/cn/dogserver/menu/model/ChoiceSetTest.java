package cn.dogserver.menu.model;
import java.util.*;
public final class ChoiceSetTest {
    public static void main(String[] args) {
        int checks = 0;
        Random random = new Random(1842);
        for (int sample = 0; sample < 500; sample++) {
            List<ChoiceSet.Entry<Object>> entries = new ArrayList<>();
            for (int n = random.nextInt(40); n > 0; n--) entries.add(new ChoiceSet.Entry<>(random.nextInt(24)-6,new Object()));
            ChoiceSet<Object> choices = new ChoiceSet<>(entries);
            for (int key=-8;key<24;key++) {
                Object expected = null;
                for (var entry:entries) if(entry.key()==key){expected=entry.value();break;}
                if(choices.byKey(key)!=expected)throw new AssertionError("duplicate/key identity");checks++;
            }
            for(int i=-2;i<=entries.size()+1;i++){
                Object expected=i>=0&&i<entries.size()?entries.get(i).value():null;
                if(choices.byIndex(i)!=expected)throw new AssertionError("position identity");checks++;
            }
            List<Object> snapshot=choices.values();snapshot.clear();
            if(choices.values().size()!=entries.size())throw new AssertionError("copy ownership");checks++;
        }
        List<String> primary=new ArrayList<>(List.of("left")),secondary=new ArrayList<>(List.of("right"));
        for(boolean right:List.of(false,true))for(boolean left:List.of(false,true)){
            List<String> selected=ChoiceSet.actions(right,left,primary,secondary);
            if(right?selected!=secondary:left?selected!=primary:!selected.isEmpty())throw new AssertionError("click precedence");checks++;
        }
        if(ChoiceSet.actions(false,true,primary,secondary)!=primary)throw new AssertionError("live list identity");checks++;
        System.out.println("MENU_SELECTION_PASS checks="+checks+" random_samples=500");
    }
}
