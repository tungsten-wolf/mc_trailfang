package lab;

import java.io.IOException;
import java.lang.reflect.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.function.Consumer;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.format.*;
import org.bukkit.*;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.type.Bed;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.*;
import org.bukkit.inventory.ItemStack;

/** Things that only somebody at a real client can judge: how it looks, how it feels, whether it gets in the way.
 * Each scene sets the place up, says what to do and what to look at, and takes a verdict afterwards. */
final class GuardLabScene {
    enum Kind {
        WATER("물","물에서 습격 막기","RAID","앞의 강 한가운데로 헤엄쳐 가세요. 깊은 곳에 들어가면 습격자가 헤엄쳐 옵니다. 끝나면 왼쪽(북쪽)의 한 칸 높은 강둑으로 올라오세요.",
                "늑대가 물로 뛰어드는 모습, 곁에서 함께 버티는지, 높은 강둑에 한 번에 오르는지"),
        LATE("물","늑대가 늦게 헤엄쳐 올 때","RAID","강 한가운데에서 시작하고 늑대는 멀리 강가에 있습니다. 습격자도 곧바로 옵니다. 물속에서 버텨 보세요.",
                "늑대가 오기 전에 싸움이 끝나는지, 얼마나 답답한지 (알려진 약점)"),
        BUILD("생활","공사할 때 비키기","OWNER","하얀 테두리를 따라 판자로 벽을 두 칸 높이로 쌓고, 안쪽 바닥도 깔아 보세요. 늑대가 선 칸도 골라 보세요.",
                "첫 블록부터 비키는지, 클릭에 늑대가 앉아 버리는지, 구석에 박혀 있는지"),
        PUSH("생활","앉은 늑대 밀기","OWNER","앉은 늑대를 좌클릭으로 밀어 보세요. 빨강은 열린 곳, 파랑은 구석, 노랑은 벽 사이, 초록은 용암 옆입니다.",
                "빨강·파랑·노랑이 밀리고 새 자리에 앉는지, 초록이 용암을 피하는지"),
        FIRE("생활","불붙은 늑대 끄기","OWNER","늑대에게 15초마다 불이 붙습니다. 좌클릭으로 꺼 보세요. 앉은 늑대도 해 보세요.",
                "바로 꺼지는지, 다치거나 밀리지 않는지, 소리와 연기가 어울리는지"),
        MEAL("생활","먹을 때만 부스러기","OWNER","빨강은 15초마다 다쳐서 가방의 먹이를 먹습니다. 건강한 파랑과 노랑 옆에서는 웅크려 보고, 웅크린 채 우클릭해 먹이를 주거나 빈손으로 꺼내 보세요.",
                "먹을 때만 부스러기가 튀고 먹는 소리가 나는지, 주고받을 때는 먹는 것처럼 보이지 않는지"),
        TEAM("생활","목걸이 색으로 팀 나누기","OWNER","늑대를 휠 클릭하면 같은 색만, 웅크리고 휠 클릭하면 모두 앉거나 일어섭니다. 번갈아 해 보세요.",
                "누른 색만 따르는지, 웅크렸을 때 모두 따르는지, 조작이 헷갈리지 않는지"),
        CLIMB("이동","사다리와 덩굴 따라오기","OWNER","사다리로 올라가 세 칸 틈을 뛰어 건너고, 뒤쪽 물로 뛰어내리세요. 다음에는 오른쪽(남쪽) 덩굴로 올라가 보세요.",
                "늑대가 순간이동하지 않고 따라오는지, 오르고 뛰는 모습이 어색하지 않은지"),
        COATS("이동","거북 갑옷 보기","OWNER","빨강은 거북 인갑, 파랑은 아르마딜로, 노랑은 다이아몬드, 초록은 네더라이트입니다. 빨강을 일으켜 함께 물 밑까지 잠수해 보세요.",
                "갑옷 그림이 제대로 보이는지, 빨강이 물 밑까지 따라오는지"),
        DIG("이동","굴 파고 벼랑 내려가기","OWNER","앞의 언덕에 두 칸 높이 굴을 곧게 파고 들어갔다가 나오세요. 다음에는 왼쪽(북쪽) 계단으로 올라가 반대편(남쪽) 벼랑으로 뛰어내려 보세요.",
                "늑대가 굴 밖 옆에서 기다리고 나갈 길을 비워 두는지, 나오면 다시 따라오는지, 벼랑 대신 계단으로 돌아 내려오는지"),
        HORN("싸움","염소 뿔로 싸움 멈추기","RAID","습격자와 늑대가 싸우기 시작하면 염소 뿔을 불어 보세요. 5초 뒤에 습격자를 때려 다시 싸우게 해 보세요.",
                "5초 안에 모두 돌아오는지, 내가 때리면 바로 다시 싸우는지"),
        FORT("싸움","이길 수 없는 칼잡이가 되어 보기","DUEL","최고 장비를 입혀 두었습니다. 경비 네 마리 사이의 다이아몬드 광석을 캐거나 늑대를 잡아 보세요.",
                "늑대가 죽지 않으면서 성가신지, 멍하니 서 있거나 억지로 들이받는지"),
        BOW("싸움","이길 수 없는 궁수가 되어 보기","DUEL","최고 장비와 활입니다. 벽 뒤와 트인 곳에서 경비 네 마리를 쏘아 보세요.",
                "늑대가 화살을 피하고 벽 뒤로 숨는지, 맞기만 하는지 (재 본 적 없음)"),
        FORAGE("야성","떨어진 먹이 모으기","NEUTRAL","야성을 켠 경비 네 마리입니다. 늑대들이 바닥의 먹이를 줍는 것을 지켜보고, 가진 소고기도 멀리 던져 보세요. 내가 먹이에서 6칸 넘게 떨어져 있어야 줍습니다.",
                "절반은 자리를 지키는지, 빵과 다이아몬드는 두고 오는지, 제자리로 돌아와 앉는지"),
        REVENGE("야성","내 기지에 복수하러 오기","NEUTRAL","여기는 집에서 90칸 떨어진 광산입니다. 광석을 캐다가 고양이가 죽었다는 알림이 뜨면 동쪽(보는 방향) 집으로 달려가 보세요.",
                "당했을 때 약이 오르는지, 늑대가 잡히지 않고 빠지는지, 너무 심하지는 않은지");
        final String group,title,mode,todo,watch;
        Kind(String group,String title,String mode,String todo,String watch){
            this.group=group;this.title=title;this.mode=mode;this.todo=todo;this.watch=watch;
        }
        String id(){return name().toLowerCase(Locale.ROOT);}
        static Kind of(String name){
            if(name.matches("[1-9][0-9]?"))return Integer.parseInt(name)<=values().length?values()[Integer.parseInt(name)-1]:null;
            for(var kind:values())if(kind.id().equals(name.toLowerCase(Locale.ROOT)))return kind;
            return null;
        }
    }
    /** Middle of the ground behind glass, of the open ground, and how far the mine is from the house on it. */
    private static final int STAGE=640,VILLAGE=1200,MINE=-90;
    private static final String[] SLOTS={"RED","BLUE","YELLOW","GREEN"};
    private static GuardLabStage stage,village;
    final Kind kind;
    final GuardLabStage site;
    private final GuardLab app;
    private final Player player;
    private final World world;
    private final GuardLabKit kit;
    private final List<Entity> placed=new ArrayList<>();
    private final Set<Chunk> held=new HashSet<>();
    private final BossBar bar;
    private Location bed,oldBed;
    private Object vendetta;
    private boolean wild,wildBefore;
    private int deep;

    GuardLabScene(GuardLab app,Player player,Kind kind,GuardLabKit kit) throws IOException {
        this.app=app;
        this.player=player;
        this.kind=kind;
        this.kit=kit;
        world=Bukkit.getWorlds().getFirst();
        boolean open=kind==Kind.FORAGE || kind==Kind.REVENGE;
        var folder=app.getDataFolder().toPath();
        if(open && village==null)village=new GuardLabStage(world,folder,VILLAGE,true);
        if(!open && stage==null)stage=new GuardLabStage(world,folder,STAGE,false);
        site=open?village:stage;
        bar=BossBar.bossBar(Component.text("볼 것: "+kind.watch),1,BossBar.Color.YELLOW,BossBar.Overlay.PROGRESS);
    }

    // -------------------------------------------------------------- what the player reads

    private static Component button(String text,String command,NamedTextColor color){
        return Component.text("["+text+"]",color).clickEvent(ClickEvent.runCommand(command)).hoverEvent(Component.text(command));
    }
    static void menu(Player p,Path folder){
        var tried=new HashMap<String,String>();
        for(var row:notes(folder)){
            var fields=row.split("\t");
            if(fields.length>3)tried.put(fields[1],fields[3]);
        }
        p.sendMessage(Component.text("직접 해 볼 시나리오 (이름을 누르면 시작합니다)",NamedTextColor.GOLD));
        String group="";
        for(var kind:Kind.values()){
            var row=Component.text(kind.group.equals(group)?"      ":kind.group+" ".repeat(kind.group.length()==1?4:2),NamedTextColor.GRAY);
            group=kind.group;
            String verdict=tried.get(kind.id());
            p.sendMessage(row.append(button((kind.ordinal()+1)+". "+kind.title,"/guard try "+kind.id(),NamedTextColor.YELLOW)
                    .hoverEvent(Component.text(kind.todo+"\n\n볼 것: "+kind.watch)))
                    .append(Component.text(verdict==null?"":verdict.equals("good")?"  좋음":verdict.equals("odd")?"  이상함":"  메모함",NamedTextColor.GRAY)));
        }
        p.sendMessage(Component.text("끝내기 /guard stop  |  느낀 점 적기 /guard note 하고 싶은 말",NamedTextColor.GRAY));
    }
    void explain(){
        player.sendMessage(Component.text(kind.title,NamedTextColor.GOLD));
        player.sendMessage(Component.text("할 일: ",NamedTextColor.YELLOW).append(Component.text(kind.todo,NamedTextColor.WHITE)));
        player.sendMessage(Component.text("볼 것: ",NamedTextColor.YELLOW).append(Component.text(kind.watch,NamedTextColor.WHITE)));
        player.sendMessage(button("끝내기","/guard stop",NamedTextColor.RED).append(Component.text("  언제든 끝내고 다른 것을 고를 수 있습니다.",NamedTextColor.GRAY)));
        player.showBossBar(bar);
    }
    void ask(){
        var next=Kind.values()[(kind.ordinal()+1)%Kind.values().length];
        player.sendMessage(Component.text(kind.title+" 어땠나요?  ",NamedTextColor.GOLD)
                .append(button("좋아요","/guard note good",NamedTextColor.GREEN)).append(Component.text("  "))
                .append(button("이상해요","/guard note odd",NamedTextColor.RED)).append(Component.text("  "))
                .append(Component.text("[글로 적기]",NamedTextColor.AQUA).clickEvent(ClickEvent.suggestCommand("/guard note "))));
        player.sendMessage(button("다시","/guard try "+kind.id(),NamedTextColor.YELLOW).append(Component.text("  "))
                .append(button("다음: "+next.title,"/guard try "+next.id(),NamedTextColor.YELLOW)).append(Component.text("  "))
                .append(button("목록","/guard try",NamedTextColor.YELLOW)));
    }
    private static List<String> notes(Path folder){
        var file=folder.resolve("notes.tsv");
        try{return Files.isRegularFile(file)?Files.readAllLines(file):List.of();}
        catch(IOException e){return List.of();}
    }
    /** One line: when, which scene, which recording, the verdict and free words. */
    static void note(Path folder,Kind kind,String recording,String words) throws IOException {
        boolean plain=words.equals("good") || words.equals("odd");
        Files.writeString(folder.resolve("notes.tsv"),String.join("\t",java.time.OffsetDateTime.now().toString(),kind==null?"-":kind.id(),
                recording==null?"-":recording,plain?words:"text",plain?"":words.replaceAll("\\s+"," "))+"\n",
                StandardCharsets.UTF_8,StandardOpenOption.CREATE,StandardOpenOption.APPEND);
    }

    // -------------------------------------------------------------- the place

    List<ItemStack> armour(){return kind==Kind.FORT || kind==Kind.BOW?GuardLabKit.netherite():List.of();}
    List<ItemStack> things(){
        return switch(kind){
            case BUILD -> List.of(ItemStack.of(Material.OAK_PLANKS,64),ItemStack.of(Material.OAK_PLANKS,64),ItemStack.of(Material.OAK_PLANKS,64),
                    GuardLabKit.of(Material.IRON_AXE,1));
            case DIG -> List.of(GuardLabKit.of(Material.IRON_PICKAXE,1,Enchantment.EFFICIENCY,4));
            case HORN -> List.of(ItemStack.of(Material.GOAT_HORN));
            case FORT -> List.of(GuardLabKit.of(Material.NETHERITE_SWORD,1,Enchantment.SHARPNESS,5),
                    GuardLabKit.of(Material.NETHERITE_PICKAXE,1,Enchantment.EFFICIENCY,5),ItemStack.of(Material.COOKED_BEEF,16));
            case BOW -> List.of(GuardLabKit.of(Material.BOW,1,Enchantment.POWER,5,Enchantment.INFINITY,1),
                    ItemStack.of(Material.ARROW,64),ItemStack.of(Material.COOKED_BEEF,16));
            case MEAL -> List.of(ItemStack.of(Material.COOKED_BEEF,16));
            case FORAGE -> List.of(ItemStack.of(Material.BEEF,16));
            case REVENGE -> List.of(GuardLabKit.of(Material.IRON_PICKAXE,1));
            default -> List.of();
        };
    }
    private static BlockFace face(String name){return BlockFace.valueOf(name);}
    private void plan(){
        var s=site;
        s.clear();
        switch(kind){
            case WATER,LATE -> {
                s.fill(-2,20,-7,-2,-14,14,Material.WATER);
                s.fill(-2,20,-1,-1,-14,14,Material.WATER);
                // The north bank is a block higher.
                s.fill(-29,29,-1,-1,-29,-15,Material.STONE);
                s.fill(-29,29,0,0,-29,-15,Material.GRASS_BLOCK);
            }
            case BUILD -> {
                s.fill(0,8,-1,-1,-4,4,Material.OAK_PLANKS);
                for(int x=0;x<=8;x++)for(int z=-4;z<=4;z++)
                    s.put(x,-1,z,x==0 || x==8 || Math.abs(z)==4?Material.WHITE_CONCRETE:Material.GRASS_BLOCK);
            }
            case PUSH -> {
                // Pushed away from the west: into a corner, along a passage, towards lava.
                s.fill(3,3,0,1,-5,-2,Material.STONE_BRICKS);
                s.fill(0,3,0,1,-5,-5,Material.STONE_BRICKS);
                s.fill(0,6,0,1,1,1,Material.STONE_BRICKS);
                s.fill(0,6,0,1,3,3,Material.STONE_BRICKS);
                s.fill(4,6,-1,-1,7,11,Material.LAVA);
                String[] colours={"RED","BLUE","YELLOW","LIME"};
                for(int i=0;i<4;i++)s.put(2,-1,seat(i),Material.valueOf(colours[i]+"_CONCRETE"));
            }
            case CLIMB -> {
                s.fill(4,8,0,7,-3,3,Material.STONE_BRICKS);
                s.fill(12,17,0,7,-3,3,Material.STONE_BRICKS);
                for(int z=-1;z<=1;z++)s.ladder(3,z,8,face("WEST"));
                for(int x=13;x<=16;x++)s.vines(x,4,8,face("NORTH"));
                s.fill(18,26,-7,-1,-5,5,Material.WATER);
            }
            case DIG -> {
                // A cliff of four on the south side, one step after another on the north side.
                s.fill(2,20,0,3,-6,6,Material.STONE);
                for(int i=0;i<3;i++)s.fill(2,20,0,i,i-9,i-9,Material.STONE);
            }
            case COATS -> s.fill(6,20,-9,-1,-8,8,Material.WATER);
            case FORT -> {
                s.fill(2,5,0,1,-1,2,Material.STONE);
                s.fill(3,4,0,1,0,1,Material.DIAMOND_ORE);
                s.fill(2,2,0,1,0,1,Material.DIAMOND_ORE);
            }
            case BOW -> {
                for(int[] w:new int[][]{{-6,-8},{-2,7},{3,-3},{8,9},{10,-10}})s.fill(w[0],w[0],0,2,w[1]-2,w[1]+2,Material.STONE_BRICKS);
                s.fill(12,14,0,1,-1,1,Material.DIAMOND_ORE);
            }
            case REVENGE -> house();
            default -> {}
        }
        // A river bed that is not bare, so that both kinds of water are there.
        if(kind==Kind.WATER || kind==Kind.LATE)for(int x=-1;x<=19;x+=3)for(int z=-13;z<=13;z+=4)s.put(x,-7,z,Material.SEAGRASS);
    }
    private static int seat(int i){return new int[]{-12,-4,2,9}[i];}
    private void house(){
        var s=site;
        s.walls(-5,5,-5,5,3,Material.OAK_PLANKS);
        s.fill(-5,5,3,3,-5,5,Material.OAK_SLAB);
        s.fill(-5,-5,0,1,0,0,Material.AIR);
        s.fill(5,5,1,1,-1,1,Material.GLASS);
        for(var part:Bed.Part.values()){
            var data=(Bed)Material.RED_BED.createBlockData();
            data.setFacing(face("EAST"));
            data.setPart(part);
            s.put(part==Bed.Part.HEAD?3:2,0,3,data);
        }
        s.put(3,0,-3,Material.CRAFTING_TABLE);
        s.fill(-4,-4,0,0,3,3,Material.TORCH);
        s.walls(8,14,-4,4,1,Material.OAK_FENCE);
        for(int x=8;x<=14;x++)for(int z=-4;z<=4;z++)if(x==8 || x==14 || Math.abs(z)==4){
            var fence=(org.bukkit.block.data.MultipleFacing)Material.OAK_FENCE.createBlockData();
            if(Math.abs(z)==4){fence.setFace(face("EAST"),x<14);fence.setFace(face("WEST"),x>8);}
            if(x==8 || x==14){fence.setFace(face("SOUTH"),z<4);fence.setFace(face("NORTH"),z>-4);}
            s.put(x,0,z,fence);
        }
    }
    /** A rock with ore in it on the open ground west of the house. */
    private void mine(){
        for(int x=2;x<=7;x++)for(int z=-3;z<=3;z++)for(int y=0;y<=2;y++){
            int i=Math.floorMod(x*7+z*5+y*3,6);
            site.at(MINE+x,y,z).getBlock().setType(i==0?Material.IRON_ORE:i==3?Material.COAL_ORE:Material.STONE,false);
        }
    }

    // -------------------------------------------------------------- who is there

    void begin() throws Exception {
        plan();
        // A crash can have left somebody here. Nothing of value lives on these sites.
        for(var e:world.getNearbyEntities(site.bounds()))if(!(e instanceof Player))e.remove();
        long started=System.nanoTime();
        int changed=site.build();
        app.getLogger().info("Scene "+kind.id()+", "+changed+" blocks in "+(System.nanoTime()-started)/1_000_000+" ms");
        Location start=switch(kind){
            case LATE -> site.at(9,-1.2,0);
            case REVENGE -> site.at(MINE,0,0);
            case FORAGE -> site.at(-16,0,0);
            case BOW -> site.at(-14,0,0);
            // Within 12 blocks of all of them, where vanilla does not call wolves back.
            case PUSH -> site.at(-3,0,0);
            default -> site.at(-6,0,0);
        };
        if(kind==Kind.REVENGE)mine();
        // Loaded together with what lies around it, or the wolves stand frozen until the player's own chunks arrive.
        int near=(site.rim()+16)>>4;
        for(int x=-near;x<=near;x++)for(int z=-near;z<=near;z++){
            var chunk=world.getChunkAt((site.x()>>4)+x,(site.z()>>4)+z);
            if(chunk.addPluginChunkTicket(app))held.add(chunk);
        }
        if(!player.teleport(start))throw new IllegalStateException("Cannot reach the scene");
        player.setGameMode(GameMode.SURVIVAL);
        player.setHealth(20);
        player.setFoodLevel(20);
        player.setSaturation(5);
        player.setFireTicks(0);
        kit.lend(player,armour(),things());
    }
    /** After the recording has begun, so that every wolf is in it. */
    void populate() throws Exception {
        var coat=ItemStack.of(Material.WOLF_ARMOR);
        switch(kind){
            case WATER,HORN -> {for(int i=0;i<3;i++)mine(i,site.at(-8,0,2*i-2),false,coat.clone());}
            case LATE -> {for(int i=0;i<3;i++)mine(i,site.at(-14,0,3*i-3),false,coat.clone());}
            case BUILD -> {for(int i=0;i<3;i++)mine(i,site.at(2+2*i,0,i-1),false,null);}
            case PUSH -> {for(int i=0;i<4;i++)mine(i,site.at(2,0,seat(i)),true,null);}
            case FIRE -> {for(int i=0;i<3;i++)mine(i,site.at(-2,0,3*i-3),i==2,null);}
            case MEAL -> {
                for(int i=1;i<3;i++)mine(i,site.at(-2,0,3*i-3),true,null);
                feed(app.enlist(SLOTS[0],site.at(-2,0,-3),player.getUniqueId(),DyeColor.RED,true,null));
            }
            case TEAM -> {for(int i=0;i<4;i++)app.enlist(SLOTS[i],site.at(-2,0,2*i-3),player.getUniqueId(),i%2==0?DyeColor.RED:DyeColor.BLUE,false,null);}
            case CLIMB -> {for(int i=0;i<2;i++)mine(i,site.at(-8,0,3*i-1),false,null);}
            case DIG -> {for(int i=0;i<3;i++)mine(i,site.at(-9,0,2*i-2),false,null);}
            case COATS -> {
                var coats=List.of(app.coat("turtle"),coat,app.coat("diamond"),app.coat("netherite"));
                for(int i=0;i<4;i++)mine(i,site.at(-2,0,2*i-3),true,coats.get(i));
            }
            case FORT -> {for(int i=0;i<4;i++)app.guard(SLOTS[i],site.at(i<2?1:6,0,i%2==0?-2:3),DyeColor.valueOf(SLOTS[i]),coat.clone());}
            case BOW -> {for(int i=0;i<4;i++)app.guard(SLOTS[i],site.at(11,0,2*i-3),DyeColor.valueOf(SLOTS[i]),coat.clone());}
            case FORAGE -> {
                nature(true);
                for(int i=0;i<4;i++)wild(i,site.at(i%2*2,0,i/2*2));
                Material[] food={Material.BEEF,Material.PORKCHOP,Material.MUTTON,Material.CHICKEN,Material.ROTTEN_FLESH,Material.COOKED_BEEF};
                for(int i=0;i<12;i++){
                    double a=i*Math.PI/6,far=8+i%3*5;
                    if(Math.cos(a)<-.8)continue;
                    drop(site.at(far*Math.cos(a),0,far*Math.sin(a)),ItemStack.of(food[i%food.length],1+i%2));
                }
                drop(site.at(6,0,6),ItemStack.of(Material.BREAD,2));
                drop(site.at(6,0,-6),ItemStack.of(Material.DIAMOND));
            }
            case REVENGE -> {
                nature(true);
                // Everything on the way stays loaded, or practice wolves would be gone for good.
                int x0=(site.x()-150)>>4,x1=(site.x()+48)>>4,z1=(REVENGE_Z+32)>>4;
                for(int x=x0;x<=x1;x++)for(int z=-4;z<=z1;z++){
                    var chunk=world.getChunkAt(x,z);
                    if(chunk.addPluginChunkTicket(app))held.add(chunk);
                }
                var posts=new ArrayList<Location>();
                for(int i=0;i<4;i++)posts.add(site.at(-60+i%2*2,0,REVENGE_Z+i/2*2));
                for(int i=0;i<4;i++)feed(wild(i,posts.get(i)));
                home();
                owe();
            }
        }
    }
    /** The guards sit to the side of the way between mine and house, too far from both to be met by chance. */
    private static final int REVENGE_Z=100;
    private void mine(int i,Location at,boolean sit,ItemStack coat) throws Exception {
        app.enlist(SLOTS[i],at,player.getUniqueId(),DyeColor.valueOf(SLOTS[i]),sit,coat);
    }
    private Object wild(int i,Location at) throws Exception {
        return app.enlist(SLOTS[i],at,app.stranger(),DyeColor.valueOf(SLOTS[i]),true,null);
    }
    private void drop(Location at,ItemStack item){
        placed.add(world.dropItem(at.add(0,.2,0),item,i->{i.setVelocity(new org.bukkit.util.Vector());i.setUnlimitedLifetime(true);i.setPersistent(false);}));
    }
    private <T extends LivingEntity> void put(Class<T> type,double x,double z,Consumer<T> how){
        placed.add(world.spawn(site.at(x,0,z),type,e->{
            if(e instanceof Ageable a)a.setAdult();
            e.setPersistent(false);
            how.accept(e);
        }));
    }
    private void home(){
        for(int i=0;i<2;i++){
            String name=i==0?"나비":"치즈";
            put(Cat.class,i==0?0:-8,i==0?1:-6,c->{c.setOwner(player);c.setSitting(true);c.customName(Component.text(name));});
        }
        for(int i=0;i<3;i++){
            int level=new int[]{5,2,1}[i];
            put(Villager.class,-9-2*i,8,v->{v.setProfession(Villager.Profession.LIBRARIAN);v.setVillagerExperience(250);v.setVillagerLevel(level);});
        }
        put(Cow.class,-12,-8,c->c.customName(Component.text("얼룩이")));
        for(int i=0;i<2;i++)put(Villager.class,11,-2+3*i,v->{});
        oldBed=player.getRespawnLocation(false);
        bed=site.at(2.5,0,2.5);
        player.setRespawnLocation(bed,true);
    }

    // -------------------------------------------------------------- the wild side of TrailFang

    private static Object field(Object of,String name) throws ReflectiveOperationException {
        var f=of.getClass().getDeclaredField(name);
        f.setAccessible(true);
        return f.get(of);
    }
    private static Method method(Object of,String name,Class<?>... types) throws ReflectiveOperationException {
        var m=of.getClass().getDeclaredMethod(name,types);
        m.setAccessible(true);
        return m;
    }
    /** Wild for as long as the scene lasts. The file with the settings stays as it is. */
    private void nature(boolean on) throws ReflectiveOperationException {
        var fang=app.fang();
        String key="personality.wild.enabled";
        if(on){
            wildBefore=fang.getConfig().getBoolean(key);
            wild=true;
        }
        fang.getConfig().set(key,on || wildBefore);
        var cfg=fang.getClass().getDeclaredField("cfg");
        cfg.setAccessible(true);
        var make=cfg.getType().getDeclaredConstructor(org.bukkit.configuration.file.FileConfiguration.class);
        make.setAccessible(true);
        cfg.set(fang,make.newInstance(fang.getConfig()));
    }
    private void feed(Object companion) throws ReflectiveOperationException {
        method(field(companion,"bag"),"accept",ItemStack.class,boolean.class).invoke(field(companion,"bag"),ItemStack.of(Material.BEEF,16),false);
    }
    /** As if this player had driven the pack away and killed two of them. */
    @SuppressWarnings("unchecked")
    private void owe() throws ReflectiveOperationException {
        vendetta=field(field(app.fang(),"wild"),"vendetta");
        method(vendetta,"owe",UUID.class,UUID.class,int.class).invoke(vendetta,app.stranger(),player.getUniqueId(),10);
        var next=(Map<Object,Long>)field(vendetta,"next");
        long now=app.time();
        next.replaceAll((pair,at)->pair.toString().contains(app.stranger().toString())?Long.valueOf(now+200):at);
    }

    // -------------------------------------------------------------- while it runs

    /** The guards of a scene may be away. Then an empty list is not the end. */
    boolean lasts(){return kind==Kind.REVENGE || kind==Kind.FORAGE;}
    GuardLabRaid raid(){
        if(!kind.mode.equals("RAID"))return null;
        var raid=new GuardLabRaid(player,1,false,site);
        if(kind!=Kind.HORN)raid.style=GuardLabRaider.Style.PUSH;
        raid.from=kind==Kind.WATER?Integer.MAX_VALUE/2:kind==Kind.LATE?-180:0;
        return raid;
    }
    void tick(int now,GuardLabRaid raid,Collection<Wolf> pack){
        if(kind==Kind.WATER && raid!=null && raid.from>now){
            var feet=player.getLocation();
            boolean swims=player.isInWater() && feet.clone().add(0,-2,0).getBlock().isLiquid();
            deep=swims?deep+1:0;
            if(deep>=40)raid.from=now-100;
        }
        if(kind==Kind.MEAL && now%300==60)for(Wolf w:pack)if(w.isValid() && w.getCollarColor()==DyeColor.RED)
            w.setHealth(w.getAttribute(org.bukkit.attribute.Attribute.MAX_HEALTH).getValue()*.6);
        if(kind==Kind.FIRE && now%300==60)for(Wolf w:pack)if(w.isValid() && !w.isInWater()){
            w.setHealth(w.getAttribute(org.bukkit.attribute.Attribute.MAX_HEALTH).getValue());
            w.setFireTicks(160);
        }
    }
    void close(){
        player.hideBossBar(bar);
        // While dead the things are taken as well: the inventory is kept.
        kit.takeBack(player);
        try{
            if(vendetta!=null)method(vendetta,"settle",UUID.class,UUID.class).invoke(vendetta,app.stranger(),player.getUniqueId());
            if(wild)nature(false);
        }catch(ReflectiveOperationException e){app.getLogger().log(java.util.logging.Level.WARNING,"Scene left a trace in TrailFang",e);}
        if(bed!=null)player.setRespawnLocation(oldBed,true);
    }
    /** After the wolves are gone. */
    void clean(){
        for(var e:placed)e.remove();
        for(var e:world.getNearbyEntities(site.bounds()))if(!(e instanceof Player))e.remove();
        for(var chunk:held)chunk.removePluginChunkTicket(app);
        held.clear();
    }
}
