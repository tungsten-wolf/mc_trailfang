package lab;

import java.util.HashMap;
import java.util.Map;
import org.bukkit.*;
import org.bukkit.block.data.BlockData;

/** One permanent cottage on a surveyed grass shelf in the private wilderness.
 * All coordinates below are relative to the finished floor, south is forward. */
final class GuardLabHouse {
    static final long SEED=808182L;
    static final int X=27,Y=66,Z=10;
    static final int[] SEAT_X={-2,3,-2,3}, SEAT_Z={2,2,-2,-2};
    static final DyeColor[] COLLARS={DyeColor.RED,DyeColor.BLUE,DyeColor.YELLOW,DyeColor.GREEN};
    private static final String POST="spruce_log",OAK="oak_planks",TRIM="dark_oak_planks";
    private static final String EAST="spruce_log[axis=x]",NORTH="spruce_log[axis=z]";
    private static final String HANG="lantern[hanging=true]";
    private static final String[] STONE={"stone_bricks","cobblestone","stone_bricks","andesite","stone_bricks","cobblestone","mossy_stone_bricks"};
    private final World world;
    private final Map<String,BlockData> palette=new HashMap<>();

    GuardLabHouse(World world){this.world=world;}

    static Location seat(World w,int i){
        return new Location(w,X+SEAT_X[i]+.5,Y+1,Z+SEAT_Z[i]+.5,SEAT_X[i]<0?-22:22,0);
    }

    static Location approach(World w){
        return new Location(w,X-4+.5,Y+1,Z+18+.5,-162,-9);
    }

    private void put(int x,int y,int z,String state){
        BlockData data=palette.computeIfAbsent(state,key->Bukkit.createBlockData("minecraft:"+key));
        world.getBlockAt(X+x,Y+y,Z+z).setBlockData(data,false);
    }
    private void row(int x0,int x1,int y,int z,String state){
        for(int x=x0;x<=x1;x++)put(x,y,z,state);
    }
    private void column(int x,int bottom,int top,int z,String state){
        for(int y=bottom;y<=top;y++)put(x,y,z,state);
    }
    private String stone(int x,int z){
        return STONE[Math.floorMod(x*31+z*17+x*z,STONE.length)];
    }
    private int grass(int x,int z){
        return world.getHighestBlockYAt(X+x,Z+z,HeightMap.OCEAN_FLOOR)-Y;
    }

    // Validate the whole building site before the first write. No clearing
    // existing trees, structures, containers, pen animals or player builds.
    void checkSite(){
        if(world.getSeed()!=SEED || world.getEnvironment()!=World.Environment.NORMAL)
            throw new IllegalStateException("Wrong wilderness seed or dimension");
        for(int x=-8;x<=9;x++)for(int z=-6;z<=8;z++){
            int h=grass(x,z);
            if(h< -3 || h>0 || world.getBlockAt(X+x,Y+h,Z+z).getType()!=Material.GRASS_BLOCK)
                throw new IllegalStateException("Unexpected footing "+x+" "+h+" "+z);
            for(int y=h+1;y<=13;y++){
                Material m=world.getBlockAt(X+x,Y+y,Z+z).getType();
                // The same seed can produce scattered leaf litter during decoration.
                if(!m.isAir() && m!=Material.SHORT_GRASS && m!=Material.TALL_GRASS
                        && !(y==h+1 && m==Material.LEAF_LITTER))
                    throw new IllegalStateException("Occupied cottage site "+x+" "+y+" "+z+" "+m);
            }
        }
    }

    void build(){
        checkSite();
        for(int x=-7;x<=8;x++)for(int z=-5;z<=5;z++){
            boolean edge=x==-7 || x==8 || Math.abs(z)==5;
            column(x,grass(x,z),-1,z,stone(x,z));
            put(x,0,z,edge?stone(x+3,z):x==-4||x==5||z==-3||z==3?"spruce_planks":OAK);
            if(edge){
                put(x,1,z,"stripped_oak_log");
                for(int y=2;y<=3;y++)put(x,y,z,"birch_planks");
                put(x,4,z,Math.abs(z)==5?EAST:NORTH);
            }
        }
        for(int z:new int[]{-5,5}){
            for(int x:new int[]{-7,-3,4,8})column(x,1,4,z,POST);
            for(int x:new int[]{-6,-5,6,7})column(x,2,3,z,"glass_pane[east=true,west=true]");
        }
        for(int x:new int[]{-7,8}){
            column(x,1,4,0,POST);
            for(int z:new int[]{-3,-2,2,3})column(x,2,3,z,"glass_pane[north=true,south=true]");
        }
        for(int x:new int[]{-1,2})column(x,1,3,5,POST);
        row(-1,2,3,5,EAST);
        for(int x=0;x<=1;x++)for(int y=1;y<=2;y++)
            put(x,y,5,"spruce_door[facing=north,half="+(y==1?"lower":"upper")+",hinge="+(x==0?"left":"right")+"]");
        for(int x:new int[]{0,1})column(x,2,3,-5,"glass_pane[east=true,west=true]");
        porch();
        roof();
        hearth();
        furnish();
        garden();
    }

    private void porch(){
        for(int z=6;z<=7;z++)for(int x=-3;x<=4;x++){
            column(x,grass(x,z),-1,z,stone(x,z));
            put(x,0,z,"spruce_planks");
        }
        for(int x=-1;x<=2;x++){
            column(x,grass(x,8),-1,8,stone(x,8));
            put(x,0,8,"stone_brick_stairs[facing=north]");
        }
        for(int x:new int[]{-3,4}){
            put(x,1,7,"stone_bricks");
            column(x,2,4,7,POST);
            put(x,1,6,"spruce_fence[north=true,south=true]");
            put(x,4,6,NORTH);
            put(x<0?-2:3,1,7,x<0?"spruce_fence[west=true]":"spruce_fence[east=true]");
            put(x<0?-2:3,3,7,HANG);
        }
        row(-3,4,4,7,EAST);
        for(int x:new int[]{-6,-5,6,7}){
            put(x,1,6,"dark_oak_slab[type=top]");
            put(x,2,6,Math.abs(x)%2==0?"potted_red_tulip":"potted_oxeye_daisy");
        }
        for(int x:new int[]{-7,-4,5,8})column(x,2,3,6,"spruce_trapdoor[facing=south,open=true]");
    }

    private void roof(){
        // Two pitched tile slopes with dark timber verges. The front
        // cross gable joins them where the two stepped heights coincide.
        for(int side:new int[]{-1,1})for(int depth=1;depth<=6;depth++){
            int z=side*depth,y=10-depth;
            String facing=side>0?"north":"south";
            for(int x=-8;x<=9;x++){
                String roof=x==-8||x==9?"dark_oak_stairs":"deepslate_tile_stairs";
                put(x,y,z,roof+"[facing="+facing+"]");
                if(depth==6 && (side<0 || x< -3 || x>4))put(x,y-1,z,"dark_oak_slab[type=top]");
            }
            if(depth<5)for(int x:new int[]{-7,8})column(x,5,y-1,z,depth==1?"stripped_oak_log":"birch_planks");
        }
        for(int x:new int[]{-7,8}){
            column(x,5,9,0,POST);
            for(int z:new int[]{-1,1})column(x,5,6,z,"glass");
            for(int z=-4;z<=4;z++)put(x,9-Math.abs(z),z,NORTH);
        }
        row(-8,9,10,0,"deepslate_tile_slab");
        row(-7,8,9,0,EAST);
        for(int x:new int[]{-3,4})for(int z=-4;z<=4;z++)put(x,4,z,NORTH);
        for(int x=-4;x<=5;x++){
            int dist=x<=0?-x:x-1;
            int y=8-dist;
            for(int z=10-y;z<=8;z++){
                if(z<7 && 10-z==y)put(x,y,z,"deepslate_tiles");
                else if(dist==0)put(x,y,z,z==8?TRIM:"deepslate_tiles");
                else put(x,y,z,(z==8?"dark_oak_stairs":"deepslate_tile_stairs")+"[facing="+(x<0?"east":"west")+"]");
            }
            if(dist<4){
                column(x,5,y-1,7,dist==2?POST:"birch_planks");
                if(dist==0)column(x,5,6,7,"glass_pane[east=true,west=true]");
                put(x,y-1,7,EAST);
            }
        }
        // Seal the attic above the front wall, leaving the timbered
        // entrance and the central aisle clear at ground level.
        row(-3,4,5,5,EAST);
        for(int x=-2;x<=3;x++)put(x,6,5,"spruce_planks");
        row(0,1,7,5,EAST);
    }

    private void hearth(){
        // A working stove with masonry behind it. No open flame in reach
        // of the four sitting spots or the timber roof.
        for(int x=3;x<=5;x++)column(x,1,4,-5,stone(x,-5));
        for(int z:new int[]{-5,-4}){
            column(4,1,9,z,"bricks");
            put(4,10,z,"stone_bricks");
            put(4,11,z,"stone_brick_slab");
        }
        put(4,1,-4,"smoker[facing=south]");
        put(4,2,-4,"bricks");
        for(int x:new int[]{3,5}){
            put(x,1,-4,"stone_bricks");
            put(x,2,-4,"stone_brick_stairs[facing=north]");
        }
        row(3,5,3,-4,"stone_brick_slab[type=top]");
        put(4,4,-4,"lantern");
    }

    private void furnish(){
        for(int x:new int[]{-3,4})for(int z:new int[]{-2,2})put(x,3,z,HANG);
        for(int x:new int[]{-6,-5}){
            put(x,1,-4,"green_bed[facing=north,part=head]");
            put(x,1,-3,"green_bed[facing=north,part=foot]");
        }
        put(-4,1,-4,"barrel[facing=south]");
        put(-4,2,-4,"lantern");
        column(-3,1,2,-4,"bookshelf");
        put(-3,3,-4,"potted_fern");
        // A low desk against the rear wall and a reading bench in the west bay.
        row(-1,1,1,-4,"spruce_slab[type=top]");
        put(-1,2,-4,"potted_blue_orchid");
        put(1,2,-4,"lantern");
        put(0,1,-3,"spruce_stairs[facing=south]");
        for(int z=0;z<=2;z++){
            put(-6,1,z,"spruce_stairs[facing=west]");
            put(-5,1,z,"cyan_carpet");
        }
        put(-6,1,3,"bookshelf");
        put(-6,2,3,"potted_azalea_bush");
        put(7,1,-3,"furnace[facing=west]");
        put(7,1,-2,"crafting_table");
        put(7,1,-1,"barrel[facing=west]");
        put(7,2,-1,"lantern");
        put(7,1,0,"stonecutter[facing=west]");
        put(7,1,2,"chest[facing=west]");
        put(7,1,4,"barrel[facing=north]");
        put(7,2,4,"potted_azure_bluet");
        for(int i=0;i<4;i++){
            int x=SEAT_X[i],z=SEAT_Z[i];
            put(x,0,z,COLLARS[i].name().toLowerCase(java.util.Locale.ROOT)+"_wool");
            put(x+(x<0?-1:1),0,z,"light_gray_wool");
        }
        // Flush runner. Carpet on the main lane can change foot height.
        for(int z=-1;z<=4;z++)row(0,1,0,z,z%3==0?"stripped_spruce_log[axis=x]":"birch_planks");
    }

    private void garden(){
        for(int x:new int[]{-7,-6,-5,-4,5,6,7,8}){
            int z=7,h=grass(x,z);
            put(x,h+1,z,Math.abs(x)%2==0?"azalea":"flowering_azalea");
        }
        for(int x:new int[]{-8,9})for(int z:new int[]{-4,-1,1,4}){
            int h=grass(x,z);
            put(x,h+1,z,"oak_leaves[persistent=true]");
        }
        for(int x:new int[]{-3,4}){
            int z=9,h=grass(x,z);
            put(x,h+1,z,"cobblestone_wall");
            put(x,h+2,z,"lantern");
        }
        // Let the path bend down the existing slope. Stop before any
        // different terrain or non-natural block beyond the survey.
        for(int z=9;z<=18;z++){
            int center=-(z-9)/2;
            for(int x=center-1;x<=center+1;x++){
                int h=grass(x,z);
                if(h< -2 || h>0 || world.getBlockAt(X+x,Y+h,Z+z).getType()!=Material.GRASS_BLOCK)continue;
                var cover=world.getBlockAt(X+x,Y+h+1,Z+z).getType();
                if(cover!=Material.SHORT_GRASS && !cover.isAir())continue;
                if(cover==Material.SHORT_GRASS)put(x,h+1,z,"air");
                int tone=Math.floorMod(x*13+z*7,10);
                put(x,h,z,tone<2?"coarse_dirt":tone<4?"gravel":tone==4?"andesite":"dirt_path");
            }
        }
    }
}
