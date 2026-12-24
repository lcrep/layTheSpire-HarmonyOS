import java.nio.file.*;
import java.util.*;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.tree.*;
import static org.objectweb.asm.Opcodes.*;

// Evaluate only the coordinate expressions in the actual overlay, without GL or asset loading.
class CornerTest {
    final Map<String,Float> values = new HashMap<>();
    AbstractInsnNode cursor;

    float read() {
        var n=cursor;
        cursor=n.getPrevious();
        return switch(n.getOpcode()) {
            case LDC -> (Float)((LdcInsnNode)n).cst;
            case FCONST_1, FCONST_2 -> (float)(n.getOpcode()-FCONST_0);
            case I2F -> read();
            case GETSTATIC -> values.get(((FieldInsnNode)n).name);
            case GETFIELD -> {
                if (!((FieldInsnNode)n).name.equals("slider")) throw new AssertionError("Unknown field");
                cursor=cursor.getPrevious().getPrevious(); // skip bg and this
                yield values.get("slider");
            }
            case FADD, FSUB, FMUL, FDIV -> {
                float b=read(), a=read();
                yield switch(n.getOpcode()) {
                    case FADD -> a+b;
                    case FSUB -> a-b;
                    case FMUL -> a*b;
                    default -> a/b;
                };
            }
            default -> throw new AssertionError("Unexpected coordinate opcode "+n.getOpcode());
        };
    }
    static void near(float a,float b) {
        if (Math.abs(a-b)>0.01f) throw new AssertionError(a+" expected "+b);
    }
    static List<MethodNode> methods(String name) throws Exception {
        var cls=new ClassNode();
        new ClassReader(Files.readAllBytes(Path.of("work/classes/com/megacrit/cardcrawl/"+name+".class")))
            .accept(cls,ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
        return cls.methods;
    }
    void checkBattleLeft(List<MethodNode> top,float scale,float inset) throws Exception {
        int names=0, icons=0, effects=0;
        for (var m:top) for (var n:m.instructions) {
            if (m.name.equals("setPlayerName") && n instanceof FieldInsnNode field
                    && field.getOpcode()==PUTFIELD && field.name.equals("nameX")) {
                cursor=n.getPrevious();
                near(read(),inset+(names++==0 ? 24 : 88)*scale);
            }
            if (m.name.equals("renderName") && n instanceof FieldInsnNode f
                    && f.getOpcode()==GETSTATIC && f.name.equals("ICON_Y")) {
                cursor=n.getPrevious();
                near(read()+32,inset+46*scale);
                icons++;
            }
        }
        for (var m:methods("vfx/ObtainKeyEffect")) if (m.name.equals("<init>"))
            for (var n:m.instructions) if (n instanceof FieldInsnNode f && f.getOpcode()==PUTFIELD
                    && f.name.equals("x")) {
                cursor=n.getPrevious();
                near(read()+32,inset+46*scale);
                effects++;
            }
        if (names!=2 || icons!=5 || effects!=1) throw new AssertionError("Missing battle left anchors");
    }
    void check(int w,int h) throws Exception {
        float s=Math.min(w/1920f,h/1080f), margin=50*s;
        values.clear();
        values.put("scale",s);
        values.put("WIDTH",(float)w);
        values.put("HEIGHT",(float)h);
        values.put("ICON_W",64*s);
        values.put("ICON_Y",h-64*s);
        values.put("TOP_RIGHT_PAD_X",10*s);
        var top=methods("ui/panels/TopPanel");
        checkBattleLeft(top,s,margin);
        var anchors=List.of("SETTINGS_X","DECK_X","MAP_X");
        for (var m:top) if (m.name.equals("<clinit>")) for (var n:m.instructions) {
            if (n.getOpcode()==PUTSTATIC && n instanceof FieldInsnNode f && anchors.contains(f.name)) {
                cursor=n.getPrevious();
                float x=read();
                near(x,w-margin-(1+anchors.indexOf(f.name))*74*s);
                values.put(f.name,x);
            }
        }
        var menu=methods("screens/mainMenu/MainMenuScreen");
        var hits=Map.of("timerHb",w-margin-310*s,"settingsHb",w-margin-42*s,
            "deckHb",w-margin-116*s,"mapHb",w-margin-190*s,"nameEditHb",margin+200*s);
        var seen=new HashSet<String>();
        for (var group:List.of(top,menu)) for (var m:group) if (m.name.equals("<init>")) {
            for (var n:m.instructions) if (n instanceof MethodInsnNode call && call.name.equals("move")
                    && call.owner.endsWith("/Hitbox")) {
                AbstractInsnNode owner=n.getPrevious();
                while (owner!=null && owner.getOpcode()!=GETFIELD) owner=owner.getPrevious();
                if (!(owner instanceof FieldInsnNode field) || !hits.containsKey(field.name)) continue;
                cursor=n.getPrevious();
                near(read(),h-(field.name.equals("nameEditHb")?50:32)*s);
                near(read(),hits.get(field.name));
                seen.add(field.name);
            }
        }
        if (!seen.equals(hits.keySet())) throw new AssertionError("Missing hitboxes "+seen);
        int variants=0;
        for (var m:menu) if (m.name.equals("renderNameEdit")) for (var n:m.instructions) {
            if (!(n instanceof FieldInsnNode f) || !f.name.equals("slider")) continue;
            float start=0;
            for(float t:new float[]{0f,.5f,1f}) {
                values.put("slider",t);
                cursor=n.getNext().getNext();
                float x=read();
                if (t==0) start=x;
                near(x,start-t*(500+margin));
            }
            // Last variant is the desktop save icon (sprite origin 50).
            if (++variants==11) near(start+50,margin+50*s);
        }
        if (variants!=11) throw new AssertionError("Missing save variants");
        System.out.printf("PASS %dx%d inset %.1f px, battle name, keys, endless icon, save animation, settings, deck, map and timer hitboxes%n",w,h,margin);
    }
    public static void main(String[] args) throws Exception {
        var test=new CornerTest();
        for (var size:new int[][]{{2844,1260},{2400,1080},{1920,1080},{1280,720},{2560,1600}})
            test.check(size[0],size[1]);
    }
}
