package dev.minecome.gameplay;

import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.UUID;

/** Ownership/resume tests. The actual create/reload cycle is checked in the gameplay fixture. */
public final class GameplayWorldTests {
    private static int checks;
    private interface Action{void run()throws Exception;}
    private static void check(boolean value,String message){checks++;if(!value)throw new AssertionError(message);}
    private static void reject(Action action,String message)throws Exception{
        try{action.run();throw new AssertionError(message);}catch(IOException|IllegalArgumentException expected){checks++;}
    }
    private static void shutdownQueue(){
        // The failing path runs thenRunAsync on an already completed
        // future. The retry is available immediately in the same FIFO.
        var queue=new java.util.ArrayDeque<Runnable>();
        var saved=new java.util.ArrayList<String>();
        var future=java.util.concurrent.CompletableFuture.completedFuture(null);
        boolean[] referenced={true};
        Runnable task=new Runnable(){
            @Override public void run(){
                if(referenced[0])future.thenRunAsync(this,queue::add);
                else saved.add("held");
            }
        };
        var empty=new GameplaySaveBatch(queue.size());
        queue.add(task);queue.add(()->saved.add("ready"));
        check(!empty.allowPoll(),"Work submitted after an empty snapshot waits for its turn");
        for(int turn=0;turn<8;turn++){
            var pass=new GameplaySaveBatch(queue.size());
            int calls=0;
            while(pass.allowPoll()){
                check(++calls<=2,"Immediate retries cannot starve the outer server pump");
                queue.remove().run();
            }
            check(!pass.allowPoll()&&queue.size()==1,"Still referenced task stays on the original queue");
            check(saved.equals(java.util.List.of("ready")),"No premature or duplicate writes");
        }
        referenced[0]=false;
        var last=new GameplaySaveBatch(queue.size());
        while(last.allowPoll())queue.remove().run();
        check(queue.isEmpty()&&saved.equals(java.util.List.of("ready","held")),"Both chunks saved after reference release");
    }
    public static void main(String[] args)throws Exception{
        shutdownQueue();
        var profile=new java.util.Properties();profile.setProperty("minecome.gameplay","true");
        var sword=new java.util.Properties();
        for(String key:java.util.List.of("gameplay","gameplayCombat","gameplayCombatCheck","gameplayWorldBlocks"))
            sword.setProperty("minecome."+key,"true");
        for(String mode:java.util.List.of("plain","edge","fire")){
            sword.setProperty("minecome.gameplaySweepCheck",mode);
            GameplayMode.requireExclusive(sword);
            for(String key:java.util.List.of("gameplayStandalone","gameplayFixture","playLaunch","gameplayScriptedWorld",
                    "gameplayProjectileCheck","gameplayRiptideCheck","gameplayIncomingCombatCheck")){
                sword.setProperty("minecome."+key,"true");
                reject(()->GameplayMode.requireExclusive(sword),"Mixed sword check with "+key);
                sword.remove("minecome."+key);
            }
        }
        sword.setProperty("minecome.gameplayFlameCheck","true");
        reject(()->GameplayMode.requireExclusive(sword),"No mixed sword and Flame checks");
        sword.remove("minecome.gameplaySweepCheck");
        reject(()->GameplayMode.requireExclusive(sword),"Flame needs projectile checks");
        sword.setProperty("minecome.gameplayProjectileCheck","true");
        GameplayMode.requireExclusive(sword);
        sword.setProperty("minecome.gameplayFlameHarming","true");
        GameplayMode.requireExclusive(sword);
        sword.setProperty("minecome.gameplayFlameHarming","custom");
        reject(()->GameplayMode.requireExclusive(sword),"Unknown Flame ammunition");
        sword.setProperty("minecome.gameplayFlameHarming","true");
        sword.remove("minecome.gameplayFlameCheck");
        reject(()->GameplayMode.requireExclusive(sword),"No combined ammunition without Flame");
        sword.remove("minecome.gameplayFlameHarming");
        sword.remove("minecome.gameplayProjectileCheck");
        sword.setProperty("minecome.gameplaySweepCheck","custom");
        reject(()->GameplayMode.requireExclusive(sword),"Unknown sweep profile");
        sword.setProperty("minecome.gameplaySweepCheck","edge");sword.remove("minecome.gameplayCombatCheck");
        reject(()->GameplayMode.requireExclusive(sword),"Sweep check must own its native targets");
        check(!GameplayMode.bowFixtureEnabled(profile),"Ordinary gameplay cannot draw experimental bows");GameplayMode.requireExclusive(profile);
        profile.setProperty("minecome.gameplayBowFixture","true");reject(()->GameplayMode.requireExclusive(profile),"Bow gate requires standalone combat fixture");
        profile.setProperty("minecome.gameplayStandalone","true");profile.setProperty("minecome.gameplayCombat","true");profile.setProperty("minecome.gameplayWorldBlocks","true");profile.setProperty("minecome.gameplayFixture","combat");
        check(GameplayMode.bowFixtureEnabled(profile),"Exact optional standalone combat bow profile admitted");GameplayMode.requireExclusive(profile);
        for(String key:new String[]{"minecome.gameplayStandalone","minecome.gameplayCombat","minecome.gameplayWorldBlocks","minecome.gameplayFixture"}){
            String previous=profile.getProperty(key);profile.remove(key);check(!GameplayMode.bowFixtureEnabled(profile),"Missing bow gate "+key);reject(()->GameplayMode.requireExclusive(profile),"Reject missing bow gate "+key);profile.setProperty(key,previous);
        }
        profile.setProperty("minecome.someOtherFixture","true");reject(()->GameplayMode.requireExclusive(profile),"Bow gate does not permit other diagnostic ownership");
        profile.remove("minecome.someOtherFixture");profile.setProperty("minecome.gameplayProjectileFixture","true");GameplayMode.requireExclusive(profile);check(GameplayMode.projectileFixtureEnabled(profile),"Projectile simulator requires exact standalone bow fixture");
        // Exercise the same fixture and server receipts in either hand. This
        // switch must never create its own input owner in Play or a trident run.
        var offhand=new java.util.Properties();offhand.putAll(profile);
        offhand.setProperty("minecome.gameplayOffhandRanged","true");GameplayMode.requireExclusive(offhand);
        offhand.setProperty("minecome.gameplayCrossbowFixture","true");GameplayMode.requireExclusive(offhand);
        offhand.setProperty("minecome.gameplayDelayedVolley","true");GameplayMode.requireExclusive(offhand);
        offhand.setProperty("minecome.gameplayStandalone","false");
        reject(()->GameplayMode.requireExclusive(offhand),"Delay cannot run in a connected game");
        offhand.setProperty("minecome.gameplayStandalone","true");
        offhand.remove("minecome.gameplayCrossbowFixture");
        reject(()->GameplayMode.requireExclusive(offhand),"Delay requires the crossbow fixture");
        offhand.remove("minecome.gameplayDelayedVolley");
        offhand.setProperty("minecome.gameplayTridentFixture","true");
        reject(()->GameplayMode.requireExclusive(offhand),"Offhand ranged fixture cannot claim a trident run");
        offhand.remove("minecome.gameplayTridentFixture");offhand.remove("minecome.gameplayProjectileFixture");
        reject(()->GameplayMode.requireExclusive(offhand),"Offhand check needs actual projectile ownership");
        offhand.remove("minecome.gameplayBowFixture");offhand.remove("minecome.gameplayStandalone");offhand.remove("minecome.gameplayFixture");
        reject(()->GameplayMode.requireExclusive(offhand),"Offhand check may not attach to normal Play");
        profile.setProperty("minecome.gameplayTridentFixture","true");GameplayMode.requireExclusive(profile);
        profile.setProperty("minecome.gameplayCrossbowFixture","true");
        reject(()->GameplayMode.requireExclusive(profile),"Trident and crossbow trajectories need separate fixtures");
        profile.remove("minecome.gameplayCrossbowFixture");profile.remove("minecome.gameplayProjectileFixture");
        reject(()->GameplayMode.requireExclusive(profile),"Trident fixture cannot bypass projectile owner");
        profile.remove("minecome.gameplayTridentFixture");profile.setProperty("minecome.gameplayProjectileFixture","true");
        profile.setProperty("minecome.gameplayCrossbowFixture","true");GameplayMode.requireExclusive(profile);
        profile.remove("minecome.gameplayProjectileFixture");reject(()->GameplayMode.requireExclusive(profile),"Crossbow fixture cannot bypass projectile owner");
        profile.setProperty("minecome.gameplayProjectileFixture","true");profile.remove("minecome.gameplayBowFixture");reject(()->GameplayMode.requireExclusive(profile),"Projectile fixture cannot bypass bow owner");profile.remove("minecome.gameplayProjectileFixture");profile.remove("minecome.gameplayCrossbowFixture");
        check(!GameplayMode.rangedUseEnabled(profile),"Ordinary standalone does not admit connected bow input");profile.remove("minecome.gameplayStandalone");profile.remove("minecome.gameplayFixture");check(GameplayMode.rangedUseEnabled(profile),"Connected Combat owns production bows");
        check(!GameplayMode.throwingScenario(profile),"Connected gameplay cannot synthesize throw receipts");
        var thrown=new java.util.Properties();
        for(String name:new String[]{"gameplay","gameplayStandalone","gameplayWorldBlocks","gameplayCombat"})
            thrown.setProperty("minecome."+name,"true");
        for(String scenario:new String[]{"pearl","pearl-reopen","throwing","curing","target","range"}){
            thrown.setProperty("minecome.gameplayFixture",scenario);
            check(GameplayMode.throwingScenario(thrown)&&!GameplayMode.projectileFixtureEnabled(thrown),
                    "Dedicated throw peer for "+scenario);
            for(String name:thrown.stringPropertyNames()){
                var incomplete=(java.util.Properties)thrown.clone();
                incomplete.remove(name);
                check(!GameplayMode.throwingScenario(incomplete),"Throw peer needs "+name);
            }
        }
        thrown.setProperty("minecome.gameplayFixture","piercing");
        check(GameplayMode.piercingScenario(thrown)&&GameplayMode.rangedUseEnabled(thrown)&&
                !GameplayMode.throwingScenario(thrown),"Isolated piercing range enables weapon controls");
        for(String key:thrown.stringPropertyNames()){
            var partial=(java.util.Properties)thrown.clone();partial.remove(key);
            check(!GameplayMode.piercingScenario(partial),"Piercing peer needs "+key);
        }
        thrown.setProperty("minecome.gameplayFixture","combat");
        check(!GameplayMode.throwingScenario(thrown),"Throw peer unavailable to the combat fixture");
        var starter=new java.util.Properties();
        check(!GameplayMode.survivalStart(starter),"Survival start is opt-in");
        starter.setProperty("minecome.gameplaySurvival","true");
        reject(()->GameplayMode.requireExclusive(starter),"No supplies outside gameplay");
        starter.setProperty("minecome.gameplay","true");
        reject(()->GameplayMode.requireExclusive(starter),"No supplies without owned construction");
        starter.setProperty("minecome.gameplayWorldBlocks","true");
        check(GameplayMode.survivalStart(starter),"Connected Survival start");
        starter.setProperty("minecome.gameplayScriptedWorld","true");
        reject(()->GameplayMode.requireExclusive(starter),"No supplies on a scripted travel copy");
        starter.remove("minecome.gameplayScriptedWorld");
        starter.setProperty("minecome.gameplayFixture","supplies");
        reject(()->GameplayMode.requireExclusive(starter),"No supplies fixture in primary gameplay");
        starter.setProperty("minecome.gameplayStandalone","true");
        check(GameplayMode.survivalStart(starter),"Supplies fixture");
        starter.setProperty("minecome.gameplayFixture","supplies-reopen");
        check(GameplayMode.survivalStart(starter),"Supplies reload");
        starter.setProperty("minecome.gameplayFixture","create");
        reject(()->GameplayMode.requireExclusive(starter),"Preserve other diagnostics");
        Path root=Files.createTempDirectory("minecome-gameplay-world-").toRealPath();
        Path saves=root.resolve("instance/saves");
        var fresh=GameplayWorld.prepare(saves,root);
        check(fresh.newlyCreated(),"First run reserves a fresh world");
        check(fresh.saveName().equals("MineCome-Gameplay"),"Fixed persistent name");
        check(fresh.directory().equals(saves.resolve(GameplayWorld.SAVE_NAME)),"Save stays in isolated instance");
        fresh.verifyOwnership();checks++;
        reject(()->GameplayWorld.prepare(saves,root),"Incomplete initial creation must not be replaced");
        byte[] level={10,0,1,2,3};
        Files.write(fresh.directory().resolve("level.dat"),level);
        Files.createDirectory(fresh.directory().resolve("playerdata"));
        Path player=fresh.directory().resolve("playerdata").resolve(UUID.randomUUID()+".dat");
        byte[] playerState={1,2,9,10,11,12};Files.write(player,playerState);
        byte[] marker=Files.readAllBytes(fresh.directory().resolve(GameplayWorld.MARKER_NAME));
        var reopened=GameplayWorld.prepare(saves,root);
        check(!reopened.newlyCreated()&&!reopened.survivalStart()&&!reopened.suppliesDelivered(),"Reopen without new supplies");
        check(reopened.id().equals(fresh.id()),"Stable UUID across reopen");
        check(Arrays.equals(level,Files.readAllBytes(reopened.directory().resolve("level.dat"))),"World state preserved");
        check(Arrays.equals(playerState,Files.readAllBytes(player)),"Player inventory/mode data untouched");
        check(Arrays.equals(marker,Files.readAllBytes(reopened.directory().resolve(GameplayWorld.MARKER_NAME))),"Ownership marker unchanged on reopen");
        Path unrelated=root.resolve("unrelated/saves");Files.createDirectories(unrelated.resolve(GameplayWorld.SAVE_NAME));
        Files.writeString(unrelated.resolve(GameplayWorld.SAVE_NAME).resolve("level.dat"),"unrelated");
        reject(()->GameplayWorld.prepare(unrelated,root),"Never adopt a same-name unmarked save");
        check(Files.readString(unrelated.resolve(GameplayWorld.SAVE_NAME).resolve("level.dat")).equals("unrelated"),"Refusal preserves unrelated save");
        Path ownerFile=fresh.directory().resolve(GameplayWorld.MARKER_NAME);
        var changed=JsonParser.parseString(new String(marker,java.nio.charset.StandardCharsets.UTF_8)).getAsJsonObject();
        changed.addProperty("world_id",UUID.randomUUID().toString());Files.writeString(ownerFile,changed.toString());
        reject(reopened::verifyOwnership,"Retained handle detects identity change");
        for(String invalid:new String[]{"{}","[]","{\"schema\":1}","null"}){
            Files.writeString(ownerFile,invalid);reject(()->GameplayWorld.prepare(saves,root),"Malformed marker rejected");
        }
        Files.write(ownerFile,marker);
        Files.write(fresh.directory().resolve("level.dat"),new byte[0]);
        reject(()->GameplayWorld.prepare(saves,root),"Empty level data is not silently recreated");
        reject(()->GameplayWorld.prepare(Path.of("relative/saves"),root),"Relative paths rejected");
        reject(()->GameplayWorld.prepare(root.resolve("../outside-saves").normalize(),root),"Outside instance rejected before writing");
        reject(()->GameplayWorld.prepare(root,root),"Project root itself is not an instance");
        System.out.println("GameplayWorldTests: "+checks+" checks passed; no game calls");
    }
}
