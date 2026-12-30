package dev.minecome.gameplay;

import java.util.ArrayList;
import java.util.List;

/** Isolated checks of the observed fire clock, with no game classes. */
public final class GameplayIgnitionTests {
    private static final String ARROW="a1".repeat(16);
    private static int checks;
    private static void check(boolean observed,String reason){
        if(!observed)throw new AssertionError(reason);
        checks++;
    }
    private static List<Integer> observe(GameplayIgnition fire,int start){
        var due=new ArrayList<Integer>();
        for(int actual=start;actual>0;actual--){
            if(!fire.current(actual))throw new AssertionError("Unexpected counter "+actual);
            if(fire.due(actual))due.add(actual);
            if(fire.observed(actual-1)!=(actual>1))throw new AssertionError("Incorrect expiry at "+actual);
        }
        return due;
    }
    public static int run(){
        checks=0;
        var first=GameplayIgnition.sword(61,1,0,80);
        var refused=GameplayIgnition.sword(8,1,0,80);
        refused.confirmSword(7);
        check(refused.pendingSword(8)&&observe(refused,80).isEmpty(),"Rejected side hit cannot start a burn");
        first.confirmSword(61);
        check(first.source().equals("s61")&&observe(first,80).equals(List.of(60,40,20)),"Fire Aspect I");
        var second=GameplayIgnition.sword(42,2,52,160);
        second.confirmSword(42);
        check(second.source().equals("s42")&&observe(second,160).equals(List.of(140,120,100,80,60,40,20)),"Fire Aspect II");
        check(GameplayIgnition.sword(0,1,0,80)==null&&GameplayIgnition.sword(10_000_001,1,0,80)==null&&GameplayIgnition.sword(1,0,0,80)==null&&
                GameplayIgnition.sword(1,3,0,240)==null,"Only known Fire Aspect levels from live hit sequences");
        check(GameplayIgnition.sword(1,2,0,80)==null&&GameplayIgnition.sword(1,1,0,160)==null,
                "An unrelated duration cannot become an attributed strike");
        check(GameplayIgnition.sword(1,1,80,80)==null&&GameplayIgnition.sword(1,1,123,123)==null&&
                GameplayIgnition.arrow(ARROW,100,100)==null,"Reapplication needs a real extension");
        check(GameplayIgnition.arrow(ARROW,0,80)==null&&GameplayIgnition.arrow(null,0,100)==null&&
                GameplayIgnition.arrow(ARROW.toUpperCase(java.util.Locale.ROOT),0,100)==null,"Only a tracked arrow and matching duration");
        var pending=GameplayIgnition.arrow(ARROW,0,100);
        pending.confirm("b".repeat(32));
        check(pending.pending(ARROW)&&observe(pending,100).isEmpty(),"A different projectile cannot confirm this one");
        var flame=GameplayIgnition.arrow(ARROW,49,100);
        check(flame.source().equals("a"+ARROW)&&!flame.due(100)&&flame.observed(99),"No separate grant at ignition");
        flame.confirm(ARROW);
        check(!flame.pending(ARROW)&&observe(flame,99).equals(List.of(80,60,40,20)),"Confirmed bow Flame");
        var late=GameplayIgnition.arrow(ARROW,0,100);
        for(int next=99;next>=79;next--)late.observed(next);
        late.confirm(ARROW);
        check(!late.due(80)&&observe(late,79).equals(List.of(60,40,20)),"Late confirmation cannot replay missed damage");
        check(!GameplayIgnition.sword(2,1,0,80).observed(0),"Water extinguishes the existing grant");
        check(!GameplayIgnition.sword(2,1,0,80).observed(76),"Fire immunity interrupts the clock");
        check(!GameplayIgnition.sword(2,1,0,80).observed(160),"An unrelated increase does not extend the original grant");
        return checks;
    }
    public static void main(String[] args){
        System.out.println("GameplayIgnitionTests: "+run()+" checks passed");
    }
}
