package it.gesy.herobrine;
import static it.gesy.herobrine.ImpostorGear.*;
import it.gesy.herobrine.WandererWork.Tool;
import java.util.*;
public class GearChecks {
    static void check(boolean b){if(!b)throw new AssertionError();}
    public static void main(String[] args) {
        check(key("AleCafone").equals(key("ALECAFONE")));
        check(!key("AleCafone").equals(key("giadina88")));
        try {key("../x");throw new AssertionError();}catch(IllegalArgumentException ok){}
        var slots=toolSlots(4,36,i->switch(i){
            case 2,4->Tool.PICKAXE;
            case 6->Tool.AXE;
            case 35->Tool.SHOVEL;
            default->Tool.HAND;
        });
        check(slots.get(Tool.PICKAXE)==4 && slots.get(Tool.AXE)==6 && slots.get(Tool.SHOVEL)==35);
        check(!slots.containsKey(Tool.HOE) && !slots.containsKey(Tool.HAND));
        for(var t:List.of(Tool.HOE,Tool.SHOVEL,Tool.PICKAXE,Tool.AXE)) check(Tool.item("DIAMOND_"+t)==t);
        check(Tool.item("DIAMOND_SWORD")==Tool.HAND);
        check(WandererWork.rank(Tool.AXE,false,true,3,-1)<WandererWork.rank(Tool.SHOVEL,false,false,2,1));
        var rng=new Random(14);
        var pool=Map.of("Me","self","OtherMe","self","A","a","A2","a","B","b","C","c","D","d");
        var rotation=new SkinRotation();
        var last=new HashMap<String,String>();
        var penultimate=new HashMap<String,String>();
        int returns=0;
        var frequencies=new HashMap<String,Integer>();
        for(int i=0;i<20000;i++){
            String target=i%2==0?"me":"friend";
            String name=rotation.draw(pool,target,rng);
            String hash=pool.get(name);
            check(!hash.equals(last.get(target)));
            if(target.equals("me")){
                check(!hash.equals("self"));
                frequencies.merge(hash,1,Integer::sum);
            }
            if(hash.equals(penultimate.get(target))) returns++;
            rotation.commit(target.toUpperCase(Locale.ROOT),hash);
            penultimate.put(target,last.put(target,hash));
        }
        check(returns>0 && frequencies.size()==4);
        for(int count:frequencies.values()) check(count>2200 && count<2800);
        check(rotation.draw(Map.of("Me","self"),"ME",rng)==null);
        rotation.commit("ME","a");
        check(rotation.draw(Map.of("A","a"),"ME",rng).equals("A"));
        System.out.println("PASS: 20000 draws, two targets, ABA returns="+returns+", first target="+frequencies);
        for(var act:Impostor.Act.values()) for(int i=0;i<400;i++)
            check(digging(act,i)==(act==Impostor.Act.WANDERER && i>=100 && i<200));
        System.out.println("PASS: gear keys, held tool priority, storage slot, no pickaxe, four timelines");
    }
}
