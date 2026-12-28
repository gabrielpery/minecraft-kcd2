package dev.minecome.gameplay;

/** Pinned Yarn 1.21.1+build.3 tree envelopes, relative to the sapling.
 * TreeConfiguredFeatures.builder, oak, birch and BlobFoliagePlacer.generate
 * use a straight trunk of 4..6 or 5..7, with four crown layers of radius
 * at most two. The final trunk block sits one below the foliage node.
 * Keep a conservative reserve even before vanilla rolls the height. */
enum GameplayTreeRoom {
    OAK(2,6,1,6+4*25),
    BIRCH(2,7,2,7+4*25),
    // TreeConfiguredFeatures.fancyOak, LargeOakTrunkPlacer.generate
    // (0..225), shouldGenerateBranch and LargeOakFoliagePlacer.generate.
    // Height <= 14+2, one branch per level up to height-5 plus the tip.
    // The branch radius is at most 16/4*1.328, rounded to a block. Each
    // crown fits five layers (radii 2,3,3,3,2); branches fit 17 blocks.
    FANCY_OAK(9,16,0,13*(2*25+3*49+17)+17);

    final int radius,top,lowest,reserve;
    GameplayTreeRoom(int radius,int top,int lowest,int reserve){
        this.radius=radius;this.top=top;this.lowest=lowest;this.reserve=reserve;
    }
    static GameplayTreeRoom small(String sapling){
        String log=GameplayTreeParts.log(sapling);
        if(log==null)return null;
        return log.equals("minecraft:birch_log[axis=y]")?BIRCH:OAK;
    }
    int first(int x,int z){return x==0&&z==0?0:lowest;}
    boolean fits(int capacity,int owned,int held){
        return capacity>0&&owned>0&&held>=0&&(long)owned+held+reserve-1<=capacity;
    }
}
