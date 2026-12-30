package dev.minecome.gameplay;

import java.util.Properties;
import java.util.Set;

/** Explicit production session identity, separate from diagnostic profiles. */
public final class GameplayMode {
    public static final int SCHEMA=3;
    public static final long MAX_LEASE_MS=86_400_000L;
    private GameplayMode(){}
    public static boolean enabled(){return Boolean.getBoolean("minecome.gameplay");}
    public static boolean survivalStart(Properties properties){
        if(!Boolean.parseBoolean(properties.getProperty("minecome.gameplaySurvival","false")))return false;
        boolean standalone=Boolean.parseBoolean(properties.getProperty("minecome.gameplayStandalone","false"));
        String fixture=properties.getProperty("minecome.gameplayFixture","");
        if(!Boolean.parseBoolean(properties.getProperty("minecome.gameplay","false"))||
                !Boolean.parseBoolean(properties.getProperty("minecome.gameplayWorldBlocks","false"))||
                Boolean.parseBoolean(properties.getProperty("minecome.gameplayScriptedWorld","false"))||
                !(standalone?Set.of("supplies","supplies-reopen","supplies-return","supplies-survey","trail","trail-reopen","trail-graze","bank","bank-reopen","encounters","encounters-reopen","pasture","pasture-reopen").contains(fixture):fixture.isEmpty()))
            throw new IllegalArgumentException("Survival start requires Play or its isolated supplies check");
        return true;
    }
    public static boolean bowFixtureEnabled(Properties properties){return Boolean.parseBoolean(properties.getProperty("minecome.gameplayBowFixture","false"))&&
        Boolean.parseBoolean(properties.getProperty("minecome.gameplay","false"))&&Boolean.parseBoolean(properties.getProperty("minecome.gameplayStandalone","false"))&&
        Boolean.parseBoolean(properties.getProperty("minecome.gameplayCombat","false"))&&Boolean.parseBoolean(properties.getProperty("minecome.gameplayWorldBlocks","false"))&&
        "combat".equals(properties.getProperty("minecome.gameplayFixture"));}
    /** The isolated throwing scenario uses the live trace protocol. It has
     * no actors and cannot acknowledge a damage transaction. */
    public static boolean throwingScenario(Properties properties){
        return controlledRange(properties)&&
                Set.of("pearl","pearl-reopen","throwing","curing","target","range","volley","volley-reopen","riptide","riptide-hit").contains(properties.getProperty("minecome.gameplayFixture",""));
    }
    public static boolean rocketScenario(Properties properties){
        return controlledRange(properties)&&Set.of("rocket","rocket-life").contains(properties.getProperty("minecome.gameplayFixture",""));
    }
    public static boolean rocketUseEnabled(Properties properties){
        if(Boolean.parseBoolean(properties.getProperty("minecome.gameplayStandalone","false")))return rocketScenario(properties);
        return rangedUseEnabled(properties);
    }
    public static boolean piercingScenario(Properties properties){
        return controlledRange(properties)&&"piercing".equals(properties.getProperty("minecome.gameplayFixture"));
    }
    private static boolean controlledRange(Properties properties){
        return "true".equals(properties.getProperty("minecome.gameplay"))&&
                "true".equals(properties.getProperty("minecome.gameplayStandalone"))&&
                "true".equals(properties.getProperty("minecome.gameplayCombat"))&&
                "true".equals(properties.getProperty("minecome.gameplayWorldBlocks"));
    }
    public static boolean projectileFixtureEnabled(Properties properties){return bowFixtureEnabled(properties)&&Boolean.parseBoolean(properties.getProperty("minecome.gameplayProjectileFixture","false"));}
    public static boolean rangedUseEnabled(Properties properties){return bowFixtureEnabled(properties)||piercingScenario(properties)||rocketScenario(properties)||
        controlledRange(properties)&&Set.of("volley","riptide","riptide-hit").contains(properties.getProperty("minecome.gameplayFixture",""))||Boolean.parseBoolean(properties.getProperty("minecome.gameplay","false"))&&
        Boolean.parseBoolean(properties.getProperty("minecome.gameplayCombat","false"))&&Boolean.parseBoolean(properties.getProperty("minecome.gameplayWorldBlocks","false"))&&!Boolean.parseBoolean(properties.getProperty("minecome.gameplayStandalone","false"));}
    public static void requireExclusive(Properties properties){
        survivalStart(properties);
        var sweep=properties.getProperty("minecome.gameplaySweepCheck");
        boolean flame=Boolean.parseBoolean(properties.getProperty("minecome.gameplayFlameCheck"));
        if(properties.containsKey("minecome.gameplayFlameHarming")&&
                (!flame||!"true".equals(properties.getProperty("minecome.gameplayFlameHarming"))))
            throw new IllegalArgumentException("Combined ammunition requires the Flame bow check");
        if((sweep!=null||flame)&&(
                sweep!=null&&(flame||!Set.of("plain","edge","fire").contains(sweep))||
                Boolean.parseBoolean(properties.getProperty("minecome.gameplayProjectileCheck"))!=flame||
                !Set.of("gameplay","gameplayCombat","gameplayCombatCheck","gameplayWorldBlocks").stream()
                        .allMatch(name->Boolean.parseBoolean(properties.getProperty("minecome."+name)))||
                Set.of("gameplayStandalone","gameplayScriptedWorld","gameplayIncomingCombatCheck","gameplayTridentCheck",
                        "gameplayRiptideCheck","gameplayCrossbowCheck","gameplayPiercingCheck").stream()
                        .anyMatch(name->Boolean.parseBoolean(properties.getProperty("minecome."+name)))||
                properties.containsKey("minecome.playLaunch")||properties.containsKey("minecome.gameplayFixture")))
            throw new IllegalArgumentException("Sword sweeps and Flame bows require separate connected combat checks");
        if(!Boolean.parseBoolean(properties.getProperty("minecome.gameplay","false")))return;
        if(Boolean.parseBoolean(properties.getProperty("minecome.gameplayBowFixture","false"))&&!bowFixtureEnabled(properties))
            throw new IllegalArgumentException("Experimental bow input requires the standalone WorldBlocks combat fixture");
        if(Boolean.parseBoolean(properties.getProperty("minecome.gameplayProjectileFixture","false"))&&!projectileFixtureEnabled(properties))throw new IllegalArgumentException("Projectile fixture requires the standalone bow fixture");
        if(Boolean.parseBoolean(properties.getProperty("minecome.gameplayTridentFixture","false"))&&
           (!projectileFixtureEnabled(properties)||Boolean.parseBoolean(properties.getProperty("minecome.gameplayCrossbowFixture","false"))))
            throw new IllegalArgumentException("Trident fixture requires its own standalone projectile fixture");
        if(Boolean.parseBoolean(properties.getProperty("minecome.gameplayCrossbowFixture","false"))&&!projectileFixtureEnabled(properties))throw new IllegalArgumentException("Crossbow fixture requires the standalone projectile fixture");
        if(Boolean.parseBoolean(properties.getProperty("minecome.gameplayDelayedVolley","false"))&&
           !Boolean.parseBoolean(properties.getProperty("minecome.gameplayCrossbowFixture","false")))
            throw new IllegalArgumentException("Delayed volley requires the standalone crossbow fixture");
        if(Boolean.parseBoolean(properties.getProperty("minecome.gameplayOffhandRanged","false"))&&
           (!projectileFixtureEnabled(properties)||Boolean.parseBoolean(properties.getProperty("minecome.gameplayTridentFixture","false"))))
            throw new IllegalArgumentException("Offhand ranged fixture requires standalone bow or crossbow projectile checks");
        for(String key:properties.stringPropertyNames()){
            if(!key.startsWith("minecome.")||!"true".equalsIgnoreCase(properties.getProperty(key)))continue;
            if(key.endsWith("Lab")||key.endsWith("Fixture")&&!Set.of("minecome.gameplayFixture","minecome.gameplayBowFixture","minecome.gameplayProjectileFixture","minecome.gameplayCrossbowFixture","minecome.gameplayTridentFixture").contains(key)||
                    key.equals("minecome.smokeWorld")||key.equals("minecome.dynamicBridgeSmoke")||
                    key.equals("minecome.hudPhysicalMovement")||key.equals("minecome.hudWalkingAimed"))
                throw new IllegalArgumentException("Gameplay cannot share a diagnostic owner: "+key);
        }
    }
}
