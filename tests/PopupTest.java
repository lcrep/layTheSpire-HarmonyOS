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
    static final Set<String> HEADLESS = Set.of(POPUP, SETTINGS, INPUT, ROOT+"dungeons.AbstractDungeon");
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
        System.out.println("PASS " + width + "x" + height + " confirm / gap / cancel");
    }
    public static void main(String[] args) throws Exception {
        try (var old = new PopupTest(false); var app = new PopupTest(true)) {
            old.check(2844,1260,false);
            app.check(2844,1260,true);
            app.check(2400,1080,true);
            app.check(1920,1080,true);
            app.check(1280,720,true);
            app.check(2560,1600,true);
        }
    }
}
