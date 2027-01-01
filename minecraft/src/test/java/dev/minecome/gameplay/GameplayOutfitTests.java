package dev.minecome.gameplay;

/** Pure profile checks, without Minecraft bootstrap or a running world. */
final class GameplayOutfitTests {
    private static int checks;
    private static void check(boolean ok,String reason){
        checks++;
        if(!ok)throw new AssertionError(reason);
    }

    static int run(){
        checks=0;
        String[] materials={"","leather","chainmail","iron","gold","diamond","netherite","turtle"};
        for(int i=0;i<materials.length;i++){
            String material=materials[i];
            check(GameplayOutfit.digit(material,true,0,10)==i,"Helmet material "+material);
            check(GameplayOutfit.digit(material,false,9,10)==(i==7?0:i),"Last durability point "+material);
            check(GameplayOutfit.digit(material,true,10,10)==0,"Broken "+material);
        }
        for(String other:new String[]{"elytra","carved_pumpkin","hat","armadillo","golden","mod:iron"})
            check(GameplayOutfit.digit(other,true,0,10)==0,"Unknown material "+other);
        check(GameplayOutfit.digit("iron",false,11,10)==0&&GameplayOutfit.digit("iron",true,0,0)==0,
                "Invalid durability");
        check(GameplayOutfit.pack(0,0,0,0)==0,"Unequipped");
        check(GameplayOutfit.pack(7,6,2,4)==7624,"Head, chest, legs, feet");
        check(GameplayOutfit.pack(0,5,0,1)==501,"Empty slots keep their decimal positions");
        return checks;
    }
}
