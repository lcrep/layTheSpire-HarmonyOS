import java.net.*;
import java.nio.file.*;
import java.util.*;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;
import static org.objectweb.asm.Opcodes.*;

// Load the real patched settings, hitbox, restart code and port's JSON reader.
// Only the engine lifecycle, file access, assets and audio are stubbed.
class RestartTest extends URLClassLoader {
    static final String ROOT="com.megacrit.cardcrawl.";
    static final String HOOK="com.stsvita.backend.RoomRestart";
    static final String DUNGEON=ROOT+"dungeons.AbstractDungeon";
    static final String GAME=ROOT+"core.CardCrawlGame";
    static final String FILES=ROOT+"saveAndContinue.SaveAndContinue";
    static final String MENU=ROOT+"screens.mainMenu.MainMenuScreen";
    static final String INPUT=ROOT+"helpers.input.InputHelper";
    static final String ROLE=ROOT+"characters.AbstractPlayer$PlayerClass";
    static final Set<String> empty=Set.of("screens.options.SettingsScreen","screens.options.OptionsPanel",
        "screens.options.ConfirmPopup","rooms.AbstractRoom","rooms.MonsterRoom","rooms.MonsterRoomElite",
        "rooms.MonsterRoomBoss","characters.AbstractPlayer","characters.Ironclad","core.AbstractCreature",
        "map.MapRoomNode","screens.mainMenu.MainMenuScreen","audio.MusicMaster","core.OverlayMenu",
        "ui.buttons.CancelButton","rooms.EventRoom","rooms.ShopRoom","rooms.RestRoom",
        "rooms.TreasureRoom","rooms.TreasureRoomBoss","neow.NeowRoom");
    static final Set<String> stubs=Set.of("VitaNatives.log","OptionsPanel.update","ConfirmPopup.update",
        "AbstractRoom.clearEvent","MusicMaster.fadeAll","AbstractDungeon.closeCurrentScreen",
        "MainMenuScreen.fadeOutMusic","MainMenuScreen.update","CardCrawlGame.fadeToBlack");
    RestartTest() throws Exception {
        super(new URL[]{Path.of(System.getProperty("restart.classes","work/classes")).toUri().toURL(),
                Path.of("work/classes").toUri().toURL(),
                Path.of("../Slay.the.Spire1-v2.3.4/desktop-1.0.jar").toUri().toURL()},
                ClassLoader.getPlatformClassLoader());
    }
    protected Class<?> findClass(String name) throws ClassNotFoundException {
        boolean blank=empty.contains(name.replace(ROOT,""));
        if (!blank && !Set.of(GAME,FILES,INPUT,DUNGEON,ROOT+"core.Settings","com.stsvita.backend.VitaNatives")
                .contains(name)) return super.findClass(name);
        try (var in=findResource(name.replace('.','/')+".class").openStream()) {
            var cls=new ClassNode();
            new ClassReader(in).accept(cls,0);
            cls.methods.removeIf(m->m.name.equals("<clinit>") || blank && m.name.equals("<init>"));
            if (blank) {
                var ctor=new MethodNode(ACC_PUBLIC,"<init>","()V",null,null);
                ctor.visitVarInsn(ALOAD,0);
                ctor.visitMethodInsn(INVOKESPECIAL,cls.superName,"<init>","()V",false);
                if (name.endsWith(".CancelButton")) {
                    String hb="com/megacrit/cardcrawl/helpers/Hitbox";
                    ctor.visitVarInsn(ALOAD,0);
                    ctor.visitTypeInsn(NEW,hb);
                    ctor.visitInsn(DUP);
                    ctor.visitLdcInsn(260f);
                    ctor.visitLdcInsn(80f);
                    ctor.visitMethodInsn(INVOKESPECIAL,hb,"<init>","(FF)V",false);
                    ctor.visitFieldInsn(PUTFIELD,cls.name,"hb","L"+hb+";");
                }
                ctor.visitInsn(RETURN);
                cls.methods.add(ctor);
            }
            if (name.equals(FILES)) cls.fields.add(new FieldNode(ACC_PUBLIC|ACC_STATIC,"fixture","Ljava/lang/String;",null,null));
            for (var m:cls.methods) {
                boolean read=name.equals(FILES) && (m.name.equals("loadSaveString") || m.name.equals("loadSaveFile"));
                if (!read && !stubs.contains(name.substring(name.lastIndexOf('.')+1)+"."+m.name)) continue;
                m.access &= ~ACC_NATIVE;
                m.instructions.clear();
                m.tryCatchBlocks.clear();
                m.localVariables=null;
                if (read) {
                    if (m.name.equals("loadSaveString")) m.visitFieldInsn(GETSTATIC,cls.name,"fixture","Ljava/lang/String;");
                    else m.visitInsn(ACONST_NULL);
                    m.visitInsn(ARETURN);
                } else m.visitInsn(RETURN);
            }
            var cw=new ClassWriter(ClassWriter.COMPUTE_MAXS);
            cls.accept(cw);
            byte[] bytes=cw.toByteArray();
            return defineClass(name,bytes,0,bytes.length);
        } catch(Exception e) { throw new ClassNotFoundException(name,e); }
    }
    Object make(String kind) throws Exception {
        return loadClass(ROOT+kind).getConstructor().newInstance();
    }
    void set(Object obj,String field,Object value) throws Exception {
        if (obj instanceof String type) loadClass(type).getField(field).set(null,value);
        else obj.getClass().getField(field).set(obj,value);
    }
    Object get(String name,String field) throws Exception {
        return loadClass(name).getField(field).get(null);
    }
    static void check(boolean ok,String msg) { if(!ok) throw new AssertionError(msg); }
    // The headless menu skips the real dungeon reset. Verify the patched reset
    // drops the previous destination before a new game's first ENTER_ROOM save.
    void checkDungeonReset() throws Exception {
        var dungeon=new ClassNode();
        try (var in=findResource(DUNGEON.replace('.','/')+".class").openStream()) {
            new ClassReader(in).accept(dungeon,ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
        }
        var reset=dungeon.methods.stream().filter(m->m.name.equals("reset") && m.desc.equals("()V"))
                .findFirst().orElseThrow();
        var cleared=new HashSet<String>();
        for (var ins:reset.instructions) {
            if (ins instanceof FieldInsnNode field && field.getOpcode()==PUTSTATIC
                    && field.owner.equals(dungeon.name) && field.getPrevious().getOpcode()==ACONST_NULL)
                cleared.add(field.name);
        }
        check(cleared.containsAll(List.of("currMapNode","nextRoom")),"stale map node at Neow");
    }
    // Exercise the timing check at the start of the patched render() with
    // real backend frame timing. An early return skips BOTH clear and cover,
    // but VitaGraphics.endFrame() still presents the old back buffer.
    void checkSlowFrame() throws Exception {
        var game=new ClassNode();
        try (var in=findResource(GAME.replace('.','/')+".class").openStream()) {
            new ClassReader(in).accept(game,ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
        }
        var render=game.methods.stream().filter(m->m.name.equals("render") && m.desc.equals("()V"))
                .findFirst().orElseThrow();
        var graphics=loadClass("com.stsvita.backend.VitaGraphics");
        Object device=graphics.getConstructors()[0].newInstance(new Object[]{null});
        var begin=graphics.getDeclaredMethod("beginFrame");
        var last=graphics.getDeclaredField("lastFrameMicros");
        begin.setAccessible(true);
        last.setAccessible(true);
        for (var ins:render.instructions) {
            if (!(ins instanceof MethodInsnNode clock) || !clock.owner.equals("com/badlogic/gdx/Graphics")
                    || !clock.desc.equals("()F")) continue;
            var limit=(LdcInsnNode)clock.getNext();
            var cmp=limit.getNext();
            var early=cmp.getNext().getNext();
            while (early instanceof LabelNode) early=early.getNext();
            check(cmp.getOpcode()==FCMPL && cmp.getNext().getOpcode()==IFLE
                    && early.getOpcode()==RETURN,"unexpected render timing guard");
            // Include the two consecutive stalls seen during an event-room restart.
            for (int delay:new int[]{101,400,310,1500}) {
                last.setLong(device,System.nanoTime()/1000L-delay*1000L);
                begin.invoke(device);
                float raw=(float)graphics.getMethod("getRawDeltaTime").invoke(device);
                float sampled=(float)graphics.getMethod(clock.name).invoke(device);
                check(raw>0.1f && sampled<=(float)limit.cst,
                        delay+"ms stall would present a stale frame before clear/cover via "+clock.name);
            }
            System.out.println("PASS slow frames after 101/400/310/1500ms stalls reach redraw");
            return;
        }
        throw new AssertionError("missing render timing guard");
    }
    Object settings;
    void tap(int start,int end) throws Exception {
        for(int i=0;i<2;i++) {
            set(INPUT,"justClickedLeft",i==0);
            set(INPUT,"justReleasedClickLeft",i==1);
            set(INPUT,"mX",i==0 ? start : end);
            set(INPUT,"mY",224);
            settings.getClass().getMethod("update").invoke(settings);
        }
    }
    void run() throws Exception {
        checkDungeonReset();
        checkSlowFrame();
        loadClass("com.stsvita.gen.TypeManifest").getMethod("install").invoke(null);
        String config=ROOT+"core.Settings";
        set(config,"WIDTH",1920);
        set(config,"HEIGHT",1080);
        set(config,"OPTION_Y",508f);
        set(config,"scale",1f);
        set(config,"seed",8021234567891234567L);
        settings=make("screens.options.SettingsScreen");
        set(settings,"panel",make("screens.options.OptionsPanel"));
        set(settings,"exitPopup",make("screens.options.ConfirmPopup"));
        set(settings,"abandonPopup",make("screens.options.ConfirmPopup"));
        set(DUNGEON,"settingsScreen",settings);
        var overlay=make("core.OverlayMenu");
        var back=make("ui.buttons.CancelButton");
        var hb=back.getClass().getField("hb").get(back);
        hb.getClass().getMethod("move",float.class,float.class).invoke(hb,160f,100f);
        set(overlay,"cancelButton",back);
        set(DUNGEON,"overlayMenu",overlay);
        set(DUNGEON,"id","Exordium");
        set(DUNGEON,"actNum",1);
        set(DUNGEON,"isScreenUp",true);
        set(DUNGEON,"screen",get(DUNGEON+"$CurrentScreen","SETTINGS"));
        set(GAME,"mode",get(GAME+"$GameMode","GAMEPLAY"));
        set(GAME,"music",make("audio.MusicMaster"));
        set(GAME,"saveSlot",1);
        var player=make("characters.Ironclad");
        var hero=get(ROLE,"IRONCLAD");
        set(player,"chosenClass",hero);
        set(player,"currentHealth",15);
        set(DUNGEON,"player",player);
        var node=make("map.MapRoomNode");
        set(DUNGEON,"currMapNode",node);
        var open=loadClass(HOOK).getMethod("onOpen");
        var reset=loadClass(HOOK).getMethod("beginReset");
        var cover=loadClass(HOOK).getDeclaredMethod("advanceCover",float.class);
        cover.setAccessible(true);
        var load=loadClass(HOOK).getMethod("load",loadClass(ROLE));
        var next=loadClass(HOOK).getMethod("updateMenu",loadClass(MENU));
        var menu=make("screens.mainMenu.MainMenuScreen");
        String fixture="""
            {"current_health":61,"max_health":80,"seed":8021234567891234567,"floor_num":3,
             "room_x":0,"room_y":0,"level_name":"Exordium","act_num":1,"post_combat":false,
             "cards":[{"id":"Strike_R","upgrades":0,"misc":0}],"potions":[],"relics":[],"relic_counters":[],
             "common_relics":[],"uncommon_relics":[],"rare_relics":[],"boss_relics":[],"shop_relics":[],
             "path_x":[],"path_y":[],"monster_list":[],"elite_monster_list":[],"boss_list":[],"event_list":[],
             "current_room":"ROOM","chose_neow_reward":false}
            """;
        for(String scenario:List.of("MonsterRoom","MonsterRoomElite","MonsterRoomBoss",
                "?MonsterRoom","?MonsterRoomElite","EventRoom",
                "ShopRoom","RestRoom","TreasureRoom","TreasureRoomBoss","NeowRoom")) {
            boolean rolledCombat=scenario.startsWith("?");
            String kind=rolledCombat ? scenario.substring(1) : scenario;
            boolean neow=kind.equals("NeowRoom");
            var room=make((neow?"neow.":"rooms.")+kind);
            set(node,"room",room);
            set(room,"combatEvent",rolledCombat);
            set(room,"phase",get(ROOT+"rooms.AbstractRoom$RoomPhase","COMBAT"));
            int floor=neow ? 0 : 3;
            int x=neow ? 0 : kind.endsWith("Boss") ? -1 : 2;
            int y=neow ? -1 : kind.endsWith("Boss") ? 15 : 2;
            set(DUNGEON,"floorNum",floor);
            set(node,"x",x);
            set(node,"y",y);
            String savedRoom=rolledCombat ? ROOT+"rooms.EventRoom" : room.getClass().getName();
            String valid=fixture.replace("ROOM",savedRoom).replace("floor_num\":3","floor_num\":"+floor)
                .replace("room_x\":0","room_x\":"+x).replace("room_y\":0","room_y\":"+y);
            set(GAME,"startOver",false);
            set(GAME,"loadingSave",false);
            set(FILES,"fixture",valid);
            open.invoke(null);
            tap(160,1270);
            check(!(boolean)get(GAME,"startOver"),"drag out");
            var popup=settings.getClass().getField("exitPopup").get(settings);
            set(popup,"shown",true);
            tap(160,160);
            set(popup,"shown",false);
            check(!(boolean)get(GAME,"startOver"),"clicked through popup");
            if (kind.startsWith("Monster")) {
                set(room,"isBattleOver",true);
                tap(160,160);
                reset.invoke(null);
                set(room,"isBattleOver",false);
                check(!(boolean)get(GAME,"startOver"),scenario+" allowed restart after battle");
            }
            for(String bad:new String[]{null,"{",valid.replace("false","true"),valid.replace("Exordium","TheCity"),
                    valid.replace("802123","802124"),valid.replace("floor_num\":"+floor,"floor_num\":5"),
                    valid.replace("room_x\":"+x,"room_x\":5"),valid.replace("room_y\":"+y,"room_y\":1"),
                    valid.replace(savedRoom,"OtherRoom"),valid.replace("relics","invalid")}) {
                open.invoke(null);
                set(FILES,"fixture",bad);
                tap(160,160);
                reset.invoke(null);
                check(!(boolean)get(GAME,"startOver"),"invalid save accepted "+bad);
            }
            open.invoke(null);
            if (neow) {
                var capture=loadClass(HOOK).getMethod("capture",String.class,loadClass(ROOT+"saveAndContinue.SaveFile"));
                var entry=make("saveAndContinue.SaveFile");
                set(entry,"current_room",room.getClass().getName());
                capture.invoke(null,valid,entry);
                set(entry,"chose_neow_reward",true);
                String after=valid.replace("61","75").replace("chose_neow_reward\":false","chose_neow_reward\":true");
                capture.invoke(null,after,entry);
                set(FILES,"fixture",after);
            } else if (kind.equals("ShopRoom") || kind.equals("TreasureRoom")) {
                set(FILES,"fixture",valid.replace(kind,"EventRoom"));
            } else set(FILES,"fixture",valid);
            tap(160,160);
            check(!(boolean)get(GAME,"startOver"),"reset during settings update");
            check((float)cover.invoke(null,0.1f)==1f,"missing first black frame");
            settings.getClass().getMethod("render",loadClass("com.badlogic.gdx.graphics.g2d.SpriteBatch"))
                    .invoke(settings,new Object[]{null});
            reset.invoke(null);
            check((boolean)get(GAME,"startOver"),scenario+" did not restart");
            set(FILES,"fixture",null);
            tap(160,160);
            next.invoke(null,menu);
            check((boolean)get(GAME,"loadingSave") && get(GAME,"chosenCharacter")==hero,"resume wrong hero");
            Object saved=load.invoke(null,hero);
            check((float)cover.invoke(null,0.1f)==1f,"uncovered during loading");
            check(saved!=null && saved.getClass().getField("current_health").getInt(saved)==61,"wrong entry health");
            check(load.invoke(null,hero)==null,"restart leaked into normal Continue");
            set(GAME,"loadingSave",false);
            set(DUNGEON,"isFadingIn",true);
            check((float)cover.invoke(null,0.1f)==1f,"uncovered during dungeon transition");
            set(DUNGEON,"isFadingIn",false);
            float alpha=(float)cover.invoke(null,0.04f);
            check(alpha>0 && alpha<1,"missing fade");
            for(int i=0;i<5;i++) cover.invoke(null,0.04f);
            check(!(boolean)loadClass(HOOK).getMethod("hideSettings").invoke(null),"stuck black screen");
            // Deliberately remove the disk fixture. Every restart must parse a fresh copy.
            var snapshot=loadClass(HOOK).getMethod("capture",String.class,loadClass(ROOT+"saveAndContinue.SaveFile"));
            snapshot.invoke(null,valid,saved);
            set(FILES,"fixture",null);
            for(int i=0;i<20;i++) {
                open.invoke(null);
                set(GAME,"startOver",false);
                tap(160,160);
                reset.invoke(null);
                check((boolean)get(GAME,"startOver"),"snapshot missed");
                next.invoke(null,menu);
                Object again=load.invoke(null,hero);
                check(again!=null && again!=saved && again.getClass().getField("current_health").getInt(again)==61,
                        "mutated entry snapshot");
                set(again,"current_health",1);
                set(GAME,"loadingSave",false);
                for(int frame=0;frame<5;frame++) cover.invoke(null,0.05f);
            }
            snapshot.invoke(null,valid.replace("Exordium","TheCity"),saved);
            set(FILES,"fixture",valid);
            open.invoke(null);
            set(GAME,"startOver",false);
            tap(160,160);
            reset.invoke(null);
            check((boolean)get(GAME,"startOver"),"stale snapshot did not fall back to disk");
            for(int frame=0;frame<48;frame++) cover.invoke(null,0.25f);
            check(!(boolean)loadClass(HOOK).getMethod("hideSettings").invoke(null)
                    && load.invoke(null,hero)==null,"timeout left stale restart state");
            open.invoke(null);
            set(FILES,"fixture",valid);
            tap(160,160);
            reset.invoke(null);
            set(GAME,"saveSlot",2);
            next.invoke(null,menu);
            check(!(boolean)get(GAME,"loadingSave") && load.invoke(null,hero)==null,"slot mismatch");
            set(GAME,"saveSlot",1);
            System.out.println("PASS "+scenario+" 20 cached restarts, disk fallback, timeout, slot isolation");
        }
    }
    public static void main(String[] args) throws Exception {
        try(var t=new RestartTest()){t.run();}
    }
}
