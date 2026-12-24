import java.net.*;
import java.nio.file.*;
import java.util.Set;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.ClassNode;

// Exercise the actual popup constructor and Hitbox.update without a GL context or a save file.
class PopupTest extends URLClassLoader {
    static final String ROOT = "com.megacrit.cardcrawl.";
    static final String POPUP = ROOT + "ui.panels.RenamePopup";
    static final String SETTINGS = ROOT + "core.Settings";
    static final String INPUT = ROOT + "helpers.input.InputHelper";
    static final String END_TURN = ROOT+"ui.buttons.EndTurnButton";
    static final String PREFS = ROOT+"helpers.Prefs";
    static final String TOGGLE = ROOT+"screens.options.GiantToggleButton";
    static final String CURSOR = ROOT+"core.GameCursor";
    static final String AUDIO = "com.stsvita.backend.VitaAudio";
    static final String NATIVES = "com.stsvita.backend.VitaNatives";
    static final Set<String> HEADLESS = Set.of(POPUP, SETTINGS, INPUT, ROOT+"dungeons.AbstractDungeon",
            PREFS, TOGGLE, CURSOR, NATIVES, AUDIO, END_TURN);
    PopupTest(boolean fixed) throws Exception {
        super(new URL[]{Path.of(fixed ? "work/classes" : "work/empty").toUri().toURL(),
                Path.of("../Slay.the.Spire1-v2.3.4/desktop-1.0.jar").toUri().toURL()},
                ClassLoader.getPlatformClassLoader());
    }
    protected Class<?> findClass(String name) throws ClassNotFoundException {
        if (!HEADLESS.contains(name)) return super.findClass(name);
        try (var stream = findResource(name.replace('.', '/') + ".class").openStream()) {
            ClassNode node = new ClassNode();
            new ClassReader(stream).accept(node,0);
            node.methods.removeIf(m -> m.name.equals("<clinit>"));
            if (name.equals(END_TURN)) {
                for (var field : node.fields) if (field.name.equals("TEXT")) field.access &= ~Opcodes.ACC_FINAL;
            }
            // Isolate disk writes and platform logging. Keep the original button and preference logic.
            for (var method : node.methods) {
                if (name.equals(AUDIO) && Set.of("nMusicPlay","nMusicPause","nMusicIsPlaying").contains(method.name)) {
                    method.access &= ~Opcodes.ACC_NATIVE;
                    method.maxLocals = 2;
                    method.maxStack = 1;
                    boolean poll = method.name.equals("nMusicIsPlaying");
                    if (poll) method.instructions.add(new org.objectweb.asm.tree.InsnNode(Opcodes.ICONST_0));
                    method.instructions.add(new org.objectweb.asm.tree.InsnNode(poll ? Opcodes.IRETURN : Opcodes.RETURN));
                }
                if ((name.equals(PREFS) && method.name.equals("flush")) ||
                        (name.equals(NATIVES) && method.name.equals("log"))) {
                    method.access &= ~Opcodes.ACC_NATIVE;
                    method.instructions.clear();
                    method.localVariables = null;
                    method.tryCatchBlocks.clear();
                    method.instructions.add(new org.objectweb.asm.tree.InsnNode(Opcodes.RETURN));
                    method.maxLocals = 2;
                }
            }
            ClassWriter out = new ClassWriter(0);
            node.accept(out);
            byte[] result = out.toByteArray();
            return defineClass(name,result,0,result.length);
        } catch (Exception ex) { throw new ClassNotFoundException(name,ex); }
    }
    boolean hit(Object popup, String button, int x, int y) throws Exception {
        var field = popup.getClass().getDeclaredField(button);
        field.setAccessible(true);
        Object hb = field.get(popup);
        var input = loadClass(INPUT);
        input.getField("mX").setInt(null,x);
        input.getField("mY").setInt(null,y);
        input.getField("justReleasedClickLeft").setBoolean(null,false);
        var type = hb.getClass();
        type.getField("clicked").setBoolean(hb,false); // UI consumes each completed click.
        type.getMethod("update").invoke(hb);
        type.getField("clickStarted").setBoolean(hb,type.getField("hovered").getBoolean(hb));
        input.getField("justReleasedClickLeft").setBoolean(null,true);
        type.getMethod("update").invoke(hb);
        return type.getField("clicked").getBoolean(hb);
    }
    void check(int width, int height, boolean fixed) throws Exception {
        float scale = Math.min(width / 1920f, height / 1080f);
        float option = height / 2f - 32f * scale;
        var settings = loadClass(SETTINGS);
        settings.getField("scale").setFloat(null,scale);
        settings.getField("WIDTH").setInt(null,width);
        settings.getField("OPTION_Y").setFloat(null,option);
        for (int offset : new int[]{-100,0,106}) {
            Object popup = loadClass(POPUP).getConstructor().newInstance();
            int x = Math.round(width / 2f + offset * scale);
            int y = Math.round(option - 120f * scale);
            boolean yes = hit(popup,"yesHb",x,y);
            boolean no = hit(popup,"noHb",x,y);
            if (!fixed) {
                if (yes || !no) throw new AssertionError("Regression not reproduced");
                System.out.println("Reproduced old 2844x1260 confirm at x=" + x + " triggers cancel");
                return;
            }
            if (yes != (offset == -100) || no != (offset == 106))
                throw new AssertionError("Unexpected hit at " + x + ", " + y);
        }
        var endTurn=loadClass(END_TURN);
        var label=endTurn.getDeclaredField("TEXT");
        label.setAccessible(true);
        label.set(null,new String[]{"End Turn"});
        Object button=endTurn.getConstructor().newInstance();
        var hb=endTurn.getDeclaredField("hb");
        hb.setAccessible(true);
        Object area=hb.get(button);
        area.getClass().getMethod("move",float.class,float.class).invoke(area,width/2f,height/2f);
        if (!hit(button,"hb",width/2,height/2+Math.round(59*scale)) ||
                hit(button,"hb",width/2,height/2+Math.round(66*scale)))
            throw new AssertionError("End turn hitbox bounds");
        System.out.println("PASS " + width + "x" + height + " confirm / gap / cancel / end-turn bounds");
    }
    void checkTouchMode() throws Exception {
        Class<?> settings=loadClass(SETTINGS), toggle=loadClass(TOGGLE), type=loadClass(TOGGLE+"$ToggleType");
        Object prefs=loadClass(PREFS).getConstructor().newInstance();
        settings.getField("gamePref").set(null,prefs);
        var ctor=toggle.getConstructor(type,float.class,float.class,String.class);
        Object mode=type.getField("TOUCHSCREEN_ENABLED").get(null);
        var ticked=toggle.getDeclaredField("ticked");
        var apply=toggle.getDeclaredMethod("useEffect");
        var sync=loadClass("com.stsvita.backend.HarmonyTouch").getDeclaredMethod("syncCursor");
        ticked.setAccessible(true);
        apply.setAccessible(true);
        sync.setAccessible(true);
        Object button=ctor.newInstance(mode,0f,0f,"Touch");
        if (!ticked.getBoolean(button)) throw new AssertionError("Default must be on");
        for (boolean value : new boolean[]{true,false,true}) {
            ticked.setBoolean(button,value);
            apply.invoke(button);
            sync.invoke(null);
            sync.invoke(null);
            button=ctor.newInstance(mode,0f,0f,"Touch");
            if (ticked.getBoolean(button)!=value || settings.getField("isTouchScreen").getBoolean(null)!=value ||
                    settings.getField("TOUCHSCREEN_ENABLED").getBoolean(null)!=value ||
                    loadClass(CURSOR).getField("hidden").getBoolean(null)!=value)
                throw new AssertionError("Touch setting or cursor mismatch");
        }
        System.out.println("PASS touchscreen default, disable, enable, reopen options and cursor sync (in memory)");
    }
    void checkPause() throws Exception {
        Class<?> music=loadClass(AUDIO+"$VitaMusic");
        Class<?> listener=loadClass("com.badlogic.gdx.audio.Music$OnCompletionListener");
        var ctor=music.getDeclaredConstructor(long.class);
        ctor.setAccessible(true);
        Object stream=ctor.newInstance(1L);
        int[] calls={0};
        var set=music.getDeclaredMethod("setOnCompletionListener",listener);
        set.setAccessible(true);
        set.invoke(stream,java.lang.reflect.Proxy.newProxyInstance(this,new Class[]{listener},
                (object,method,args)->{calls[0]++;return null;}));
        for (String step : new String[]{"play","pause","pollCompletion","play","pollCompletion","pollCompletion"}) {
            var action=music.getDeclaredMethod(step);
            action.setAccessible(true);
            action.invoke(stream);
            if (step.equals("play") && calls[0]!=0) throw new AssertionError("Premature completion");
        }
        if (calls[0]!=1) throw new AssertionError("Expected exactly one natural completion");
        System.out.println("PASS manual pause and single completion callback (mock native state)");
    }
    public static void main(String[] args) throws Exception {
        try (var old = new PopupTest(false); var app = new PopupTest(true)) {
            old.check(2844,1260,false);
            app.check(2844,1260,true);
            app.check(2400,1080,true);
            app.check(1920,1080,true);
            app.check(1280,720,true);
            app.check(2560,1600,true);
            app.checkTouchMode();
            app.checkPause();
        }
    }
}
