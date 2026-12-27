package dev.minecome.hud;

import net.minecraft.sound.SoundCategory;

/** No launch, audio device or game resources required. */
public final class GameplayAudioTests {
    private static void check(boolean value,String message){if(!value)throw new AssertionError(message);}
    public static void main(String[] args){
        check(GameplayAudio.allow(null),"Other Minecraft runs must bypass sound filtering");
        for(var category:SoundCategory.values()){
            boolean expected=category!=SoundCategory.MUSIC&&category!=SoundCategory.RECORDS;
            check(GameplayAudio.effect(category,"block.gravel.step")==expected,"Channel "+category);
            check(!GameplayAudio.effect(category,"music.game"),"Music remapped to "+category);
            check(!GameplayAudio.effect(category,"music_disc.cat"),"Record remapped to "+category);
        }
        check(!GameplayAudio.crossedStep(0,.1f),"Spawn");
        check(!GameplayAudio.crossedStep(.9f,1f),"Strict threshold");
        check(GameplayAudio.crossedStep(1f,1.1f),"First footfall");
        check(!GameplayAudio.crossedStep(1.1f,1.1f),"Repeated updates in the same tick");
        check(GameplayAudio.crossedStep(1.99f,2.07f),"Second footfall");
        check(!GameplayAudio.crossedStep(12,0),"Respawn reset");
        check(!GameplayAudio.crossedStep(1.9f,7.3f),"Large discontinuity");
        check(!GameplayAudio.crossedStep(Float.NaN,7.3f),"Invalid distance");
        var footfall=new GameplayAudio.Footfall();
        check(!footfall.consume(20,true,false),"Short downhill gap");
        for(int i=0;i<10;i++)check(!footfall.consume(20,false,false),"No sound in air");
        check(footfall.consume(22,false,true)&&!footfall.consume(22,false,true),"One sound on contact");
        check(!footfall.consume(30,true,false)&&!footfall.consume(34,false,true),"Long falls never replay a walking sound");
        footfall.consume(60,true,false);footfall.clear();
        check(!footfall.consume(61,false,true),"Inventory or flight clears a pending sound");
        for(int ticks:new int[]{20,40,80}){
            int steps=0;
            for(int i=0;i<ticks;i++){
                if(GameplayAudio.crossedStep(6.1f*i/ticks,6.1f*(i+1)/ticks))steps++;
            }
            check(steps==6,"Distance-based footfalls at "+ticks+" updates");
        }
        System.out.println("PASS gameplay effects categories, ordinary client bypass and terrain step distance");
    }
}
